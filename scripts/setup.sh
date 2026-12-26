#!/usr/bin/env bash
# Creates .env with random secrets. Keeps an existing one.
set -euo pipefail
cd "$(dirname "$0")/.."
if [ -f .env ]; then echo ".env already exists, keeping it"; exit 0; fi
secret() { openssl rand -hex "$1"; }
umask 077
while IFS= read -r line; do
  case "$line" in
    DB_PASSWORD=|REDIS_PASSWORD=) echo "$line$(secret 24)" ;;
    JWT_SECRET=|ADMISSION_SECRET=|TICKET_SECRET=|MOCK_WEBHOOK_SECRET=) echo "$line$(secret 32)" ;;
    DEMO_*_PASSWORD=) echo "$line$(secret 9)" ;;
    *) echo "$line" ;;
  esac
done < .env.example > .env
echo "Created .env with random secrets. Demo passwords:"
grep '^DEMO_' .env
