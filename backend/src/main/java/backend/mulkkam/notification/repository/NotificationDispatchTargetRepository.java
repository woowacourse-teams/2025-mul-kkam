package backend.mulkkam.notification.repository;

import backend.mulkkam.device.dto.DeviceTokenRow;
import backend.mulkkam.notification.domain.DispatchTargetStatus;
import backend.mulkkam.notification.dto.DispatchTargetResult;
import backend.mulkkam.notification.dto.DispatchTargetRow;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 수신자 행은 청크마다 수천 건씩 쓰고 고쳐서 JDBC 배치로 다룬다.
 */
@RequiredArgsConstructor
@Repository
public class NotificationDispatchTargetRepository {

    private final JdbcTemplate jdbcTemplate;

    /**
     * 같은 묶음에 같은 토큰은 UNIQUE(dispatch_id, token)에 걸려 건너뛴다. 같은 구간을 다시 읽어도 기록은 하나.
     */
    public void insertIgnoringDuplicates(Long dispatchId, List<DeviceTokenRow> tokens, int batchSize) {
        String sql = "INSERT IGNORE INTO notification_dispatch_target (dispatch_id, member_id, token, status) VALUES (?, ?, ?, ?)";
        for (int from = 0; from < tokens.size(); from += batchSize) {
            List<DeviceTokenRow> batch = tokens.subList(from, Math.min(from + batchSize, tokens.size()));
            jdbcTemplate.batchUpdate(sql, new BatchPreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps, int i) throws SQLException {
                    DeviceTokenRow row = batch.get(i);
                    ps.setLong(1, dispatchId);
                    ps.setLong(2, row.memberId());
                    ps.setString(3, row.token());
                    ps.setString(4, DispatchTargetStatus.READY.name());
                }

                @Override
                public int getBatchSize() {
                    return batch.size();
                }
            });
        }
    }

    /**
     * 아직 받지 않은 기기(READY, RETRY)를 ID 순으로 limit개씩.
     */
    public List<DispatchTargetRow> findSendable(Long dispatchId, Long afterId, int limit) {
        List<String> sendable = DispatchTargetStatus.SENDABLE.stream().map(Enum::name).toList();
        String placeholders = String.join(", ", Collections.nCopies(sendable.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(dispatchId);
        args.addAll(sendable);
        args.add(afterId);
        args.add(limit);
        return jdbcTemplate.query("""
                        SELECT id, token
                        FROM notification_dispatch_target
                        WHERE dispatch_id = ?
                          AND status IN (%s)
                          AND id > ?
                        ORDER BY id
                        LIMIT ?
                        """.formatted(placeholders),
                (rs, rowNum) -> new DispatchTargetRow(rs.getLong("id"), rs.getString("token")),
                args.toArray()
        );
    }

    /**
     * afterId 뒤에 한 번도 보내지 않은 기기(READY)가 있는지. (dispatch_id) 인덱스 안에서 id 범위로 찾는다.
     */
    public boolean existsReadyAfter(Long dispatchId, Long afterId) {
        return !jdbcTemplate.queryForList("""
                        SELECT id
                        FROM notification_dispatch_target
                        WHERE dispatch_id = ?
                          AND id > ?
                          AND status = ?
                        LIMIT 1
                        """,
                Long.class, dispatchId, afterId, DispatchTargetStatus.READY.name()
        ).isEmpty();
    }

    public void updateResults(List<DispatchTargetResult> results, LocalDateTime attemptedAt) {
        Timestamp timestamp = Timestamp.valueOf(attemptedAt);
        jdbcTemplate.batchUpdate("""
                        UPDATE notification_dispatch_target
                        SET status = ?, sent_at = ?, last_attempt_at = ?, last_error = ?
                        WHERE id = ?
                        """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        DispatchTargetResult result = results.get(i);
                        ps.setString(1, result.status().name());
                        ps.setTimestamp(2, result.status().isSent() ? timestamp : null);
                        ps.setTimestamp(3, timestamp);
                        ps.setString(4, result.error());
                        ps.setLong(5, result.id());
                    }

                    @Override
                    public int getBatchSize() {
                        return results.size();
                    }
                });
    }

    /**
     * 시도 횟수를 다 쓴 묶음의 남은 RETRY 기기를 최종 실패로 남긴다.
     */
    public int failRemainingRetries(Long dispatchId) {
        return jdbcTemplate.update(
                "UPDATE notification_dispatch_target SET status = ? WHERE dispatch_id = ? AND status = ?",
                DispatchTargetStatus.FAIL.name(), dispatchId, DispatchTargetStatus.RETRY.name()
        );
    }
}
