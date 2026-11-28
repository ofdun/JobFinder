#!/bin/sh
set -eu
export PGPASSWORD=$(cat /run/secrets/replication_password)
if [ ! -s "$PGDATA/PG_VERSION" ]; then
    mkdir -p "$PGDATA"
    chmod 700 "$PGDATA"
    pg_basebackup -h postgres -U replicator -D "$PGDATA" -R -X stream -S jobfinder_mirror
    chown -R postgres:postgres "$PGDATA"
fi
printf 'postgres:5432:replication:replicator:%s\n' "$PGPASSWORD" > /var/lib/postgresql/.pgpass
chown postgres:postgres /var/lib/postgresql/.pgpass
chmod 600 /var/lib/postgresql/.pgpass
exec docker-entrypoint.sh postgres -c hot_standby=on
