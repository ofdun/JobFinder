#!/bin/sh
set -eu
export PGPASSWORD="$POSTGRES_PASSWORD"
reader_password=$(cat /run/secrets/reader_password)
replication_password=$(cat /run/secrets/replication_password)
psql -h postgres -U user -d jobfinder -v ON_ERROR_STOP=1 \
    -v recruitment_writer_password="$(cat /run/secrets/recruitment_writer_password)" \
    -v recruitment_reader_password="$(cat /run/secrets/recruitment_reader_password)" \
    -v accounts_writer_password="$(cat /run/secrets/accounts_writer_password)" \
    -v accounts_reader_password="$(cat /run/secrets/accounts_reader_password)" \
    -v matching_writer_password="$(cat /run/secrets/matching_writer_password)" \
    -v matching_reader_password="$(cat /run/secrets/matching_reader_password)" \
    -v reader_password="$reader_password" -v replication_password="$replication_password" -f /access.sql
