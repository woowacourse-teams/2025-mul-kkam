package backend.mulkkam.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import backend.mulkkam.member.domain.Member;
import backend.mulkkam.notification.repository.ReminderScheduleRepository;
import backend.mulkkam.support.fixture.ReminderScheduleFixtureBuilder;
import backend.mulkkam.support.service.ServiceIntegrationTest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "notification.chunk-size=" + ReminderNotificationChunkTest.CHUNK_SIZE)
class ReminderNotificationChunkTest extends ServiceIntegrationTest {

    static final int CHUNK_SIZE = 3;

    private static final LocalTime TARGET_TIME = LocalTime.of(14, 0);
    private static final LocalTime OTHER_TIME = LocalTime.of(19, 0);

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private ReminderScheduleRepository reminderScheduleRepository;

    @Autowired
    private ReminderNotificationChunkFixture fixture;

    @DisplayName("청크 경계 전후의 대상 수에서도 청크로 나눠 저장한 알림이 한 번에 조회한 대상과 같다")
    @ParameterizedTest(name = "대상 {0}명, 청크 크기 " + CHUNK_SIZE)
    @ValueSource(ints = {0, 1, CHUNK_SIZE - 1, CHUNK_SIZE, CHUNK_SIZE + 1, CHUNK_SIZE * 2})
    void savesEachTargetExactlyOnce(int targetCount) {
        // given
        List<Member> members = new ArrayList<>();
        for (int i = 0; i < targetCount; i++) {
            members.add(fixture.saveMember(i));
        }
        for (Member member : members) {
            reminderScheduleRepository.save(ReminderScheduleFixtureBuilder.withMember(member)
                    .schedule(OTHER_TIME)
                    .build());
        }
        Collections.reverse(members);
        for (Member member : members) {
            reminderScheduleRepository.save(ReminderScheduleFixtureBuilder.withMember(member)
                    .schedule(TARGET_TIME)
                    .build());
        }
        List<Long> expected = fixture.expectedMemberIds(TARGET_TIME);

        // when
        notificationService.processReminderNotifications(LocalDateTime.of(LocalDate.now(), TARGET_TIME));

        // then
        List<Long> actual = fixture.savedReminderMemberIds();
        assertThat(expected).hasSize(targetCount);
        assertThat(actual).hasSameSizeAs(expected);
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }
}
