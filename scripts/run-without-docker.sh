#!/usr/bin/env bash
# Runs SeatRush without Docker and without Kafka, on Linux or on Ubuntu in WSL. Press Ctrl+C to stop everything.
# PostgreSQL and Redis are private copies on their own ports, with their data in .local/. Nothing needs root.
# Packages: openjdk-21-jdk-headless postgresql redis-server openssl, and Node.js 22.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() { echo "$1" >&2; exit 1; }
[ "$(id -u)" -ne 0 ] || fail "Run this as a normal user. PostgreSQL refuses to run as root."
case "$PWD" in /mnt/[a-z]/*) fail "Clone the repository inside Linux (cd ~), not on the Windows drive." ;; esac
pg=$(ls -d /usr/lib/postgresql/*/bin 2>/dev/null | sort -V | tail -1) || true
[ -n "$pg" ] || fail "PostgreSQL is missing: sudo apt install postgresql"
for tool in javac curl redis-server openssl npm; do command -v "$tool" >/dev/null || fail "$tool is missing. See the README."; done
[ "$(node -p 'process.versions.node.split(".")[0]')" -ge 22 ] || fail "Node.js 22 or newer is needed. See the README."

[ -f .env ] || ./scripts/setup.sh >/dev/null
set -a; . ./.env; set +a
web=${WEB_PORT:-18080}
# --phone also serves phones on the same Wi-Fi. Plain HTTP, so use it only on a network you trust.
host=localhost bind=127.0.0.1
if [ "${1:-}" = --phone ]; then
  bind=0.0.0.0
  host=${PHONE_HOST:-$(ip -4 route get 1.1.1.1 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p')}
  [ -n "$host" ] || fail "No network address found. Set PHONE_HOST to this computer's Wi-Fi address."
fi
export DB_PORT=15432 REDIS_PORT=16379 SERVER_PORT=18081 MANAGEMENT_PORT=18082
export MESSAGING_TRANSPORT=in-process SECURE_COOKIES=false GATE_OPENS_BEFORE=${GATE_OPENS_BEFORE:-90d}
export PUBLIC_URL="http://$host:$web" ALLOWED_ORIGINS="http://localhost:$web,http://$host:$web" BACKEND_URL="http://127.0.0.1:$SERVER_PORT"
for port in "$DB_PORT" "$REDIS_PORT" "$SERVER_PORT" "$MANAGEMENT_PORT" "$web"; do
  if (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; then fail "Port $port is in use. Is SeatRush already running?"; fi
done

data="$PWD/.local"
umask 077
mkdir -p "$data/redis" "$data/logs"
pids=()
stop() {
  trap - EXIT INT TERM
  echo; echo "Stopping SeatRush. The data stays in .local/."
  [ ${#pids[@]} -eq 0 ] || { kill "${pids[@]}" 2>/dev/null || true; wait "${pids[@]}" 2>/dev/null || true; }
  "$pg/pg_ctl" -D "$data/postgres" -m fast -s stop 2>/dev/null || true
}
trap stop EXIT
trap 'exit 130' INT TERM

echo "Building (the first time takes a few minutes)"
(cd backend && ./mvnw -q -B package -DskipUnitTests)
(cd frontend && { [ node_modules/.package-lock.json -nt package-lock.json ] || npm ci --no-audit --no-fund; } && npm run build) >"$data/logs/web-build.log" 2>&1 \
  || fail "The web build failed. See .local/logs/web-build.log"

echo "Starting PostgreSQL and Redis"
if [ ! -f "$data/postgres/PG_VERSION" ]; then
  "$pg/initdb" -D "$data/postgres" -U seatrush -E UTF8 --locale=C.UTF-8 --auth=scram-sha-256 --pwfile=<(echo "$DB_PASSWORD") >"$data/logs/initdb.log"
fi
# Started with setsid, so that Ctrl+C reaches the application first and the databases stop last.
setsid "$pg/pg_ctl" -D "$data/postgres" -l "$data/logs/postgres.log" -s -w \
  -o "-p $DB_PORT -c listen_addresses=127.0.0.1 -c unix_socket_directories=''" start
PGPASSWORD=$DB_PASSWORD "$pg/psql" -q -h 127.0.0.1 -p "$DB_PORT" -U seatrush -d postgres -tAc \
  "SELECT 1 FROM pg_database WHERE datname = 'seatrush'" | grep -q 1 \
  || PGPASSWORD=$DB_PASSWORD "$pg/createdb" -h 127.0.0.1 -p "$DB_PORT" -U seatrush seatrush
printf 'bind 127.0.0.1\nport %s\nrequirepass %s\ndir "%s"\nappendonly yes\nmaxmemory 128mb\nmaxmemory-policy noeviction\n' \
  "$REDIS_PORT" "$REDIS_PASSWORD" "$data/redis" >"$data/redis.conf"
setsid redis-server "$data/redis.conf" >"$data/logs/redis.log" 2>&1 & pids+=($!)

echo "Starting SeatRush"
java -Xmx600m -jar backend/target/seatrush.jar >"$data/logs/backend.log" 2>&1 & backend=$!; pids+=("$backend")
for _ in $(seq 1 90); do
  curl -fsS "http://127.0.0.1:$MANAGEMENT_PORT/actuator/health/readiness" >/dev/null 2>&1 && ready=1 && break
  kill -0 "$backend" 2>/dev/null || break
  sleep 1
done
[ "${ready:-}" ] || fail "The backend did not start. See .local/logs/backend.log"
(cd frontend && exec node node_modules/vite/bin/vite.js preview --host "$bind" --port "$web" --strictPort) >"$data/logs/web.log" 2>&1 & pids+=($!)

for _ in $(seq 1 30); do curl -fsS "http://127.0.0.1:$web/" >/dev/null 2>&1 && break; sleep 0.5; done

cat <<END

  SeatRush runs at http://$host:$web

  Customer       alex@seatrush.demo    $DEMO_CUSTOMER_PASSWORD
  Administrator  admin@seatrush.demo   $DEMO_ADMIN_PASSWORD

  Press Ctrl+C to stop.
END
wait -n "${pids[@]}" || true
echo "One of the processes ended. See .local/logs/"
