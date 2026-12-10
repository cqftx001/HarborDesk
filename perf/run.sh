#!/bin/bash
# Usage: perf/run.sh <label>. Runs each query 300 times (1 client) after 20 warm-up runs; prints P50/P95/P99.
set -euo pipefail
cd "$(dirname "$0")/.."
label=$1; out=perf/results/$label; mkdir -p "$out"
P() { docker compose exec -T postgres "$@"; }
for q in q1_open_tasks q2_backlog q3_overdue_scan; do
  P sh -c "cat > /tmp/$q.sql" < perf/$q.sql
  sed 's/^\\set o random(0, 49)$//; s/:o::text/7::text/' perf/$q.sql | sed '/^$/d' \
    | (echo "explain (analyze, buffers)"; cat) | P psql -q -U harbordesk harbordesk_load > "$out/$q.plan.txt"
  P pgbench -n -U harbordesk -c 1 -t 20 -f /tmp/$q.sql harbordesk_load > /dev/null
  P sh -c "rm -f /tmp/log.*; cd /tmp && pgbench -n -U harbordesk -c 1 -t 300 -f /tmp/$q.sql -l --log-prefix=log harbordesk_load > /dev/null && cat /tmp/log.*" > "$out/$q.log"
  awk -v q=$q '{print $3/1000}' "$out/$q.log" | sort -n | awk -v q=$q '{a[NR]=$1} END{printf "%-16s n=%d p50=%.2fms p95=%.2fms p99=%.2fms\n", q, NR, a[int(NR*0.5)], a[int(NR*0.95)], a[int(NR*0.99)]}' | tee -a "$out/summary.txt"
done
