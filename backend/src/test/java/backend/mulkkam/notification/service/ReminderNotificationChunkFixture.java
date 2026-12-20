package backend.mulkkam.notification.service;

import backend.mulkkam.member.domain.Member;
import backend.mulkkam.member.domain.vo.MemberNickname;
import backend.mulkkam.member.repository.MemberRepository;
import backend.mulkkam.notification.dto.ReminderTargetRow;
import backend.mulkkam.support.fixture.member.MemberFixtureBuilder;
import java.time.LocalTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class ReminderNotificationChunkFixture {

    private final MemberRepository memberRepository;
    private final JdbcTemplate jdbcTemplate;

    ReminderNotificationChunkFixture(
            MemberRepository memberRepository,
            JdbcTemplate jdbcTemplate
    ) {
        this.memberRepository = memberRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    Member saveMember(int index) {
        return saveMember(index, true);
    }

    /**
     * 정답: 그 시각(시·분)의 대상을 청크로 나누지 않고 한 번에 조회한 회원 ID
     */
    List<Long> expectedMemberIds(LocalTime schedule) {
        return expectedTargets(schedule).stream()
                .map(ReminderTargetRow::memberId)
                .toList();
    }

    /**
     * 정답 대상을 스케줄 ID 순으로. 서비스 쿼리와 독립적으로 조인·시각 조건을 직접 쓴다.
     */
    List<ReminderTargetRow> expectedTargets(LocalTime schedule) {
        return jdbcTemplate.query("""
                        SELECT rs.id, rs.member_id
                        FROM reminder_schedule rs
                        JOIN member m ON m.id = rs.member_id
                        WHERE rs.deleted_at IS NULL
                          AND m.deleted_at IS NULL
                          AND m.is_reminder_enabled = TRUE
                          AND HOUR(rs.schedule) = ?
                          AND MINUTE(rs.schedule) = ?
                        ORDER BY rs.id
                        """,
                (rs, rowNum) -> new ReminderTargetRow(rs.getLong(1), rs.getLong(2)),
                schedule.getHour(),
                schedule.getMinute()
        );
    }

    Member saveMember(int index, boolean isReminderEnabled) {
        return memberRepository.save(MemberFixtureBuilder.builder()
                .memberNickname(new MemberNickname("m" + index))
                .isReminderEnabled(isReminderEnabled)
                .build());
    }

    List<Long> savedReminderMemberIds() {
        return jdbcTemplate.queryForList(
                "SELECT member_id FROM notification WHERE notification_type = 'REMIND'",
                Long.class
        );
    }
}
