#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mode="${1:-mock}"
case "$mode" in
  mock) ;;
  real)
    if [ ! -f .local/payments.env ]; then
      mkdir -p .local
      umask 077
      printf 'YOOKASSA_SHOP_ID=\nYOOKASSA_SECRET_KEY=\n' > .local/payments.env
      printf 'Заполните .local/payments.env данными тестового магазина и повторите команду.\n'
      exit 1
    fi
    ;;
  *) printf 'Использование: bash payments/demo.sh mock|real\n' >&2; exit 2 ;;
esac
python3 observability/configure.py
docker compose -f docker-compose.yml -f "docker-compose.payments-${mode}.yml" up -d --build
printf 'Сайт: http://localhost:8088/legacy/\n'
