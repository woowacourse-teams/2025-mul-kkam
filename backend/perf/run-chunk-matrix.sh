#!/usr/bin/env bash
# PR C 측정 순서: 기준선(커서 수정만) → 청크당 트랜잭션 → 조회 쿼리 수정 → 청크 크기 500/1,000/2,000/5,000 (배치 1,000 고정)
# 1만·10만 명은 워밍업 1 + 본 측정 5, 100만 명은 크기마다 1번씩 OOM 여부만. 시나리오마다 MySQL 컨테이너를 새로 띄움
set -uo pipefail
cd "$(dirname "$0")"
for n in 10000 100000; do
  ./run-scenario.sh mulkkam-perf:baseline baseline "$n" 1 5
  ./run-scenario.sh mulkkam-perf:chunk-tx chunk-tx "$n" 1 5
  ./run-scenario.sh mulkkam-perf:query query "$n" 1 5
  for c in 500 1000 2000 5000; do
    ./run-scenario.sh mulkkam-perf:batch-size "chunk$c" "$n" 1 5 --notification.chunk-size="$c" --notification.batch-size=1000
  done
done
for c in 500 1000 2000 5000; do
  ./run-scenario.sh mulkkam-perf:batch-size "chunk$c" 1000000 0 1 --notification.chunk-size="$c" --notification.batch-size=1000
done
echo MATRIX_DONE
