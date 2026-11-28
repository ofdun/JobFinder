#!/bin/sh
set -eu
if ! grep -q '^host replication replicator samenet scram-sha-256$' "$PGDATA/pg_hba.conf"; then
    printf '\nhost replication replicator samenet scram-sha-256\n' >> "$PGDATA/pg_hba.conf"
fi
