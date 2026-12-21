package backend.mulkkam.notification.service;

import static backend.mulkkam.common.exception.errorCode.BadRequestErrorCode.INVALID_PAGE_SIZE_RANGE;
import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import backend.mulkkam.averageTemperature.dto.CreateTokenNotificationRequest;
import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.common.dto.MemberDetails;
import backend.mulkkam.common.exception.CommonException;
import backend.mulkkam.common.infrastructure.fcm.domain.Action;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTokensRequest;
import backend.mulkkam.device.domain.Device;
import backend.mulkkam.device.repository.DeviceRepository;
import backend.mulkkam.member.domain.Member;
import backend.mulkkam.member.repository.MemberRepository;
import backend.mulkkam.notification.domain.Notification;
import backend.mulkkam.notification.domain.NotificationType;
import backend.mulkkam.notification.dto.ReadNotificationRow;
import backend.mulkkam.notification.dto.ReminderTargetRow;
import backend.mulkkam.notification.dto.request.ReadNotificationsRequest;
import backend.mulkkam.notification.dto.response.GetUnreadNotificationsCountResponse;
import backend.mulkkam.notification.dto.response.NotificationResponse;
import backend.mulkkam.notification.dto.response.ReadNotificationsResponse;
import backend.mulkkam.notification.repository.NotificationRepository;
import backend.mulkkam.notification.repository.ReminderScheduleRepository;
import backend.mulkkam.support.fixture.member.MemberFixtureBuilder;
import backend.mulkkam.support.fixture.notification.NotificationFixtureBuilder;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.mockito.ArgumentCaptor;
import org.assertj.core.api.AssertionsForClassTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class NotificationServiceUnitTest {

    private static final int DAY_LIMIT = 7;

    private final Long memberId = 1L;
    private final Member member = MemberFixtureBuilder.builder().buildWithId(memberId);

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private DeviceRepository deviceRepository;

    @Mock
    private ApplicationEventPublisher publisher;

    @Mock
    private NotificationChunkProcessor notificationChunkProcessor;

    @Mock
    private ReminderScheduleRepository reminderScheduleRepository;

    @Mock
    private MemberRepository memberRepository;

    @InjectMocks
    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(notificationService, "chunkSize", 1_000);
    }

    @DisplayName("알림 조회 기능을 사용할 때")
    @Nested
    class GetNotificationsAfter {

        private final LocalDateTime requestTime = LocalDateTime.of(2025, 8, 7, 10, 10);
        private final LocalDateTime limitStartDateTime = requestTime.minusDays(DAY_LIMIT);
        private final int defaultSize = 5;

        private List<ReadNotificationRow> createReadNotificationRows(LocalDate... dates) {
            return Arrays.stream(dates)
                    .map(date -> new ReadNotificationRow(null, date.atStartOfDay(), "c", NotificationType.SUGGESTION,
                            false, 1000, false))
                    .toList();
        }

        @DisplayName("요청 날짜로부터 7일 내의 최신순으로 데이터만이 불러와진다")
        @Test
        void success_returnsNotificationsWithin7DaysSortedByLatest() {
            // given
            Long lastId = 10L;
            ReadNotificationsRequest request = new ReadNotificationsRequest(lastId, requestTime, defaultSize);

            when(notificationRepository.findByCursorRows(memberId, lastId, limitStartDateTime,
                    Pageable.ofSize(defaultSize + 1)))
                    .thenReturn(createReadNotificationRows(
                            LocalDate.of(2025, 8, 9),
                            LocalDate.of(2025, 8, 8),
                            LocalDate.of(2025, 8, 7),
                            LocalDate.of(2025, 8, 6),
                            LocalDate.of(2025, 8, 5)
                    ));

            // when
            ReadNotificationsResponse response = notificationService.readNotificationsAfter(request,
                    new MemberDetails(member));

            // then
            List<NotificationResponse> results = response.readNotificationResponses();
            List<LocalDateTime> createdAts = results.stream()
                    .map(NotificationResponse::createdAt)
                    .toList();

            assertSoftly(softly -> {
                softly.assertThat(results).hasSize(defaultSize);
                results.forEach(r -> softly.assertThat(r.createdAt()).isAfterOrEqualTo(limitStartDateTime));
                results.forEach(r -> softly.assertThat(r.isRead()).isFalse());
                softly.assertThat(createdAts).isSortedAccordingTo(Comparator.reverseOrder());
            });
        }

        @DisplayName("조회된 데이터가 size와 동일할 경우 size만큼 불러와진다")
        @Test
        void success_returnsAllWhenDataSizeEqualsRequestSize() {
            // given
            Long lastId = 6L;
            when(notificationRepository.findByCursorRows(memberId, lastId, limitStartDateTime,
                    Pageable.ofSize(defaultSize + 1)))
                    .thenReturn(createReadNotificationRows(
                            LocalDate.of(2025, 8, 9),
                            LocalDate.of(2025, 8, 8),
                            LocalDate.of(2025, 8, 7),
                            LocalDate.of(2025, 8, 6),
                            LocalDate.of(2025, 8, 5)
                    ));

            ReadNotificationsRequest request = new ReadNotificationsRequest(lastId, requestTime, defaultSize);

            // when
            ReadNotificationsResponse response = notificationService.readNotificationsAfter(request,
                    new MemberDetails(member));

            // then
            AssertionsForClassTypes.assertThat(response.readNotificationResponses().size()).isEqualTo(defaultSize);
        }

        @DisplayName("요청 갯수보다 작아도 예외 없이 데이터가 불러와진다")
        @Test
        void success_returnsLessDataWhenAvailableDataIsLessThanSize() {
            // given
            Long lastId = 6L;
            List<ReadNotificationRow> readNotificationRows = createReadNotificationRows(
                    LocalDate.of(2025, 8, 9),
                    LocalDate.of(2025, 8, 8),
                    LocalDate.of(2025, 8, 7),
                    LocalDate.of(2025, 8, 6),
                    LocalDate.of(2025, 8, 5)
            );
            when(notificationRepository.findByCursorRows(memberId, lastId, limitStartDateTime, Pageable.ofSize(10 + 1)))
                    .thenReturn(readNotificationRows);

            ReadNotificationsRequest request = new ReadNotificationsRequest(lastId, requestTime, 10);

            // when
            ReadNotificationsResponse response = notificationService.readNotificationsAfter(request,
                    new MemberDetails(member));

            // then
            AssertionsForClassTypes.assertThat(response.readNotificationResponses().size())
                    .isEqualTo(readNotificationRows.size());
        }

        @DisplayName("lastId가 null이 들어오면 맨 마지막부터 불러와진다")
        @Test
        void success_returnsFromLatestWhenLastIdIsNull() {
            // given
            Notification latestNotification = NotificationFixtureBuilder
                    .withMember(member)
                    .createdAt(LocalDateTime.of(2025, 8, 9, 0, 0, 0))
                    .build();

            List<ReadNotificationRow> readNotificationRows = createReadNotificationRows(
                    LocalDate.of(2025, 8, 9),
                    LocalDate.of(2025, 8, 8),
                    LocalDate.of(2025, 8, 7),
                    LocalDate.of(2025, 8, 6),
                    LocalDate.of(2025, 8, 5)
            );

            when(notificationRepository.findLatestRows(memberId, limitStartDateTime, Pageable.ofSize(defaultSize + 1)))
                    .thenReturn(readNotificationRows);

            ReadNotificationsRequest request = new ReadNotificationsRequest(null, requestTime, defaultSize);

            // when
            ReadNotificationsResponse response = notificationService.readNotificationsAfter(request,
                    new MemberDetails(member));

            // then
            List<NotificationResponse> readNotificationResponses = response.readNotificationResponses();

            assertSoftly(softly -> {
                softly.assertThat(readNotificationResponses.size()).isEqualTo(defaultSize);
                softly.assertThat(readNotificationResponses.getFirst().createdAt())
                        .isEqualTo(latestNotification.getCreatedAt());
            });
        }

        @DisplayName("size가 음수일 때 예외가 발생한다")
        @Test
        void error_throwsExceptionWhenSizeIsNegative() {
            // given
            ReadNotificationsRequest request = new ReadNotificationsRequest(6L, requestTime, -1);

            // when & then
            AssertionsForClassTypes.assertThatThrownBy(
                            () -> notificationService.readNotificationsAfter(request, new MemberDetails(member)))
                    .isInstanceOf(CommonException.class)
                    .hasMessage(INVALID_PAGE_SIZE_RANGE.name());
        }
    }

    @DisplayName("토큰 방식의 알림을 생성 및 전송 할 때")
    @Nested
    class CreateAndSendTokenNotification {

        @DisplayName("올바른 데이터로 요청이 성공한다")
        @Test
        void success_validInput() {
            // given
            Device device = mock(Device.class);
            when(device.getToken()).thenReturn("token-1");
            when(device.getPlatform()).thenReturn(DevicePlatform.ANDROID);

            when(deviceRepository.findAllByMember(member))
                    .thenReturn(List.of(device));
            when(notificationRepository.save(any(Notification.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            CreateTokenNotificationRequest createTokenNotificationRequest = new CreateTokenNotificationRequest(
                    "title",
                    "body",
                    member,
                    Action.GO_HOME,
                    NotificationType.NOTICE,
                    LocalDateTime.of(2025, 1, 2, 3, 4)
            );

            // when
            notificationService.createAndSendTokenNotification(createTokenNotificationRequest);

            // then
            verify(notificationRepository).save(
                    argThat(notification ->
                            notification.getNotificationType() == NotificationType.NOTICE &&
                                    notification.getContent().equals("body") &&
                                    notification.getCreatedAt().equals(LocalDateTime.of(2025, 1, 2, 3, 4)) &&
                                    notification.getMember() == member
                    ));

            verify(deviceRepository).findAllByMember(member);

            verify(publisher).publishEvent(
                    argThat((SendMessageByFcmTokensRequest evt) ->
                            evt.title().equals("title")
                                    && evt.body().equals("body")
                                    && evt.allTokens().equals(List.of("token-1"))
                                    && evt.platform() == DevicePlatform.ANDROID
                                    && evt.action() == Action.GO_HOME)
            );
        }

        @DisplayName("플랫폼이 다른 디바이스가 있으면 플랫폼별로 이벤트가 발행된다")
        @Test
        void success_publishEventByPlatform() {
            // given
            Device androidDevice = mock(Device.class);
            when(androidDevice.getToken()).thenReturn("token-android");
            when(androidDevice.getPlatform()).thenReturn(DevicePlatform.ANDROID);

            Device iosDevice = mock(Device.class);
            when(iosDevice.getToken()).thenReturn("token-ios");
            when(iosDevice.getPlatform()).thenReturn(DevicePlatform.IOS);

            when(deviceRepository.findAllByMember(member))
                    .thenReturn(List.of(androidDevice, iosDevice));
            when(notificationRepository.save(any(Notification.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            CreateTokenNotificationRequest createTokenNotificationRequest = new CreateTokenNotificationRequest(
                    "title",
                    "body",
                    member,
                    Action.GO_HOME,
                    NotificationType.NOTICE,
                    LocalDateTime.of(2025, 1, 2, 3, 4)
            );

            // when
            notificationService.createAndSendTokenNotification(createTokenNotificationRequest);

            // then
            ArgumentCaptor<SendMessageByFcmTokensRequest> captor = ArgumentCaptor.forClass(
                    SendMessageByFcmTokensRequest.class);
            verify(publisher, times(2)).publishEvent(captor.capture());

            List<SendMessageByFcmTokensRequest> events = captor.getAllValues();
            assertSoftly(softly -> {
                softly.assertThat(events).hasSize(2);
                softly.assertThat(events).anyMatch(event ->
                        event.platform() == DevicePlatform.ANDROID
                                && event.allTokens().equals(List.of("token-android"))
                );
                softly.assertThat(events).anyMatch(event ->
                        event.platform() == DevicePlatform.IOS
                                && event.allTokens().equals(List.of("token-ios"))
                );
            });
        }
    }

    @DisplayName("알림 개수를 조회하고자 할 때")
    @Nested
    class GetNotificationsCount {

        @DisplayName("안 읽은 알림의 갯수를 반환한다")
        @ParameterizedTest
        @ValueSource(longs = {0L, 1L, 3L})
        void success_validMember(long count) {
            // given
            when(notificationRepository.countUnReadByMemberId(any(Long.class), any())).thenReturn(count);

            // when
            GetUnreadNotificationsCountResponse getUnreadNotificationsCountResponse = notificationService.getUnReadNotificationsCount(
                    new MemberDetails(member), LocalDateTime.now());

            // then
            assertThat(getUnreadNotificationsCountResponse.count()).isEqualTo(count);
        }
    }

    @DisplayName("리마인더 알림을 처리할 때")
    @Nested
    class ProcessReminderNotifications {

        @DisplayName("스케줄에 해당하는 멤버 ID로 청크를 저장·전송한다")
        @Test
        void success_whenSchedulesExist() {
            // given
            LocalDateTime now = LocalDateTime.of(2025, 1, 15, 14, 30);

            when(reminderScheduleRepository.findAllTargetsBySchedule(
                    eq(now.toLocalTime()),
                    isNull(),
                    any(Pageable.class)
            )).thenReturn(List.of(
                    new ReminderTargetRow(10L, 1L),
                    new ReminderTargetRow(20L, 2L)
            ));
            when(memberRepository.findReminderEnabledIdsIn(List.of(1L, 2L))).thenReturn(List.of(1L, 2L));

            // when
            notificationService.processReminderNotifications(now);

            // then
            verify(notificationChunkProcessor).saveAndRecordDispatch(
                    eq(List.of(1L, 2L)),
                    argThat(message -> message.template().type() == NotificationType.REMIND
                            && message.templateKey().equals("REMIND_1")),
                    eq(now)
            );
            verify(publisher, never()).publishEvent(any());
        }

        @DisplayName("리마인더를 끈 멤버는 빼고 저장·전송하고, 다음 커서는 읽은 마지막 스케줄 ID로 넘긴다")
        @Test
        void success_excludesReminderDisabledMembers() {
            // given
            ReflectionTestUtils.setField(notificationService, "chunkSize", 2);
            LocalDateTime now = LocalDateTime.of(2025, 1, 15, 14, 0);

            when(reminderScheduleRepository.findAllTargetsBySchedule(
                    eq(now.toLocalTime()),
                    isNull(),
                    any(Pageable.class)
            )).thenReturn(List.of(
                    new ReminderTargetRow(10L, 1L),
                    new ReminderTargetRow(20L, 2L)
            ));
            when(reminderScheduleRepository.findAllTargetsBySchedule(
                    eq(now.toLocalTime()),
                    eq(20L),
                    any(Pageable.class)
            )).thenReturn(List.of());
            when(memberRepository.findReminderEnabledIdsIn(List.of(1L, 2L))).thenReturn(List.of(2L));

            // when
            notificationService.processReminderNotifications(now);

            // then
            verify(notificationChunkProcessor).saveAndRecordDispatch(eq(List.of(2L)), any(), any());
        }

        @DisplayName("청크의 멤버가 모두 리마인더를 껐으면 저장·전송하지 않는다")
        @Test
        void success_whenAllMembersDisabled() {
            // given
            LocalDateTime now = LocalDateTime.of(2025, 1, 15, 14, 0);

            when(reminderScheduleRepository.findAllTargetsBySchedule(
                    eq(now.toLocalTime()),
                    isNull(),
                    any(Pageable.class)
            )).thenReturn(List.of(new ReminderTargetRow(10L, 1L)));
            when(memberRepository.findReminderEnabledIdsIn(List.of(1L))).thenReturn(List.of());

            // when
            notificationService.processReminderNotifications(now);

            // then
            verify(notificationChunkProcessor, never()).saveAndRecordDispatch(anyList(), any(), any());
        }

        @DisplayName("초 단위가 있는 시각으로 실행해도 분 단위로 잘라 조회한다")
        @Test
        void success_truncatesSecondsOfNow() {
            // given
            LocalDateTime now = LocalDateTime.of(2025, 1, 15, 14, 0, 0, 123_000_000);

            when(reminderScheduleRepository.findAllTargetsBySchedule(
                    eq(LocalTime.of(14, 0)),
                    isNull(),
                    any(Pageable.class)
            )).thenReturn(List.of());

            // when
            notificationService.processReminderNotifications(now);

            // then
            verify(reminderScheduleRepository).findAllTargetsBySchedule(eq(LocalTime.of(14, 0)), isNull(), any(Pageable.class));
        }

        @DisplayName("스케줄이 비어있으면 청크를 처리하지 않는다")
        @Test
        void success_whenEmptySchedules() {
            // given
            LocalDateTime now = LocalDateTime.of(2025, 1, 15, 14, 0);

            when(reminderScheduleRepository.findAllTargetsBySchedule(
                    eq(now.toLocalTime()),
                    isNull(),
                    any(Pageable.class)
            )).thenReturn(List.of());

            // when
            notificationService.processReminderNotifications(now);

            // then
            verify(notificationChunkProcessor, never()).saveAndRecordDispatch(anyList(), any(), any());
        }

        @DisplayName("청크 저장이 실패하면 그 청크만 건너뛰고 다음 청크를 처리한다")
        @Test
        void success_skipsFailedChunk() {
            // given
            ReflectionTestUtils.setField(notificationService, "chunkSize", 2);
            LocalDateTime now = LocalDateTime.of(2025, 1, 15, 14, 0);

            when(reminderScheduleRepository.findAllTargetsBySchedule(
                    eq(now.toLocalTime()),
                    isNull(),
                    any(Pageable.class)
            )).thenReturn(List.of(
                    new ReminderTargetRow(10L, 1L),
                    new ReminderTargetRow(20L, 2L)
            ));
            when(reminderScheduleRepository.findAllTargetsBySchedule(
                    eq(now.toLocalTime()),
                    eq(20L),
                    any(Pageable.class)
            )).thenReturn(List.of(
                    new ReminderTargetRow(30L, 3L)
            ));
            when(memberRepository.findReminderEnabledIdsIn(List.of(1L, 2L))).thenReturn(List.of(1L, 2L));
            when(memberRepository.findReminderEnabledIdsIn(List.of(3L))).thenReturn(List.of(3L));
            doThrow(new DataAccessResourceFailureException("저장 실패"))
                    .when(notificationChunkProcessor).saveAndRecordDispatch(eq(List.of(1L, 2L)), any(), any());

            // when
            notificationService.processReminderNotifications(now);

            // then
            verify(notificationChunkProcessor).saveAndRecordDispatch(eq(List.of(3L)), any(), any());
        }

        @DisplayName("대상 조회가 실패하면 그 분의 처리를 멈춘다")
        @Test
        void error_whenReadFails() {
            // given
            LocalDateTime now = LocalDateTime.of(2025, 1, 15, 14, 0);

            when(reminderScheduleRepository.findAllTargetsBySchedule(
                    eq(now.toLocalTime()),
                    isNull(),
                    any(Pageable.class)
            )).thenThrow(new DataAccessResourceFailureException("조회 실패"));

            // when & then
            assertThatThrownBy(() -> notificationService.processReminderNotifications(now))
                    .isInstanceOf(DataAccessResourceFailureException.class);
            verify(notificationChunkProcessor, never()).saveAndRecordDispatch(anyList(), any(), any());
        }
    }
}
