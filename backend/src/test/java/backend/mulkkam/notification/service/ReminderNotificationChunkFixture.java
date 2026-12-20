package backend.mulkkam.notification.service;

import backend.mulkkam.member.domain.Member;
import backend.mulkkam.member.domain.vo.MemberNickname;
import backend.mulkkam.member.repository.MemberRepository;
import backend.mulkkam.notification.dto.ReminderTargetRow;
import backend.mulkkam.notification.repository.ReminderScheduleRepository;
import backend.mulkkam.support.fixture.member.MemberFixtureBuilder;
import java.time.LocalTime;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class ReminderNotificationChunkFixture {

    private final MemberRepository memberRepository;
    private final ReminderScheduleRepository reminderScheduleRepository;
    private final JdbcTemplate jdbcTemplate;

    ReminderNotificationChunkFixture(
            MemberRepository memberRepository,
            ReminderScheduleRepository reminderScheduleRepository,
            JdbcTemplate jdbcTemplate
    ) {
        this.memberRepository = memberRepository;
        this.reminderScheduleRepository = reminderScheduleRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    Member saveMember(int index) {
        return memberRepository.save(MemberFixtureBuilder.builder()
                .memberNickname(new MemberNickname("m" + index))
                .build());
    }

    /**
     * 정답: 그 시각 대상을 청크로 나누지 않고 한 번에 조회한 회원 ID
     */
    List<Long> expectedMemberIds(LocalTime schedule) {
        return reminderScheduleRepository.findAllActiveTargetsBySchedule(schedule, null, Pageable.unpaged())
                .stream()
                .map(ReminderTargetRow::memberId)
                .toList();
    }

    List<Long> savedReminderMemberIds() {
        return jdbcTemplate.queryForList(
                "SELECT member_id FROM notification WHERE notification_type = 'REMIND'",
                Long.class
        );
    }
}
