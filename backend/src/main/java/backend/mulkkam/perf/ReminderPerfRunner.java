package backend.mulkkam.perf;

import backend.mulkkam.notification.service.ReminderScheduleService;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 측정용: 데이터를 넣고 매분 리마인더 처리를 워밍업 + 본 측정 횟수만큼 돌린 뒤 종료한다.
 * <p>
 * 한 번마다 notification 테이블을 비우고 System.gc()로 시작 힙을 맞춘 뒤,
 * 처리 시간, 힙 사용량 최고치(5ms 간격 샘플링), GC 횟수 증가분을 PERF_RESULT 한 줄로 남긴다.
 */
@Slf4j
@Profile("perf")
@Component
@RequiredArgsConstructor
public class ReminderPerfRunner implements ApplicationRunner {

    private static final LocalTime TARGET_TIME = LocalTime.of(14, 0);
    private static final LocalTime OTHER_TIME = LocalTime.of(19, 0);

    private final ReminderScheduleService reminderScheduleService;
    private final JdbcTemplate jdbcTemplate;
    private final ConfigurableApplicationContext context;

    @Value("${perf.members:10000}")
    private int members;

    @Value("${perf.warmup:1}")
    private int warmup;

    @Value("${perf.runs:5}")
    private int runs;

    @Value("${perf.label:unknown}")
    private String label;

    @Override
    public void run(ApplicationArguments args) throws Exception {
        log.info("PERF_START label={} members={} gc={}", label, members, gcNames());
        seed();
        int exitCode = 0;
        try {
            for (int i = 0; i < warmup + runs; i++) {
                runOnce(i < warmup ? "warmup" : "run" + (i - warmup + 1));
            }
        } catch (OutOfMemoryError e) {
            System.out.println("PERF_OOM label=" + label + " members=" + members + " message=" + e.getMessage());
            exitCode = 3;
        }
        int code = exitCode;
        System.exit(SpringApplication.exit(context, () -> code));
    }

    private void seed() {
        long start = System.nanoTime();
        truncate("notification", "device", "reminder_schedule", "member");
        jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET SESSION cte_max_recursion_depth = 10000000");
                statement.executeUpdate("""
                        INSERT INTO member (nickname, active_nickname, gender, weight, target_amount,
                                            is_marketing_notification_agreed, is_night_notification_agreed,
                                            is_reminder_enabled, member_role)
                        WITH RECURSIVE seq (n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < %d)
                        SELECT CONCAT('m', n), CONCAT('m', n), 'FEMALE', 50.0, 1500, false, false, true, 'MEMBER' FROM seq
                        """.formatted(members));
            }
            return null;
        });
        // 온보딩과 같이 회원마다 14시, 19시 스케줄 두 개. 스케줄 ID가 회원 ID와 어긋나도록 시각별로 나눠 넣는다
        jdbcTemplate.update("INSERT INTO reminder_schedule (member_id, schedule, created_at) SELECT id, ?, NOW() FROM member",
                OTHER_TIME);
        jdbcTemplate.update("INSERT INTO reminder_schedule (member_id, schedule, created_at) SELECT id, ?, NOW() FROM member",
                TARGET_TIME);
        jdbcTemplate.update("""
                INSERT INTO device (member_id, token, device_uuid, platform, created_at)
                SELECT id, CONCAT('perf-token-', id), CONCAT('perf-uuid-', id), 'ANDROID', NOW() FROM member
                """);
        // 대량 INSERT 직후에는 InnoDB 통계가 갱신되지 않아(카디널리티 1) 토큰 조회가 device 전체 스캔을 고른다.
        // 운영처럼 통계가 있는 상태에서 재려고 측정 전에 통계를 다시 계산한다
        jdbcTemplate.execute("ANALYZE TABLE member, reminder_schedule, device, notification");
        log.info("PERF_SEEDED members={} seconds={}", members, (System.nanoTime() - start) / 1e9);
    }

    private void truncate(String... tables) {
        jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET foreign_key_checks = 0");
                for (String table : tables) {
                    statement.execute("TRUNCATE TABLE " + table);
                }
                statement.execute("SET foreign_key_checks = 1");
            }
            return null;
        });
    }

    private void runOnce(String phase) throws InterruptedException {
        waitIfSchedulerMayOverlap();
        truncate("notification");
        System.gc();
        Thread.sleep(500);

        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        AtomicLong peak = new AtomicLong(memory.getHeapMemoryUsage().getUsed());
        AtomicBoolean sampling = new AtomicBoolean(true);
        Thread sampler = new Thread(() -> {
            while (sampling.get()) {
                peak.accumulateAndGet(memory.getHeapMemoryUsage().getUsed(), Math::max);
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "perf-heap-sampler");
        sampler.setDaemon(true);

        long[] gcBefore = gcCounts();
        sampler.start();
        long start = System.nanoTime();
        try {
            reminderScheduleService.executeReminderNotification(LocalDateTime.of(LocalDate.now(), TARGET_TIME));
        } finally {
            long elapsedNanos = System.nanoTime() - start;
            sampling.set(false);
            sampler.join();
            long[] gcAfter = gcCounts();
            Long saved = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notification", Long.class);
            System.out.printf(
                    "PERF_RESULT label=%s members=%d phase=%s elapsedMs=%.1f heapPeakMiB=%.1f youngGc=%d oldGc=%d concurrentGc=%d saved=%d%n",
                    label, members, phase, elapsedNanos / 1e6, peak.get() / 1024.0 / 1024.0,
                    gcAfter[0] - gcBefore[0], gcAfter[1] - gcBefore[1], gcAfter[2] - gcBefore[2], saved
            );
        }
    }

    /**
     * 매분 스케줄러가 실제 시각 14시·19시에 같은 데이터를 처리하면 결과가 섞이므로, 그 분 근처에서는 기다린다.
     */
    private void waitIfSchedulerMayOverlap() throws InterruptedException {
        while (nearScheduledMinute(LocalTime.now())) {
            Thread.sleep(10_000);
        }
    }

    private boolean nearScheduledMinute(LocalTime now) {
        for (LocalTime time : List.of(TARGET_TIME, OTHER_TIME)) {
            long diff = Math.abs(now.toSecondOfDay() - time.toSecondOfDay());
            if (diff < 180) {
                return true;
            }
        }
        return false;
    }

    /**
     * [young, old, concurrent] 순서. G1이면 "G1 Young Generation", "G1 Old Generation", "G1 Concurrent GC"
     */
    private long[] gcCounts() {
        long[] counts = new long[3];
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            String name = gc.getName();
            if (name.contains("Concurrent")) {
                counts[2] += gc.getCollectionCount();
            } else if (name.contains("Young") || name.equals("Copy") || name.contains("Scavenge")) {
                counts[0] += gc.getCollectionCount();
            } else {
                counts[1] += gc.getCollectionCount();
            }
        }
        return counts;
    }

    private List<String> gcNames() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream().map(GarbageCollectorMXBean::getName).toList();
    }
}
