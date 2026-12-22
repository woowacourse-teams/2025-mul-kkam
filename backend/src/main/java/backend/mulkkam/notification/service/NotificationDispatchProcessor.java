package backend.mulkkam.notification.service;

import backend.mulkkam.common.infrastructure.fcm.dto.request.SendDispatchByFcmTokensRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.response.FcmSendResult;
import backend.mulkkam.common.infrastructure.fcm.service.FcmClient;
import backend.mulkkam.notification.domain.DispatchTargetStatus;
import backend.mulkkam.notification.domain.NotificationDispatch;
import backend.mulkkam.notification.dto.DispatchTargetResult;
import backend.mulkkam.notification.dto.DispatchTargetRow;
import backend.mulkkam.notification.repository.NotificationDispatchTargetRepository;
import jakarta.annotation.PreDestroy;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.stream.IntStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 발송 기록 묶음을 꺼내 아직 받지 않은 기기에 multicast(500개씩)로 보낸다.
 * 응답을 기다리지 않고 다음 500개를 보내며, 응답이 오면 결과 기록 스레드가 DB에 남긴다. 동시에 응답을 기다리는 multicast는 정해진 수까지만 둔다.
 * 재시도할 수 있는 오류만 RETRY로 남겨 2·4·8초 뒤 같은 묶음에서 다시 보내고, 나머지는 FAIL로 보관한다.
 */
@Slf4j
@Service
public class NotificationDispatchProcessor {

    private static final String UNKNOWN_ERROR = "UNKNOWN";

    private final NotificationDispatchRecorder notificationDispatchRecorder;
    private final NotificationDispatchTargetRepository notificationDispatchTargetRepository;
    private final FcmClient fcmClient;
    private final int maxInFlightMulticasts;
    private final ExecutorService resultRecordExecutor;

    public NotificationDispatchProcessor(
            NotificationDispatchRecorder notificationDispatchRecorder,
            NotificationDispatchTargetRepository notificationDispatchTargetRepository,
            FcmClient fcmClient,
            @Value("${notification.dispatch.max-in-flight-multicasts:4}") int maxInFlightMulticasts
    ) {
        this.notificationDispatchRecorder = notificationDispatchRecorder;
        this.notificationDispatchTargetRepository = notificationDispatchTargetRepository;
        this.fcmClient = fcmClient;
        this.maxInFlightMulticasts = maxInFlightMulticasts;
        // 결과 기록은 응답을 기다리는 multicast 수보다 많이 동시에 일어나지 않는다
        this.resultRecordExecutor = Executors.newFixedThreadPool(maxInFlightMulticasts);
    }

    @PreDestroy
    void shutdown() {
        resultRecordExecutor.shutdown();
    }

    public void processDue(LocalDateTime now) {
        for (NotificationDispatch dispatch : notificationDispatchRecorder.claim(now)) {
            try {
                process(dispatch);
            } catch (RuntimeException e) {
                // PROCESSING에 남아 5분 뒤 다시 꺼내진다
                log.error("[DISPATCH FAILED] dispatchId={}, collapseKey={}", dispatch.getId(), dispatch.collapseKey(), e);
            }
        }
    }

    private void process(NotificationDispatch dispatch) {
        Semaphore inFlight = new Semaphore(maxInFlightMulticasts);
        List<CompletableFuture<Integer>> retryCounts = new ArrayList<>();
        long afterId = 0L;
        while (true) {
            List<DispatchTargetRow> targets = notificationDispatchTargetRepository.findSendable(
                    dispatch.getId(), afterId, FcmClient.MAX_MULTICAST_TOKENS
            );
            if (targets.isEmpty()) {
                break;
            }
            inFlight.acquireUninterruptibly();
            retryCounts.add(sendAndRecord(dispatch, targets).whenComplete((retryCount, e) -> inFlight.release()));
            afterId = targets.getLast().id();
        }
        // 하나라도 기록에 실패하면 여기서 예외가 나 묶음이 PROCESSING에 남는다
        CompletableFuture.allOf(retryCounts.toArray(CompletableFuture[]::new)).join();
        int retryCount = retryCounts.stream().mapToInt(CompletableFuture::join).sum();
        NotificationDispatch finished = notificationDispatchRecorder.finishAttempt(
                dispatch.getId(), retryCount, afterId, LocalDateTime.now()
        );
        log.info("[DISPATCH ATTEMPT] dispatchId={}, attempt={}, retryCount={}, status={}",
                finished.getId(), finished.getAttemptCount(), retryCount, finished.getStatus());
    }

    /**
     * 응답이 오면 결과를 기록하고 RETRY로 남긴 수로 끝나는 future.
     */
    private CompletableFuture<Integer> sendAndRecord(NotificationDispatch dispatch, List<DispatchTargetRow> targets) {
        List<String> tokens = targets.stream().map(DispatchTargetRow::token).toList();
        return CompletableFuture.completedFuture(new SendDispatchByFcmTokensRequest(dispatch, tokens))
                .thenCompose(fcmClient::sendDispatchAsync)
                .thenApply(results -> IntStream.range(0, targets.size())
                        .mapToObj(i -> toResult(targets.get(i), results.get(i)))
                        .toList())
                .exceptionally(e -> {
                    // 여기서 잡지 않으면 묶음이 PROCESSING에 남아 5분마다 같은 예외로 끝없이 다시 꺼내진다.
                    // SDK는 네트워크 오류를 FirebaseMessagingException으로 감싸므로 여기 오는 건 다시 보내도 같은 결과라 FAIL로 남긴다.
                    log.error("[DISPATCH SEND ERROR] dispatchId={}, tokenCount={}", dispatch.getId(), tokens.size(), e);
                    return targets.stream()
                            .map(target -> new DispatchTargetResult(target.id(), DispatchTargetStatus.FAIL, UNKNOWN_ERROR))
                            .toList();
                })
                .thenApplyAsync(results -> {
                    notificationDispatchRecorder.recordResults(results, LocalDateTime.now());
                    return (int) results.stream().filter(result -> result.status().isRetry()).count();
                }, resultRecordExecutor);
    }

    /**
     * 결과는 보낸 토큰 순서와 같다.
     */
    private DispatchTargetResult toResult(DispatchTargetRow target, FcmSendResult result) {
        DispatchTargetStatus status = switch (result.outcome()) {
            case SENT -> DispatchTargetStatus.SENT;
            case RETRYABLE_FAILURE -> DispatchTargetStatus.RETRY;
            case PERMANENT_FAILURE -> DispatchTargetStatus.FAIL;
        };
        return new DispatchTargetResult(target.id(), status, result.error());
    }
}
