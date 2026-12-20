# 리마인더 처리 측정 도구

매분 리마인더 처리(`ReminderScheduleService.executeReminderNotification`)의 실행 시간, 힙 최고치, GC 횟수를 같은 조건에서 잰다.

## 조건

- 앱: Docker `eclipse-temurin:21`, `-Xmx460m -Xms256m`, GC 로그(`/logs/gc.log`), OOM 시 힙 덤프
- DB: Docker `mysql:8.0` 기본 설정, 시나리오마다 컨테이너를 새로 띄움, `rewriteBatchedStatements=true`
- 커넥션 풀: Hikari 기본값(10)
- 데이터: 회원 N명, 회원마다 14시·19시 스케줄과 Android 기기 1개. 넣은 뒤 `ANALYZE TABLE`로 통계 갱신
- 전송: `NoOpFcmClient`로 FCM 호출만 끊음 (토큰 조회, 이벤트 발행, `@Async` 리스너는 그대로)
- 한 번 잴 때마다: `notification` 비우기 → `System.gc()` → 14시 처리 1번. 저장 건수가 N과 같은지 같이 기록
- 힙 최고치는 5ms 간격 샘플링의 최댓값, GC 횟수는 `GarbageCollectorMXBean` 증가분

## 사용법

측정할 코드를 별도 checkout(예: `git worktree add ../target <브랜치>`)에 두고, 이 디렉터리의 스크립트로 이미지를 만든다.

```bash
docker network create perf-net
perf/build-image.sh ../target/backend mulkkam-perf:<태그>
perf/run-scenario.sh mulkkam-perf:<태그> <라벨> <회원 수> <워밍업> <본 측정> [--notification.chunk-size=1000 ...]
python3 perf/summarize.py            # perf/results/*/result.txt → 중앙값(최소~최대)
```

`run-chunk-matrix.sh`는 청크 크기 실험 순서(기준선 → 청크당 트랜잭션 → 조회 쿼리 수정 → 청크 500/1,000/2,000/5,000)를 그대로 돌린다. 이미지 태그 `baseline`, `chunk-tx`, `query`, `batch-size`를 미리 만들어 둔다.

Firebase 키는 `make-dummy-firebase-key.sh`가 실행마다 만드는 가짜 키를 쓴다. 실제 프로젝트와 연결되지 않으며, 앱 시작 시 키 형식 검사만 통과시킨다.
