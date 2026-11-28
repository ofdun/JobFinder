#!/bin/sh
set -eu
if [ -s "$PGDATA/PG_VERSION" ]; then
    sh /enable-replication.sh
fi
exec docker-entrypoint.sh postgres -c max_slot_wal_keep_size=1GB
