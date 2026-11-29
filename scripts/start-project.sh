#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
sh scripts/setup-gateway.sh
python3 observability/configure.py
(cd JobFinder && sh ./gradlew bootJar --no-daemon)
docker compose up -d --build --wait --wait-timeout 300
