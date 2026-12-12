#!/bin/bash
# Usage: perf/history/run.sh <label> <runs> <query>... Prints P50/P95 per query (1 client, 10 warm-up runs).
set -euo pipefail
cd "$(dirname "$0")/../.."
label=$1; runs=$2; shift 2; out=perf/history/results/$label; mkdir -p "$out"; db=harbordesk_history
P() { docker compose exec -T postgres "$@"; }
for q in "$@"; do
  P sh -c "cat > /tmp/$q.sql" < "perf/history/$q.sql"
  { echo "explain (analyze, buffers)"; grep -v '^\\set' "perf/history/$q.sql" | sed -E 's/:i([^a-z])/100000\1/g'; } | P psql -q -U harbordesk $db > "$out/$q.plan.txt"
  P pgbench -n -U harbordesk -c 1 -t 10 -f /tmp/$q.sql $db > /dev/null
  P sh -c "rm -f /tmp/log.*; cd /tmp && pgbench -n -U harbordesk -c 1 -t $runs -f /tmp/$q.sql -l --log-prefix=log $db > /dev/null && cat /tmp/log.*" \
    | awk '{print $3/1000}' | sort -n | awk -v q="$q" '{a[NR]=$1} END{printf "%-24s n=%d p50=%.2fms p95=%.2fms\n", q, NR, a[int(NR*0.5)], a[int(NR*0.95)]}' | tee -a "$out/summary.txt"
done
