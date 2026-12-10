#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
# Use a separate Redis so a demo never changes existing sessions in another project.
port="${REDIS_PORT:-16386}"
if ! command -v redis-server >/dev/null; then echo '需要 redis-server，或按 README 使用 Docker Compose 启动。'; exit 1; fi
if redis-cli -p "$port" ping >/dev/null 2>&1; then echo "Redis 端口 $port 已被占用，请另设 REDIS_PORT。"; exit 1; fi
mkdir -p data
redis-server --bind 127.0.0.1 --port "$port" --save "" --appendonly no >data/demo-redis.log 2>&1 &
redis_pid=$!
trap 'kill "$redis_pid" 2>/dev/null || true' EXIT
for ((i=0;i<50;i++)); do redis-cli -p "$port" ping >/dev/null 2>&1 && break; sleep 0.1; done
kill -0 "$redis_pid"
export REDIS_PORT="$port" DESK_DEMO=true ENABLE_SMTP=false ENABLE_MQ=false
export FOLLOWUP_DELAY="${FOLLOWUP_DELAY:-PT2M}"
mvn -q spring-boot:run
