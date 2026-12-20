package backend.mulkkam.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import backend.mulkkam.member.domain.Member;
import backend.mulkkam.notification.domain.ReminderSchedule;
import backend.mulkkam.notification.repository.ReminderScheduleRepository;
import backend.mulkkam.support.DatabaseCleaner;
import backend.mulkkam.support.fixture.ReminderScheduleFixtureBuilder;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterProperty;
import net.jqwik.api.lifecycle.BeforeTry;
import net.jqwik.spring.JqwikSpringSupport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.TestPropertySource;

@JqwikSpringSupport
@SpringBootTest(webEnvironment = WebEnvironment.NONE)
@TestPropertySource(properties = "notification.chunk-size=" + ReminderNotificationChunkTest.CHUNK_SIZE)
class ReminderNotificationChunkPropertyTest {

    private static final LocalTime TARGET_TIME = LocalTime.of(14, 0);
    private static final List<LocalTime> OTHER_TIMES = List.of(LocalTime.of(9, 0), LocalTime.of(19, 0));

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private ReminderScheduleRepository reminderScheduleRepository;

    @Autowired
    private ReminderNotificationChunkFixture fixture;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @BeforeTry
    void cleanBeforeTry() {
        databaseCleaner.clean();
    }

    @AfterProperty
    void cleanAfterProperty() {
        databaseCleaner.clean();
    }

    /**
     * 스케줄 생성 순서를 섞고, 다른 시각 스케줄을 섞고, 중간 스케줄을 지우고, 리마인더를 끈 회원을 섞어
     * 스케줄 ID와 회원 ID가 어긋난 데이터를 만든 뒤 정답(한 번에 조회)과 비교한다.
     */
    @Property(tries = 100)
    void chunkedResultEqualsSingleQuery(
            @ForAll @IntRange(min = 1, max = 15) int memberCount,
            @ForAll @IntRange(min = 0, max = 100) int targetPercent,
            @ForAll @IntRange(min = 0, max = 100) int otherTimePercent,
            @ForAll @IntRange(min = 0, max = 50) int deletePercent,
            @ForAll @IntRange(min = 0, max = 50) int reminderDisabledPercent,
            @ForAll Random random
    ) {
        // given
        List<Member> members = new ArrayList<>();
        for (int i = 0; i < memberCount; i++) {
            members.add(fixture.saveMember(i, random.nextInt(100) >= reminderDisabledPercent));
        }

        List<ReminderSchedule> schedules = new ArrayList<>();
        for (Member member : members) {
            if (random.nextInt(100) < targetPercent) {
                schedules.add(ReminderScheduleFixtureBuilder.withMember(member).schedule(TARGET_TIME).build());
            }
            for (LocalTime otherTime : OTHER_TIMES) {
                if (random.nextInt(100) < otherTimePercent) {
                    schedules.add(ReminderScheduleFixtureBuilder.withMember(member).schedule(otherTime).build());
                }
            }
        }
        Collections.shuffle(schedules, random);
        List<ReminderSchedule> saved = reminderScheduleRepository.saveAll(schedules);
        for (ReminderSchedule schedule : saved) {
            if (random.nextInt(100) < deletePercent) {
                reminderScheduleRepository.delete(schedule);
            }
        }
        List<Long> expected = fixture.expectedMemberIds(TARGET_TIME);

        // when
        notificationService.processReminderNotifications(LocalDateTime.of(LocalDate.now(), TARGET_TIME));

        // then
        List<Long> actual = fixture.savedReminderMemberIds();
        assertThat(actual).hasSameSizeAs(expected);
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }
}
