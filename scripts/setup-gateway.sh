#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
umask 077
command -v openssl >/dev/null 2>&1 || { echo "Требуется OpenSSL." >&2; exit 1; }
if [ ! -e JobFinder/.env ]; then
    printf 'JWT_SECRET=%s\n' "$(openssl rand -hex 32)" > JobFinder/.env
fi
if ! grep -q '^AUTH_ENCRYPTION_KEY=.' JobFinder/.env; then
    printf '\nAUTH_ENCRYPTION_KEY=%s\n' "$(openssl rand -base64 32)" >> JobFinder/.env
fi
mkdir -p .local/gateway .local/database
for name in reader_password replication_password recruitment_writer_password recruitment_reader_password accounts_writer_password accounts_reader_password matching_writer_password matching_reader_password service_token rabbitmq_password; do
    if [ ! -s ".local/database/$name" ]; then openssl rand -hex 32 > ".local/database/$name"; fi
done
if [ -s .local/gateway/admin.htpasswd ]; then
    echo "Существующие учётные данные сохранены."
    exit 0
fi
openssl rand -hex 24 > .local/gateway/admin.password
password_hash=$(openssl passwd -apr1 -stdin < .local/gateway/admin.password)
printf 'admin:%s\n' "$password_hash" > .local/gateway/admin.htpasswd
chmod 644 .local/gateway/admin.htpasswd
echo "Пользователь: admin. Пароль сохранён в .local/gateway/admin.password"
