import { getPromotions } from "../../shared/api/paymentApi";
import { VacancyCard } from "../../shared/ui/VacancyCard";
import { Icon } from "../../shared/ui/Icon";
import { useQuery } from "@tanstack/react-query";
import { useSearchParams } from "react-router-dom";
import { getLanguages } from "../../shared/api/languageApi";
import { getSkills } from "../../shared/api/skillApi";
import { searchVacancies } from "../../shared/api/vacancyApi";
import {
  formatEmploymentType,
  formatJobFormat,
  formatLanguageProficiency,
  formatPaymentFrequency,
  formatVacancyStatus,
} from "../../shared/lib/format";
import { useDebouncedValue } from "../../shared/lib/useDebouncedValue";
import {
  EmploymentType,
  JobFormat,
  PaymentFrequency,
  VacancySearchParams,
  VacancyStatus,
} from "../../shared/types/vacancy";
import { LocationTypeahead } from "../../shared/ui/LocationTypeahead";
import { MultiSelectChips } from "../../shared/ui/MultiSelectChips";
import { QueryStateBlock } from "../../shared/ui/QueryStateBlock";

const PAGE_SIZE = 10;
const paymentFrequencies: PaymentFrequency[] = [
  "HOURLY",
  "WEEKLY",
  "MONTHLY",
  "PROJECT",
];
const employmentTypes: EmploymentType[] = [
  "FULL_TIME",
  "PART_TIME",
  "FREELANCE",
];
const jobFormats: JobFormat[] = ["REMOTE", "OFFICE", "HYBRID"];
const vacancyStatuses: VacancyStatus[] = ["ACTIVE", "INACTIVE"];

function parsePage(value: string | null): number {
  const parsed = Number(value);
  if (!Number.isInteger(parsed) || parsed < 1) {
    return 1;
  }

  return parsed;
}

function parseOptionalNumber(value: string | null): number | undefined {
  if (!value || !value.trim()) {
    return undefined;
  }

  const parsed = Number(value);
  if (!Number.isFinite(parsed)) {
    return undefined;
  }

  return parsed;
}

function parseIdList(value: string | null): number[] | undefined {
  if (!value || !value.trim()) {
    return undefined;
  }

  const items = value
    .split(",")
    .map((item) => Number(item.trim()))
    .filter((item) => Number.isInteger(item) && item > 0);

  return items.length > 0 ? items : undefined;
}

function parseIdListForUi(value: string | null): number[] {
  return parseIdList(value) ?? [];
}

function stringifyIdList(value: number[]): string {
  return value.join(",");
}

function parsePaymentFrequency(value: string): PaymentFrequency | undefined {
  if (
    value === "HOURLY" ||
    value === "WEEKLY" ||
    value === "MONTHLY" ||
    value === "PROJECT"
  ) {
    return value;
  }

  return undefined;
}

function parseEmploymentType(value: string): EmploymentType | undefined {
  if (value === "FULL_TIME" || value === "PART_TIME" || value === "FREELANCE") {
    return value;
  }

  return undefined;
}

function parseWorkFormat(value: string): JobFormat | undefined {
  if (value === "REMOTE" || value === "OFFICE" || value === "HYBRID") {
    return value;
  }

  return undefined;
}

function parseVacancyStatus(value: string): VacancyStatus | undefined {
  if (value === "ACTIVE" || value === "INACTIVE") {
    return value;
  }

  return undefined;
}

export function VacancySearchPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const q = searchParams.get("q") ?? "";
  const salaryMin = searchParams.get("salaryMin") ?? "";
  const salaryMax = searchParams.get("salaryMax") ?? "";
  const locationId = searchParams.get("locationId") ?? "";
  const publicationDateFrom = searchParams.get("publicationDateFrom") ?? "";
  const publicationDateTo = searchParams.get("publicationDateTo") ?? "";
  const skillIdsText = searchParams.get("skillIds") ?? "";
  const languageIdsText = searchParams.get("languageIds") ?? "";
  const paymentFrequency = searchParams.get("paymentFrequency") ?? "";
  const employmentType = searchParams.get("employmentType") ?? "";
  const workFormat = searchParams.get("workFormat") ?? "";
  const status = searchParams.get("status") ?? "";
  const sortBy = searchParams.get("sortBy") ?? "";
  const sortDesc = searchParams.get("sortDesc") === "true";
  const page = parsePage(searchParams.get("page"));
  const debouncedQ = useDebouncedValue(q, 350);

  const setQueryState = (key: string, value: string, nextPage = 1) => {
    const next = new URLSearchParams(searchParams);

    if (value.trim()) {
      next.set(key, value.trim());
    } else {
      next.delete(key);
    }

    next.set("page", String(nextPage));
    setSearchParams(next);
  };

  const query = useQuery({
    queryKey: [
      "vacancies",
      debouncedQ,
      salaryMin,
      salaryMax,
      locationId,
      publicationDateFrom,
      publicationDateTo,
      skillIdsText,
      languageIdsText,
      paymentFrequency,
      employmentType,
      workFormat,
      status,
      sortBy,
      sortDesc,
      page,
    ],
    queryFn: () => {
      const params = {
        q: debouncedQ || undefined,
        salaryMin: parseOptionalNumber(salaryMin),
        salaryMax: parseOptionalNumber(salaryMax),
        locationId: parseOptionalNumber(locationId),
        publicationDateFrom: publicationDateFrom || undefined,
        publicationDateTo: publicationDateTo || undefined,
        skillIds: parseIdList(skillIdsText),
        languageIds: parseIdList(languageIdsText),
        paymentFrequency: parsePaymentFrequency(paymentFrequency),
        employmentType: parseEmploymentType(employmentType),
        workFormat: parseWorkFormat(workFormat),
        status: parseVacancyStatus(status),
        sortBy: sortBy || undefined,
        sortDesc,
        limit: PAGE_SIZE,
        offset: (page - 1) * PAGE_SIZE,
      } as VacancySearchParams;

      return searchVacancies(params);
    },
  });

  const vacancyIds = query.data?.items.map(vacancy => vacancy.id) ?? [];
  const promotions = useQuery({
    queryKey: ["promotions", vacancyIds],
    queryFn: () => getPromotions(vacancyIds),
    enabled: vacancyIds.length > 0,
    staleTime: 30000,
  });
  const skillsQuery = useQuery({
    queryKey: ["skills"],
    queryFn: getSkills,
    staleTime: 1000 * 60 * 60,
  });

  const languagesQuery = useQuery({
    queryKey: ["languages"],
    queryFn: getLanguages,
    staleTime: 1000 * 60 * 60,
  });

  return (
    <main className="page">
      <div className="search-page-heading">
        <div>
          <span className="eyebrow">ПРОСТРАНСТВО ВОЗМОЖНОСТЕЙ</span>
          <h1>Найдите своё место.</h1>
          <p>Работа под ваш опыт, интересы и ритм жизни.</p>
        </div>
        <span className="search-heading-art" aria-hidden="true">
          ↗
        </span>
      </div>
      <div className="vacancy-layout">
        <section className="vacancy-main">
          <div className="toolbar search-input-bar">
            <Icon name="search" />
            <input
              aria-label="Поиск по описанию вакансии"
              value={q}
              onChange={(event) => setQueryState("q", event.target.value)}
              placeholder="Поиск по описанию"
            />
          </div>

          {query.isLoading ? (
            <QueryStateBlock variant="loading" message="Загрузка вакансий..." />
          ) : null}
          {query.isError ? (
            <QueryStateBlock
              variant="error"
              message={query.error.message || "Ошибка загрузки вакансий."}
              onRetry={() => query.refetch()}
            />
          ) : null}
          {!query.isLoading &&
          !query.isError &&
          query.data &&
          query.data.items.length === 0 ? (
            <QueryStateBlock
              variant="empty"
              message="По вашему запросу вакансии не найдены."
            />
          ) : null}

          <div className="search-results-heading">
            <h2>Вакансии</h2>
            <span>
              {query.data
                ? `${query.data.totalElements} найдено`
                : "Подбираем варианты…"}
            </span>
          </div>
          <div className="list">
            {query.data?.items.map((vacancy) => (
              <VacancyCard key={vacancy.id} vacancy={vacancy} promotedUntil={promotions.data?.[vacancy.id]} />
            ))}
          </div>

          <div className="toolbar pagination-toolbar">
            <button
              type="button"
              disabled={page === 1}
              onClick={() => setQueryState("page", String(page - 1), page - 1)}
            >
              Назад
            </button>
            <span>Страница {page}</span>
            <button
              type="button"
              disabled={
                !query.data ||
                query.data.totalPages === 0 ||
                page >= query.data.totalPages
              }
              onClick={() => setQueryState("page", String(page + 1), page + 1)}
            >
              Вперед
            </button>
          </div>
        </section>

        <aside className="vacancy-sidebar card vacancy-filter-card">
          <div className="filter-heading">
            <h3>Ваши предпочтения</h3>
            <button
              className="button-quiet"
              type="button"
              onClick={() => setSearchParams({})}
            >
              Сбросить
            </button>
          </div>
          <div className="toolbar">
            <label>
              Зарплата от
              <input
                type="number"
                min={0}
                value={salaryMin}
                onChange={(event) =>
                  setQueryState("salaryMin", event.target.value)
                }
              />
            </label>
            <label>
              Зарплата до
              <input
                type="number"
                min={0}
                value={salaryMax}
                onChange={(event) =>
                  setQueryState("salaryMax", event.target.value)
                }
              />
            </label>
            <label>
              Локация
              <LocationTypeahead
                label=""
                value={parseOptionalNumber(locationId)}
                onChange={(next) =>
                  setQueryState("locationId", next ? String(next) : "")
                }
                placeholder="Введите город или страну"
              />
            </label>
          </div>

          <div className="toolbar">
            <label>
              Дата публикации от
              <input
                type="datetime-local"
                value={publicationDateFrom}
                onChange={(event) =>
                  setQueryState("publicationDateFrom", event.target.value)
                }
              />
            </label>
            <label>
              Дата публикации до
              <input
                type="datetime-local"
                value={publicationDateTo}
                onChange={(event) =>
                  setQueryState("publicationDateTo", event.target.value)
                }
              />
            </label>
          </div>

          <MultiSelectChips
            label="Навыки"
            options={skillsQuery.data ?? []}
            selectedIds={parseIdListForUi(skillIdsText)}
            onChange={(next) =>
              setQueryState("skillIds", stringifyIdList(next))
            }
            placeholder="Добавить навык"
          />
          {skillsQuery.isLoading ? <p>Загрузка навыков...</p> : null}
          {skillsQuery.isError ? (
            <p className="error">Не удалось загрузить навыки.</p>
          ) : null}
          <MultiSelectChips
            label="Языки"
            options={
              languagesQuery.data?.map((language) => ({
                id: language.id,
                name: `${language.name} (${formatLanguageProficiency(language.proficiencyLevel)})`,
              })) ?? []
            }
            selectedIds={parseIdListForUi(languageIdsText)}
            onChange={(next) =>
              setQueryState("languageIds", stringifyIdList(next))
            }
            placeholder="Добавить язык"
          />
          {languagesQuery.isLoading ? <p>Загрузка языков...</p> : null}
          {languagesQuery.isError ? (
            <p className="error">Не удалось загрузить языки.</p>
          ) : null}

          <div className="toolbar">
            <label>
              Частота выплат
              <select
                value={paymentFrequency}
                onChange={(event) =>
                  setQueryState("paymentFrequency", event.target.value)
                }
              >
                <option value="">Любая</option>
                {paymentFrequencies.map((option) => (
                  <option key={option} value={option}>
                    {formatPaymentFrequency(option)}
                  </option>
                ))}
              </select>
            </label>
            <label>
              Занятость
              <select
                value={employmentType}
                onChange={(event) =>
                  setQueryState("employmentType", event.target.value)
                }
              >
                <option value="">Любой</option>
                {employmentTypes.map((option) => (
                  <option key={option} value={option}>
                    {formatEmploymentType(option)}
                  </option>
                ))}
              </select>
            </label>
            <label>
              Формат работы
              <select
                value={workFormat}
                onChange={(event) =>
                  setQueryState("workFormat", event.target.value)
                }
              >
                <option value="">Любой</option>
                {jobFormats.map((option) => (
                  <option key={option} value={option}>
                    {formatJobFormat(option)}
                  </option>
                ))}
              </select>
            </label>
            <label>
              Статус
              <select
                value={status}
                onChange={(event) =>
                  setQueryState("status", event.target.value)
                }
              >
                <option value="">Любой</option>
                {vacancyStatuses.map((option) => (
                  <option key={option} value={option}>
                    {formatVacancyStatus(option)}
                  </option>
                ))}
              </select>
            </label>
          </div>

          <div className="toolbar">
            <label>
              Сортировка
              <select
                value={sortBy}
                onChange={(event) =>
                  setQueryState("sortBy", event.target.value)
                }
              >
                <option value="">Без сортировки</option>
                <option value="publicationDate">По дате публикации</option>
                <option value="salary">По зарплате</option>
              </select>
            </label>

            <label className="inline-checkbox">
              <input
                type="checkbox"
                checked={sortDesc}
                onChange={(event) =>
                  setQueryState("sortDesc", String(event.target.checked))
                }
              />
              По убыванию
            </label>
          </div>
        </aside>
      </div>
    </main>
  );
}
