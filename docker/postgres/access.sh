#!/bin/sh
set -eu
export PGPASSWORD="$POSTGRES_PASSWORD"
psql -h postgres -U user -d jobfinder -v ON_ERROR_STOP=1 \
  -v reader_password="$(cat /run/secrets/reader_password)" \
  -v replication_password="$(cat /run/secrets/replication_password)" -f /access.sql
