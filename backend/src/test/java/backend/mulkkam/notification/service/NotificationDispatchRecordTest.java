package backend.mulkkam.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.device.repository.DeviceRepository;
import backend.mulkkam.member.domain.Member;
import backend.mulkkam.notification.domain.DispatchStatus;
import backend.mulkkam.notification.domain.NotificationDispatch;
import backend.mulkkam.notification.repository.NotificationDispatchRepository;
import backend.mulkkam.notification.repository.NotificationDispatchTargetRepository;
import backend.mulkkam.notification.repository.ReminderScheduleRepository;
import backend.mulkkam.support.fixture.DeviceFixtureBuilder;
import backend.mulkkam.support.fixture.ReminderScheduleFixtureBuilder;
import backend.mulkkam.support.service.ServiceIntegrationTest;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 리마인더 청크가 알림과 발송 기록(묶음·수신자)을 한 트랜잭션에 남기는지 확인한다.
 */
@TestPropertySource(properties = "notification.chunk-size=" + NotificationDispatchRecordTest.CHUNK_SIZE)
class NotificationDispatchRecordTest extends ServiceIntegrationTest {

    static final int CHUNK_SIZE = 3;

    private static final LocalTime TARGET_TIME = LocalTime.of(14, 0);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 20, 14, 0, 0, 120_000_000);

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private ReminderScheduleRepository reminderScheduleRepository;

    @Autowired
    private DeviceRepository deviceRepository;

    @Autowired
    private NotificationDispatchRepository notificationDispatchRepository;

    @Autowired
    private ReminderNotificationChunkFixture fixture;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean
    private NotificationDispatchTargetRepository notificationDispatchTargetRepository;

    @DisplayName("여러 청크의 대상이 분·문구·플랫폼마다 묶음 하나에 모이고, 기기마다 수신자 한 행이 READY로 남는다")
    @Test
    void recordsOneDispatchPerPlatformAcrossChunks() {
        // given: 7명(청크 3개), 회원 0은 기기 2대, 회원 6은 iOS
        for (int i = 0; i < 7; i++) {
            Member member = fixture.saveMember(i);
            reminderScheduleRepository.save(ReminderScheduleFixtureBuilder.withMember(member).schedule(TARGET_TIME).build());
            DevicePlatform platform = i == 6 ? DevicePlatform.IOS : DevicePlatform.ANDROID;
            deviceRepository.save(DeviceFixtureBuilder.withMember(member).token("t" + i).deviceUuid("u" + i).platform(platform).build());
            if (i == 0) {
                deviceRepository.save(DeviceFixtureBuilder.withMember(member).token("t0-tab").deviceUuid("u0-tab").build());
            }
        }

        // when
        notificationService.processReminderNotifications(NOW);

        // then
        List<NotificationDispatch> dispatches = notificationDispatchRepository.findAll();
        assertThat(dispatches).hasSize(2);
        assertThat(dispatches).allSatisfy(dispatch -> {
            assertThat(dispatch.getSendMinute()).isEqualTo(LocalDateTime.of(2026, 12, 20, 14, 0));
            assertThat(dispatch.getTemplateKey()).isEqualTo("REMIND_1");
            assertThat(dispatch.getStatus()).isEqualTo(DispatchStatus.WAITING);
            assertThat(dispatch.getAttemptCount()).isZero();
        });
        assertThat(targetTokens(DevicePlatform.ANDROID)).containsExactlyInAnyOrder("t0", "t0-tab", "t1", "t2", "t3", "t4", "t5");
        assertThat(targetTokens(DevicePlatform.IOS)).containsExactly("t6");
        assertThat(fixture.savedReminderMemberIds()).hasSize(7);
    }

    @DisplayName("같은 분을 다시 처리해도 묶음과 수신자 기록은 고유 키에 걸려 늘지 않는다")
    @Test
    void sameMinuteTwiceDoesNotDuplicateDispatchRecords() {
        // given
        for (int i = 0; i < 4; i++) {
            Member member = fixture.saveMember(i);
            reminderScheduleRepository.save(ReminderScheduleFixtureBuilder.withMember(member).schedule(TARGET_TIME).build());
            deviceRepository.save(DeviceFixtureBuilder.withMember(member).token("t" + i).deviceUuid("u" + i).build());
        }

        // when
        notificationService.processReminderNotifications(NOW);
        notificationService.processReminderNotifications(NOW.plusSeconds(20));

        // then
        assertThat(notificationDispatchRepository.count()).isEqualTo(1);
        assertThat(targetTokens(DevicePlatform.ANDROID)).containsExactlyInAnyOrder("t0", "t1", "t2", "t3");
    }

    @DisplayName("처리기가 묶음을 DONE으로 끝낸 뒤 같은 분 청크가 기기를 더 넣으면 묶음을 다시 보낼 차례로 연다")
    @Test
    void reopensDoneDispatchWhenChunkAddsTargets() {
        // given: 회원 0~2의 묶음을 처리기가 다 보내 DONE이 됨
        for (int i = 0; i < 3; i++) {
            saveRemindedMember(i);
        }
        notificationService.processReminderNotifications(NOW);
        jdbcTemplate.update("UPDATE notification_dispatch SET status = 'DONE', attempt_count = 1");
        jdbcTemplate.update("UPDATE notification_dispatch_target SET status = 'SENT'");

        // when: 같은 분 청크가 회원 3을 더 넣음
        saveRemindedMember(3);
        notificationService.processReminderNotifications(NOW.plusSeconds(20));

        // then
        NotificationDispatch reopened = notificationDispatchRepository.findAll().getFirst();
        assertThat(reopened.getStatus()).isEqualTo(DispatchStatus.WAITING);
        assertThat(reopened.getAttemptCount()).isZero();
        assertThat(jdbcTemplate.queryForList(
                "SELECT token FROM notification_dispatch_target WHERE status = 'READY'", String.class)).containsExactly("t3");
    }

    @DisplayName("발송 기록 저장이 실패하면 그 청크의 알림도 함께 롤백되고, 다른 청크는 알림과 기록이 같이 남는다")
    @Test
    void dispatchRecordFailureRollsBackNotificationsOfThatChunk() {
        // given: 6명(청크 2개), 두 번째 청크의 수신자 저장에서 실패
        for (int i = 0; i < 6; i++) {
            Member member = fixture.saveMember(i);
            reminderScheduleRepository.save(ReminderScheduleFixtureBuilder.withMember(member).schedule(TARGET_TIME).build());
            deviceRepository.save(DeviceFixtureBuilder.withMember(member).token("t" + i).deviceUuid("u" + i).build());
        }
        List<Long> secondChunkMemberIds = fixture.expectedMemberIds(TARGET_TIME).subList(3, 6);
        doThrow(new DataAccessResourceFailureException("주입한 기록 실패"))
                .when(notificationDispatchTargetRepository)
                .insertIgnoringDuplicates(anyLong(), org.mockito.ArgumentMatchers.argThat(
                        rows -> rows != null && rows.stream().anyMatch(row -> secondChunkMemberIds.contains(row.memberId()))
                ), anyInt());

        // when
        notificationService.processReminderNotifications(NOW);

        // then
        List<Long> savedMemberIds = fixture.savedReminderMemberIds();
        assertThat(savedMemberIds).hasSize(3).doesNotContainAnyElementsOf(secondChunkMemberIds);
        assertThat(targetTokens(DevicePlatform.ANDROID)).hasSize(3);
    }

    private void saveRemindedMember(int index) {
        Member member = fixture.saveMember(index);
        reminderScheduleRepository.save(ReminderScheduleFixtureBuilder.withMember(member).schedule(TARGET_TIME).build());
        deviceRepository.save(DeviceFixtureBuilder.withMember(member).token("t" + index).deviceUuid("u" + index).build());
    }

    private List<String> targetTokens(DevicePlatform platform) {
        return jdbcTemplate.queryForList("""
                SELECT t.token
                FROM notification_dispatch_target t
                JOIN notification_dispatch d ON d.id = t.dispatch_id
                WHERE d.platform = ? AND t.status = 'READY'
                """, String.class, platform.name());
    }
}
