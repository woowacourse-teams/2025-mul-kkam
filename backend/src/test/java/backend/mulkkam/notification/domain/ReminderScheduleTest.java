package backend.mulkkam.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import backend.mulkkam.member.domain.Member;
import backend.mulkkam.support.fixture.member.MemberFixtureBuilder;
import java.time.LocalTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReminderScheduleTest {

    private final Member member = MemberFixtureBuilder.builder().build();

    @DisplayName("생성할 때 초 이하를 버려 분 단위로 저장한다")
    @Test
    void truncatesSecondsOnCreate() {
        ReminderSchedule reminderSchedule = new ReminderSchedule(member, LocalTime.of(10, 30, 15, 500));

        assertThat(reminderSchedule.getSchedule()).isEqualTo(LocalTime.of(10, 30));
    }

    @DisplayName("시각을 바꿀 때 초 이하를 버려 분 단위로 저장한다")
    @Test
    void truncatesSecondsOnModify() {
        ReminderSchedule reminderSchedule = new ReminderSchedule(member, LocalTime.of(10, 30));

        reminderSchedule.modifyTime(LocalTime.of(11, 45, 59));

        assertThat(reminderSchedule.getSchedule()).isEqualTo(LocalTime.of(11, 45));
    }
}
