# Сервисы JobFinder

## Границы и данные

| Сервис | Ответственность | Данные |
| --- | --- | --- |
| Accounts | Профили соискателей/работодателей; внутренние RPC входа и refresh | Таблицы `jobfinder.applicants`, `jobfinder.employers`, схема `accounts`; токены Redis |
| Recruitment | Вакансии, черновики, резюме, отклики, справочники; совместимый публичный REST/GraphQL | Остальные доменные таблицы `jobfinder`, transactional outbox |
| Matching | Семантический подбор кандидатов и фоновое обновление индекса | Qdrant; версии и tombstone-записи в схеме `matching` |

Это три независимо запускаемых приложения: [Recruitment](../JobFinder/), [Accounts](../JobFinder-services/accounts/), [Matching](../JobFinder-services/matching/). Общие [контракты](../JobFinder-services/contracts/src/main/proto/jobfinder.proto) и [транспортная библиотека](../JobFinder-services/runtime/) не считаются отдельными бизнес-сервисами. Для Accounts разделены protobuf DTO, `AccountProfile`, `AccountRow` и интерфейс `AccountRepository` с JDBC-адаптером. Recruitment сохраняет существующие domain/repository/data слои.

Физический PostgreSQL primary/standby сохранён вместе с данными и внешними ключами. Изоляция реализована отдельными writer/reader SQL-ролями и владением таблицами: Recruitment не читает профили напрямую, Accounts не читает резюме/вакансии, Matching не читает таблицы Recruitment. Это разделение доступа внутри одного кластера, а не три независимых кластера. Внешние ключи существующей схемы остаются зависимостью при будущих миграциях; удалить аккаунт с зависимыми данными без их предварительного удаления нельзя.

## Интерфейсы и обмен

REST `/api/v1/...`, `/api/v2/...`, CLI, SPA, `/legacy/` и `/mirror/` сохраняются. GraphQL `POST /api/v2` доступен внутри Docker; NGINX его не публикует. Публичная авторизация, MFA и состояние безопасности остаются в Recruitment; профили получаются из Accounts через gRPC. Recruitment выполняет роль совместимого входного API: HTTP-контроллеры и GraphQL обращаются к Accounts и Matching через gRPC, а не через чужие репозитории.

Внутренний контракт — [jobfinder.proto](../JobFinder-services/contracts/src/main/proto/jobfinder.proto). Gradle генерирует Java-клиенты и серверные классы из `.proto`. gRPC-порты доступны только в Docker-сети; обязательный `x-service-token` берётся из Docker secret. Пользовательская авторизация и проверка владельца остаются на публичном API. Внутренний канал использует plaintext в локальной сети Compose; TLS/mTLS здесь не заявляется.

- Accounts: поиск/создание/изменение/удаление профиля, login, refresh, logout.
- Matching: `FindCandidates` получает текст вакансии и возвращает ID резюме со score; ему не нужен доступ к таблице вакансий.
- RabbitMQ: durable topic exchange `jobfinder.events`, routing key `resume.changed`; protobuf-событие `ResumeChanged` содержит ID события, ID/версию резюме, снимок текста либо признак удаления и trace context.

```mermaid
flowchart LR
    UI[SPA / CLI / внешние клиенты] --> N[NGINX]
    N --> R[Recruitment: REST + GraphQL]
    R -->|gRPC| A[Accounts]
    R -->|gRPC| M[Matching]
    R --> O[(PostgreSQL: резюме + outbox)]
    O --> P[Outbox publisher]
    P --> Q[RabbitMQ]
    Q --> M
    M --> V[Qdrant / Ollama]
```

## Надёжность

Сохранение резюме и добавление события выполняются в одной транзакции PostgreSQL. Чтение резюме больше не зависит от Qdrant/Ollama. Publisher выбирает ожидающие записи через `FOR UPDATE SKIP LOCKED`, публикует persistent-сообщение, ждёт publisher confirm и только затем отмечает запись отправленной. При ошибке запись остаётся в outbox, повторная попытка откладывается с ограниченным backoff до 60 секунд. Два writer-процесса могут публиковать параллельно.

Matching подтверждает сообщение после успешного изменения Qdrant и фиксации версии. PostgreSQL advisory lock сериализует обновления одного резюме между основным и зеркальным worker. Повторная или устаревшая версия пропускается; удаление оставляет tombstone, чтобы старое событие не восстановило удалённый документ. Сбой между записью Qdrant и фиксацией SQL допускает повторный idempotent upsert/delete. Это доставка **at least once**, а не обещание exactly once.

Ошибки индексации повторяются через TTL-очередь с задержкой 10 секунд; после пяти неудачных попыток сообщение попадает в `jobfinder.matching.resume.dead`. После устранения причины можно вернуть до 100 сообщений за запуск:

```sh
docker compose --env-file observability/.env -p project exec -T main-matching-primary java -cp '/app/lib/*' \
  com.ofdun.jobfinder.services.runtime.ServiceProbe redrive
```

gRPC Accounts имеет deadline 3 секунды на попытку, Matching — 25 секунд с учётом вычисления embedding. Безопасное чтение при `UNAVAILABLE` может один раз перейти на другой экземпляр; изменение отправляется только writer и автоматически не повторяется. Каналы восстанавливают соединение после рестарта. DNS-кеш JVM ограничен пятью секундами; gRPC-каналы обновляются не реже чем раз в 30 секунд и сбрасываются после транспортных ошибок. При пересоздании контейнеров возможен временный 503; автоматический повтор изменения не выполняется. Создание/изменение/удаление профиля поддерживают внутренний `request_id`: одинаковый запрос возвращает сохранённый ответ, повтор ключа с другим содержимым отклоняется. Это внутренний gRPC-контракт, не обещание поддержки публичного HTTP `Idempotency-Key`.

Сохранённые access-токены остаются совместимыми. Accounts принимает новые refresh-токены и старые строки, сериализованные Spring RedisTemplate. Ротация удаляет старый refresh-токен атомарно через Redis GETDEL; повторное использование отклоняется. Refresh/login не повторяются автоматически при неопределённом результате.

## Экземпляры, права и зеркало

По три экземпляра каждого сервиса в main и mirror: **18 процессов приложений**. Имена Recruitment остаются прежними (`backend`, `backend-read-1`, ...); новые сервисы называются `main-accounts-primary`, `main-accounts-read-1`, `main-matching-primary` и аналогично для mirror.

NGINX сохраняет веса чтения 2:1:1 и направляет изменения только writer. Каждый Recruitment-процесс предпочитает соответствующий Accounts/Matching-экземпляр; резервный адрес используется только при отказе чтения. Внутренние проверки GraphQL обращаются непосредственно к writer. SQL readers имеют реальные ограничения на primary, зеркальные readers используют standby. Matching readers обслуживают запросы подбора; только его writer-процессы потребляют очередь и изменяют индекс.

Accounts и Matching используют небольшой Java runtime без отдельного Spring Boot контекста: heap 96 MiB, лимит контейнера 240 MiB; Recruitment — heap 256 MiB, лимит 640 MiB. Эти лимиты не равны фактическому потреблению. PostgreSQL, Redis, RabbitMQ и векторная инфраструктура общие для двух развёртываний. Автоматическое переключение PostgreSQL primary и кластер RabbitMQ не реализованы.

## Сборка и запуск

Из корня проекта с JDK 25 и существующим локальным `observability/.env`. Имя Compose-проекта `project` сохраняет прежние Docker volumes:

```sh
sh scripts/setup-gateway.sh
./JobFinder/gradlew -p JobFinder-services test installDist
./JobFinder/gradlew -p JobFinder test bootJar
docker compose --env-file observability/.env -p project build backend main-accounts-primary main-matching-primary frontend mirror-frontend gateway
docker compose --env-file observability/.env -p project up -d --no-build
```

Одноразовый `database-migrations` применяет Flyway; `database-access` выдаёт права; приложения запускаются с отключённым Flyway и ограниченными ролями. Существующие таблицы и ID сохраняются. Для разработки без Compose старый монолитный режим остаётся при `app.distributed=false`; он не является демонстрацией распределённой конфигурации.

## Наблюдаемость и проверки

[Панель сервисов](http://localhost:8088/monitoring/d/jobfinder-services) показывает доступность, gRPC-вызовы/ошибки, память и журналы всех экземпляров. Используется существующая gateway-аутентификация `admin`. OpenTelemetry передаёт W3C trace context по HTTP/gRPC и через outbox/RabbitMQ. Tempo хранит трассы 24 часа; ссылка на Tempo Explore есть в панели, а TraceID в Loki связывает журнал с трассой. Выборка трасс — parent-based, 25% новых корневых запросов; проверочный сценарий передаёт sampled trace context.

```sh
python3 scripts/check-services.py
# Кратковременная остановка RabbitMQ и main Accounts, затем восстановление и очистка:
COMPOSE_PROJECT_NAME=project COMPOSE_ENV_FILES=observability/.env python3 scripts/check-services.py --faults
python3 scripts/check-scaling.py
python3 scripts/check-readonly.py --replication-lag
```

Проверки выполняются без параллельной нагрузки. `check-services.py` создаёт временные аккаунты, резюме, вакансию и отклик, проверяет реальные рекомендации, повторные/устаревшие события, межсервисные права и восстановление. Результат записывается в `.local/services/verification.json`.

Реализация восстановлена из локального архива. Результаты прежних проверок не считаются результатами повторного запуска после восстановления. Проверки отказов выполняются отдельной командой выше; новый результат сохраняется в `.local/services/verification.json`.

Источники: [gRPC Java](https://grpc.io/docs/languages/java/basics/), [RabbitMQ confirms](https://www.rabbitmq.com/docs/confirms), [OpenTelemetry propagation](https://opentelemetry.io/docs/concepts/context-propagation/), [Tempo](https://grafana.com/docs/tempo/latest/configuration/).

## Нагрузочный сценарий k6

[load-services.k6.js](../scripts/load-services.k6.js) проверяет текущую распределённую конфигурацию через REST на gateway и внутренний GraphQL writer-инстансов. Он дополняет прежний тест поиска `load-gateway.k6.js`.

**Цели до запуска:** появление/исчезновение тестового резюме в результатах подбора <90 с. HTTP-ошибки <1%, бизнес-проверки без ошибок, все запланированные циклы завершены, очистка без ошибок. Доли GET на main и mirror: primary 45–55%, каждый reader 20–30%. Пороги зафиксированы в сценарии и влияют на код завершения k6.

По умолчанию одновременно работают:

- Пять VU в течение двух минут: поиск вакансий и чтение собственного профиля через REST → Recruitment → Accounts/gRPC, main и mirror чередуются. Между итерациями пауза 200 мс; affinity-cookie очищается перед чтением.
- Один VU выполняет четыре цикла, чередуя main/mirror: создание резюме → ожидание появления через Matching/gRPC → удаление → ожидание исчезновения из результатов. Изменения индекса проходят через outbox и RabbitMQ. Фаза циклов может продолжаться после завершения чтений; её предельное время — четыре минуты на запланированный цикл. Matching опрашивается с паузой две секунды; длительность включает обработку запроса. Это проверка наблюдаемой eventual consistency, а не прямое измерение задержки брокера. Используется top-100 для фиксированной тестовой вакансии; конкурентные изменения набора кандидатов могут повлиять на попадание в выборку.

`setup` регистрирует уникальные тестовые аккаунты обеих ролей и создаёт по вакансии для main/mirror. `teardown` удаляет только принадлежащие этим аккаунтам данные. Ошибка setup запускает очистку уже созданных объектов; после аварийного завершения процесса очистка не гарантируется. В журнале указан уникальный идентификатор набора тестовых данных, пароли/токены не выводятся. Нужны существующие location/category с ID 1 (либо `LOCATION_ID`/`CATEGORY_ID`) и работающие Ollama/Qdrant/RabbitMQ. Оригинальные записи не изменяются.

Запуск из корня проекта, без параллельных проверок балансировки или остановки сервисов:

```sh
mkdir -p .local/k6/services
docker run --rm --network project_default --name jobfinder-k6-services \
  -v "$PWD/scripts:/scripts:ro" -v "$PWD/.local/k6/services:/results" \
  -e BASE_URL=http://host.docker.internal:8088 \
  grafana/k6:2.0.0 run --no-usage-report \
  --summary-export=/results/summary.json /scripts/load-services.k6.js \
  > .local/k6/services/run.log 2>&1
```

При установленном k6: `k6 run --no-usage-report scripts/load-services.k6.js`. Настройки: `READ_VUS=5`, `READ_DURATION=2m`, `JOURNEYS=4` (минимум 2, чтобы проверить оба развёртывания). Для короткой проверки можно передать `-e READ_VUS=2 -e READ_DURATION=30s -e JOURNEYS=2` в `docker run` перед именем образа. JSON содержит отдельные задержки чтения/записи/Matching, а также доли GET и число завершённых циклов по развёртыванию; setup/cleanup исключены из порогов задержки чтения/записи, но их ошибки всё равно проваливают тест. Успешная регистрация не означает, что нагрузочно протестирован login: авторизация выполняется в setup.

Генератор работает локально, облачный вывод и usage reporting отключены. Используется закрытая модель VU, а не заданный RPS; короткий запуск не является тестом предельной производительности или длительной устойчивости. Документация инструмента: [жизненный цикл k6](https://grafana.com/docs/k6/latest/using-k6/test-lifecycle/), [shared iterations](https://grafana.com/docs/k6/latest/using-k6/scenarios/executors/shared-iterations/).

Нагрузочные замеры после восстановления не выполнялись. Старые измерения относятся к прежней конфигурации и не описывают текущую производительность.
