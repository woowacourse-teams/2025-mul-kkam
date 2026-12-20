package backend.mulkkam.notification.repository;

import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;

import backend.mulkkam.member.domain.Member;
import backend.mulkkam.member.domain.vo.MemberNickname;
import backend.mulkkam.member.repository.MemberRepository;
import backend.mulkkam.notification.domain.ReminderSchedule;
import backend.mulkkam.notification.dto.ReminderTargetRow;
import backend.mulkkam.support.fixture.ReminderScheduleFixtureBuilder;
import backend.mulkkam.support.fixture.member.MemberFixtureBuilder;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;


@DataJpaTest
class ReminderScheduleRepositoryTest {

    @Autowired
    private ReminderScheduleRepository reminderScheduleRepository;

    @Autowired
    private MemberRepository memberRepository;

    private Member enabledMember1;
    private Member enabledMember2;
    private Member disabledMember;

    @BeforeEach
    void setUp() {
        enabledMember1 = createMember("회원1", true);
        enabledMember2 = createMember("회원2", true);
        disabledMember = createMember("회원3", false);

        memberRepository.saveAll(List.of(enabledMember1, enabledMember2, disabledMember));
    }

    @DisplayName("특정 시각의 스케줄 ID와 멤버 ID를 조회한다. 리마인더를 껐는지는 여기서 거르지 않는다")
    @Test
    void success_findAllTargetsBySchedule() {
        // given
        LocalTime targetTime = LocalTime.of(14, 30);

        ReminderSchedule schedule1 = createReminderSchedule(enabledMember1, targetTime);
        ReminderSchedule schedule2 = createReminderSchedule(enabledMember2, targetTime);
        ReminderSchedule schedule3 = createReminderSchedule(disabledMember, targetTime);
        ReminderSchedule otherTime = createReminderSchedule(enabledMember1, LocalTime.of(14, 31));

        reminderScheduleRepository.saveAll(List.of(schedule1, schedule2, schedule3, otherTime));

        // when
        Pageable pageable = PageRequest.of(0, 10);
        List<ReminderTargetRow> result = reminderScheduleRepository.findAllTargetsBySchedule(
                targetTime, null, pageable
        );

        // then
        assertThat(result).containsExactlyInAnyOrder(
                new ReminderTargetRow(schedule1.getId(), enabledMember1.getId()),
                new ReminderTargetRow(schedule2.getId(), enabledMember2.getId()),
                new ReminderTargetRow(schedule3.getId(), disabledMember.getId())
        );
    }

    @DisplayName("리마인더를 켠 멤버 ID만 거른다")
    @Test
    void success_findReminderEnabledIdsIn() {
        // when
        List<Long> result = memberRepository.findReminderEnabledIdsIn(List.of(
                enabledMember1.getId(), enabledMember2.getId(), disabledMember.getId()
        ));

        // then
        assertThat(result).containsExactlyInAnyOrder(enabledMember1.getId(), enabledMember2.getId());
    }

    private Member createMember(String nickname, boolean isReminderEnabled) {
        return MemberFixtureBuilder.builder()
                .memberNickname(new MemberNickname(nickname))
                .isReminderEnabled(isReminderEnabled)
                .build();
    }

    private ReminderSchedule createReminderSchedule(Member member, LocalTime schedule) {
        return ReminderScheduleFixtureBuilder.withMember(member)
                .schedule(schedule)
                .build();
    }
}
