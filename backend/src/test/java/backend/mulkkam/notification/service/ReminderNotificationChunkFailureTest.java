package backend.mulkkam.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;

import backend.mulkkam.member.domain.Member;
import backend.mulkkam.member.repository.MemberRepository;
import backend.mulkkam.member.domain.vo.MemberNickname;
import backend.mulkkam.notification.domain.ReminderSchedule;
import backend.mulkkam.notification.dto.ReminderTargetRow;
import backend.mulkkam.notification.repository.NotificationBatchRepository;
import backend.mulkkam.notification.repository.ReminderScheduleRepository;
import backend.mulkkam.support.fixture.ReminderScheduleFixtureBuilder;
import backend.mulkkam.support.fixture.member.MemberFixtureBuilder;
import backend.mulkkam.support.service.ServiceIntegrationTest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Pageable;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

class ReminderNotificationChunkFailureTest extends ServiceIntegrationTest {

    private static final int CHUNK_SIZE = 1_000;
    private static final int TARGET_COUNT = 10_000;
    private static final int FAILED_CHUNK = 3;
    private static final LocalTime TARGET_TIME = LocalTime.of(14, 0);

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private ReminderScheduleRepository reminderScheduleRepository;

    @Autowired
    private ReminderNotificationChunkFixture fixture;

    @MockitoSpyBean
    private NotificationBatchRepository notificationBatchRepository;

    @DisplayName("1만 명(청크 10개) 중 3번째 청크 저장이 실패하면 그 청크만 빠지고 나머지 9,000명은 저장된다")
    @Test
    void savesOtherChunksWhenOneChunkFails() {
        // given
        List<Member> members = new ArrayList<>();
        for (int i = 0; i < TARGET_COUNT; i++) {
            members.add(MemberFixtureBuilder.builder()
                    .memberNickname(new MemberNickname("m" + i))
                    .build());
        }
        members = memberRepository.saveAll(members);
        Collections.shuffle(members, new Random(42));
        List<ReminderSchedule> schedules = members.stream()
                .map(member -> ReminderScheduleFixtureBuilder.withMember(member).schedule(TARGET_TIME).build())
                .toList();
        reminderScheduleRepository.saveAll(schedules);

        List<ReminderTargetRow> targets = reminderScheduleRepository
                .findAllActiveTargetsBySchedule(TARGET_TIME, null, Pageable.unpaged())
                .stream()
                .sorted(Comparator.comparing(ReminderTargetRow::scheduleId))
                .toList();
        Set<Long> failedMemberIds = new HashSet<>(targets.subList((FAILED_CHUNK - 1) * CHUNK_SIZE, FAILED_CHUNK * CHUNK_SIZE)
                .stream()
                .map(ReminderTargetRow::memberId)
                .toList());
        List<Long> expected = targets.stream()
                .map(ReminderTargetRow::memberId)
                .filter(memberId -> !failedMemberIds.contains(memberId))
                .toList();

        AtomicInteger calls = new AtomicInteger();
        doAnswer(invocation -> {
            if (calls.incrementAndGet() == FAILED_CHUNK) {
                throw new DataAccessResourceFailureException("주입한 저장 실패");
            }
            return invocation.callRealMethod();
        }).when(notificationBatchRepository).batchInsert(anyList(), anyInt());

        // when
        notificationService.processReminderNotifications(LocalDateTime.of(LocalDate.now(), TARGET_TIME));

        // then
        List<Long> actual = fixture.savedReminderMemberIds();
        assertThat(actual).hasSize(TARGET_COUNT - CHUNK_SIZE);
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }
}
