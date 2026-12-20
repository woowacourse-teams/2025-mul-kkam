#!/usr/bin/env bash
# 사용법: run-scenario.sh <이미지 태그> <라벨> <회원 수> <워밍업> <본 측정> [추가 스프링 인자...]
# 도커 네트워크 perf-net이 있어야 한다 (docker network create perf-net).
set -euo pipefail
TAG=$1; LABEL=$2; MEMBERS=$3; WARMUP=$4; RUNS=$5; shift 5
HARNESS=$(cd "$(dirname "$0")/.." && pwd)
OUT="$HARNESS/perf/results/$LABEL-$MEMBERS"
rm -rf "$OUT"; mkdir -p "$OUT/logs"
# 시나리오마다 MySQL 컨테이너를 새로 띄워 스키마·인덱스·데이터를 같은 상태에서 시작한다
docker rm -f perf-mysql >/dev/null 2>&1 || true
docker run -d --name perf-mysql --network perf-net --network-alias mysql -e MYSQL_ROOT_PASSWORD=perf -e MYSQL_DATABASE=mulkkam mysql:8.0 >/dev/null
until docker exec perf-mysql mysqladmin -h127.0.0.1 --protocol=tcp -uroot -pperf ping --silent >/dev/null 2>&1; do sleep 2; done
KEY=$("$HARNESS/perf/make-dummy-firebase-key.sh")
set +e
docker run --rm --name perf-app --network perf-net \
  -e FCM_BASE64ENCODINGKEY="$KEY" \
  -v "$OUT/logs:/logs" \
  "$TAG" --perf.label="$LABEL" --perf.members="$MEMBERS" --perf.warmup="$WARMUP" --perf.runs="$RUNS" "$@" \
  > "$OUT/app.log" 2>&1
CODE=$?
set -e
grep -E "PERF_(RESULT|OOM)|OutOfMemoryError" "$OUT/app.log" | sed 's/^.*\(PERF_\)/\1/' | sort -u > "$OUT/result.txt" || true
cat "$OUT/result.txt"
echo "exit=$CODE" | tee -a "$OUT/result.txt"
