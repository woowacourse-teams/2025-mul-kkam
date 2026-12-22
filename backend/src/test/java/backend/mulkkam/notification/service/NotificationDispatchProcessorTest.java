package backend.mulkkam.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.common.infrastructure.fcm.domain.Action;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendDispatchByFcmTokensRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.response.FcmSendResult;
import backend.mulkkam.common.infrastructure.fcm.service.FcmClient;
import backend.mulkkam.device.dto.DeviceTokenRow;
import backend.mulkkam.member.domain.Member;
import backend.mulkkam.notification.domain.DispatchStatus;
import backend.mulkkam.notification.domain.NotificationDispatch;
import backend.mulkkam.notification.repository.NotificationDispatchRepository;
import backend.mulkkam.notification.repository.NotificationDispatchTargetRepository;
import backend.mulkkam.support.service.ServiceIntegrationTest;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class NotificationDispatchProcessorTest extends ServiceIntegrationTest {

    private static final LocalDateTime SEND_MINUTE = LocalDateTime.of(2026, 12, 20, 14, 0);

    @Autowired
    private NotificationDispatchProcessor notificationDispatchProcessor;

    @Autowired
    private NotificationDispatchRepository notificationDispatchRepository;

    @Autowired
    private NotificationDispatchTargetRepository notificationDispatchTargetRepository;

    @Autowired
    private NotificationDispatchRecorder notificationDispatchRecorder;

    @Autowired
    private ReminderNotificationChunkFixture fixture;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private FcmClient fcmClient;

    private Long memberId;

    @BeforeEach
    void saveMember() {
        Member member = fixture.saveMember(0);
        memberId = member.getId();
    }

    @DisplayName("모두 성공하면 수신자는 SENT와 발송 시각, 묶음은 DONE이 되고, 같은 묶음 키를 tag/apns-collapse-id로 보낸다")
    @Test
    void success_allSent() {
        // given
        NotificationDispatch dispatch = saveDispatch("a", "b", "c");
        respondWith(Map.of());

        // when
        notificationDispatchProcessor.processDue(SEND_MINUTE);

        // then
        assertThat(statusOf("a", "b", "c")).containsOnly("SENT");
        assertThat(sentAtCount()).isEqualTo(3);
        NotificationDispatch done = reload(dispatch);
        assertThat(done.getStatus()).isEqualTo(DispatchStatus.DONE);
        assertThat(done.getAttemptCount()).isEqualTo(1);
        verify(fcmClient).sendDispatchAsync(new SendDispatchByFcmTokensRequest(
                "물 마실 시간!", "지금 이 순간…", Action.GO_HOME, DevicePlatform.ANDROID,
                List.of("a", "b", "c"), "202612201400-REMIND_1"
        ));
    }

    @DisplayName("재시도할 수 있는 실패는 RETRY로 남고 2초 뒤 같은 묶음에서 그 기기에만 다시 보낸다")
    @Test
    void retryableErrorIsResentOnlyToThatDevice() {
        // given
        NotificationDispatch dispatch = saveDispatch("a", "b", "c");
        respondWith(Map.of("b", FcmSendResult.failure(true, "UNAVAILABLE")));
        LocalDateTime beforeFirst = LocalDateTime.now();

        // when
        notificationDispatchProcessor.processDue(SEND_MINUTE);

        // then
        assertThat(statusOf("a", "c")).containsOnly("SENT");
        assertThat(statusOf("b")).containsOnly("RETRY");
        NotificationDispatch waiting = reload(dispatch);
        assertThat(waiting.getStatus()).isEqualTo(DispatchStatus.WAITING);
        assertThat(waiting.getAttemptCount()).isEqualTo(1);
        assertThat(waiting.getNextAttemptAt()).isAfterOrEqualTo(beforeFirst.plusSeconds(2));

        // when: 다음 시도 시각 전에는 꺼내지 않고, 지난 뒤에는 RETRY인 b에만 보냄
        respondWith(Map.of());
        notificationDispatchProcessor.processDue(waiting.getNextAttemptAt().minusNanos(1_000));
        notificationDispatchProcessor.processDue(waiting.getNextAttemptAt());

        // then
        ArgumentCaptor<SendDispatchByFcmTokensRequest> requests = ArgumentCaptor.forClass(SendDispatchByFcmTokensRequest.class);
        verify(fcmClient, times(2)).sendDispatchAsync(requests.capture());
        assertThat(requests.getAllValues().get(1).tokens()).containsExactly("b");
        assertThat(statusOf("a", "b", "c")).containsOnly("SENT");
        assertThat(reload(dispatch).getStatus()).isEqualTo(DispatchStatus.DONE);
    }

    @DisplayName("재시도는 2·4·8초 간격으로 최대 3번이고, 그래도 실패하면 그 기기는 FAIL로 보관되고 묶음은 DONE이 된다")
    @Test
    void retryUpToThreeTimesThenFail() {
        // given
        NotificationDispatch dispatch = saveDispatch("a", "b");
        respondWith(Map.of("b", FcmSendResult.failure(true, "INTERNAL")));
        LocalDateTime now = SEND_MINUTE;

        // when
        for (int attempt = 1; attempt <= NotificationDispatch.MAX_ATTEMPTS; attempt++) {
            notificationDispatchProcessor.processDue(now);
            NotificationDispatch current = reload(dispatch);
            if (attempt < NotificationDispatch.MAX_ATTEMPTS) {
                assertThat(current.getStatus()).isEqualTo(DispatchStatus.WAITING);
                assertThat(java.time.Duration.between(lastAttemptOf("b"), current.getNextAttemptAt()).toSeconds())
                        .isEqualTo(2L << (attempt - 1));
                now = current.getNextAttemptAt();
            }
        }

        // then
        assertThat(statusOf("a")).containsOnly("SENT");
        assertThat(statusOf("b")).containsOnly("FAIL");
        assertThat(lastErrorOf("b")).isEqualTo("INTERNAL");
        NotificationDispatch done = reload(dispatch);
        assertThat(done.getStatus()).isEqualTo(DispatchStatus.DONE);
        assertThat(done.getAttemptCount()).isEqualTo(4);
        verify(fcmClient, times(4)).sendDispatchAsync(any());
    }

    @DisplayName("재시도해도 결과가 같은 실패는 바로 FAIL로 남기고 다시 보내지 않는다")
    @Test
    void nonRetryableErrorFailsImmediately() {
        // given
        NotificationDispatch dispatch = saveDispatch("a", "b");
        respondWith(Map.of("b", FcmSendResult.failure(false, "UNREGISTERED")));

        // when
        notificationDispatchProcessor.processDue(SEND_MINUTE);

        // then
        assertThat(statusOf("b")).containsOnly("FAIL");
        assertThat(lastErrorOf("b")).isEqualTo("UNREGISTERED");
        assertThat(reload(dispatch).getStatus()).isEqualTo(DispatchStatus.DONE);
        assertThat(reload(dispatch).getAttemptCount()).isEqualTo(1);
    }

    @DisplayName("아직 받지 않은 기기를 multicast 한 번에 500개씩 나눠 보낸다")
    @Test
    void sendsInMulticastOf500() {
        // given
        saveDispatch(IntStream.range(0, 1_200).mapToObj(i -> "token-" + i).toArray(String[]::new));
        respondWith(Map.of());

        // when
        notificationDispatchProcessor.processDue(SEND_MINUTE);

        // then
        ArgumentCaptor<SendDispatchByFcmTokensRequest> requests = ArgumentCaptor.forClass(SendDispatchByFcmTokensRequest.class);
        verify(fcmClient, times(3)).sendDispatchAsync(requests.capture());
        assertThat(requests.getAllValues()).extracting(request -> request.tokens().size()).containsExactly(500, 500, 200);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification_dispatch_target WHERE status = 'SENT'", Integer.class)).isEqualTo(1_200);
    }

    @DisplayName("응답을 기다리지 않고 다음 500개를 보내되, 응답을 기다리는 multicast는 4개까지만 두고 하나가 끝나야 다음을 보낸다")
    @Test
    void sendsWithoutWaitingUpToMaxInFlight() throws Exception {
        // given
        NotificationDispatch dispatch = saveDispatch(IntStream.range(0, 2_100).mapToObj(i -> "token-" + i).toArray(String[]::new));
        List<CompletableFuture<List<FcmSendResult>>> pending = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            CompletableFuture<List<FcmSendResult>> future = new CompletableFuture<>();
            pending.add(future);
            int size = invocation.<SendDispatchByFcmTokensRequest>getArgument(0).tokens().size();
            return future.thenApply(ignored -> java.util.Collections.nCopies(size, FcmSendResult.sent()));
        }).when(fcmClient).sendDispatchAsync(any());

        // when
        CompletableFuture<Void> processing = CompletableFuture.runAsync(() -> notificationDispatchProcessor.processDue(SEND_MINUTE));

        // then: 응답이 하나도 오지 않아도 4개까지 보내고 멈춤
        verify(fcmClient, timeout(5_000).times(4)).sendDispatchAsync(any());
        Thread.sleep(300);
        verify(fcmClient, times(4)).sendDispatchAsync(any());

        // when: 하나가 끝나면 마지막 100개를 보냄
        pending.getFirst().complete(List.of());

        // then
        verify(fcmClient, timeout(5_000).times(5)).sendDispatchAsync(any());
        pending.forEach(future -> future.complete(List.of()));
        processing.get(5, TimeUnit.SECONDS);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification_dispatch_target WHERE status = 'SENT'", Integer.class)).isEqualTo(2_100);
        assertThat(reload(dispatch).getStatus()).isEqualTo(DispatchStatus.DONE);
    }

    @DisplayName("시도를 끝낼 때 마지막으로 본 기기 뒤에 청크가 넣은 READY 기기가 있으면 DONE 대신 바로 다시 보낼 차례가 된다")
    @Test
    void finishAttemptReopensWhenTargetsWereAddedAfterLastSeen() {
        // given: 처리기가 a까지 보았고, 그 사이 청크가 b를 넣음
        NotificationDispatch dispatch = saveDispatch("a", "b");
        jdbcTemplate.update("UPDATE notification_dispatch_target SET status = 'SENT' WHERE token = 'a'");
        LocalDateTime now = SEND_MINUTE.plusSeconds(30);

        // when
        NotificationDispatch finished = notificationDispatchRecorder.finishAttempt(dispatch.getId(), 0, idOf("a"), now);

        // then
        assertThat(finished.getStatus()).isEqualTo(DispatchStatus.WAITING);
        assertThat(finished.getAttemptCount()).isZero();
        assertThat(finished.getNextAttemptAt()).isEqualTo(now);

        // when: 다시 꺼내면 b만 보내고 끝남
        respondWith(Map.of());
        notificationDispatchProcessor.processDue(now);

        // then
        ArgumentCaptor<SendDispatchByFcmTokensRequest> requests = ArgumentCaptor.forClass(SendDispatchByFcmTokensRequest.class);
        verify(fcmClient).sendDispatchAsync(requests.capture());
        assertThat(requests.getValue().tokens()).containsExactly("b");
        assertThat(reload(dispatch).getStatus()).isEqualTo(DispatchStatus.DONE);
    }

    @DisplayName("시도를 끝낼 때 마지막으로 본 기기 뒤에 READY 기기가 없으면 DONE이 된다")
    @Test
    void finishAttemptIsDoneWhenNoTargetsAfterLastSeen() {
        // given
        NotificationDispatch dispatch = saveDispatch("a", "b");
        jdbcTemplate.update("UPDATE notification_dispatch_target SET status = 'SENT'");

        // when
        NotificationDispatch finished = notificationDispatchRecorder.finishAttempt(dispatch.getId(), 0, idOf("b"), SEND_MINUTE);

        // then
        assertThat(finished.getStatus()).isEqualTo(DispatchStatus.DONE);
        assertThat(finished.getAttemptCount()).isEqualTo(1);
    }

    @DisplayName("PROCESSING에 5분 넘게 멈춘 묶음은 다시 꺼내 남은 기기에 보내고, 5분이 안 된 묶음은 건드리지 않는다")
    @Test
    void reclaimsStaleProcessingOnly() {
        // given
        NotificationDispatch stale = saveDispatch("a");
        NotificationDispatch working = saveDispatch(SEND_MINUTE.plusMinutes(1), "b");
        jdbcTemplate.update("UPDATE notification_dispatch SET status = 'PROCESSING', processing_started_at = ? WHERE id = ?",
                SEND_MINUTE.minusMinutes(6), stale.getId());
        jdbcTemplate.update("UPDATE notification_dispatch SET status = 'PROCESSING', processing_started_at = ? WHERE id = ?",
                SEND_MINUTE.minusMinutes(4), working.getId());
        respondWith(Map.of());

        // when
        notificationDispatchProcessor.processDue(SEND_MINUTE.plusMinutes(1));

        // then
        assertThat(statusOf("a")).containsOnly("SENT");
        assertThat(statusOf("b")).containsOnly("READY");
        assertThat(reload(working).getStatus()).isEqualTo(DispatchStatus.PROCESSING);
    }

    @DisplayName("보낼 시각(분)이 아직 안 된 묶음은 꺼내지 않는다")
    @Test
    void doesNotClaimBeforeSendMinute() {
        // given
        saveDispatch("a");

        // when
        notificationDispatchProcessor.processDue(SEND_MINUTE.minusSeconds(1));

        // then
        verify(fcmClient, never()).sendDispatchAsync(any());
        assertThat(statusOf("a")).containsOnly("READY");
    }

    private NotificationDispatch saveDispatch(String... tokens) {
        return saveDispatch(SEND_MINUTE, tokens);
    }

    private NotificationDispatch saveDispatch(LocalDateTime sendMinute, String... tokens) {
        NotificationDispatch dispatch = notificationDispatchRepository.save(new NotificationDispatch(
                sendMinute, "REMIND_1", DevicePlatform.ANDROID, "물 마실 시간!", "지금 이 순간…", Action.GO_HOME
        ));
        List<DeviceTokenRow> rows = java.util.Arrays.stream(tokens).map(token -> new DeviceTokenRow(memberId, token)).toList();
        notificationDispatchTargetRepository.insertIgnoringDuplicates(dispatch.getId(), rows, 1_000);
        return dispatch;
    }

    /**
     * 지정한 토큰만 그 결과로 실패하고 나머지는 성공하는 응답 (보낸 토큰 순서대로)
     */
    private void respondWith(Map<String, FcmSendResult> failures) {
        doAnswer(invocation -> CompletableFuture.completedFuture(
                invocation.<SendDispatchByFcmTokensRequest>getArgument(0).tokens().stream()
                        .map(token -> failures.getOrDefault(token, FcmSendResult.sent()))
                        .toList()
        )).when(fcmClient).sendDispatchAsync(any());
    }

    private NotificationDispatch reload(NotificationDispatch dispatch) {
        return notificationDispatchRepository.findById(dispatch.getId()).orElseThrow();
    }

    private Set<String> statusOf(String... tokens) {
        Map<String, String> statusByToken = jdbcTemplate.query(
                        "SELECT token, status FROM notification_dispatch_target",
                        (rs, rowNum) -> Map.entry(rs.getString(1), rs.getString(2)))
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return java.util.Arrays.stream(tokens).map(statusByToken::get).collect(Collectors.toSet());
    }

    private int sentAtCount() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification_dispatch_target WHERE sent_at IS NOT NULL", Integer.class);
    }

    private String lastErrorOf(String token) {
        return jdbcTemplate.queryForObject(
                "SELECT last_error FROM notification_dispatch_target WHERE token = ?", String.class, token);
    }

    private Long idOf(String token) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM notification_dispatch_target WHERE token = ?", Long.class, token);
    }

    private LocalDateTime lastAttemptOf(String token) {
        return jdbcTemplate.queryForObject(
                "SELECT last_attempt_at FROM notification_dispatch_target WHERE token = ?", LocalDateTime.class, token);
    }
}
