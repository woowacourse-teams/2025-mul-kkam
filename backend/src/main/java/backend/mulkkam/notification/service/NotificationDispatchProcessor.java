package backend.mulkkam.notification.service;

import backend.mulkkam.common.infrastructure.fcm.dto.request.SendDispatchByFcmTokensRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.response.FcmSendResult;
import backend.mulkkam.common.infrastructure.fcm.service.FcmClient;
import backend.mulkkam.notification.domain.DispatchTargetStatus;
import backend.mulkkam.notification.domain.NotificationDispatch;
import backend.mulkkam.notification.dto.DispatchTargetResult;
import backend.mulkkam.notification.dto.DispatchTargetRow;
import backend.mulkkam.notification.repository.NotificationDispatchTargetRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 발송 기록 묶음을 꺼내 아직 받지 않은 기기에 multicast(500개씩)로 보낸다.
 * 재시도할 수 있는 오류만 RETRY로 남겨 2·4·8초 뒤 같은 묶음에서 다시 보내고, 나머지는 FAIL로 보관한다.
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class NotificationDispatchProcessor {

    private static final String UNKNOWN_ERROR = "UNKNOWN";

    private final NotificationDispatchRecorder notificationDispatchRecorder;
    private final NotificationDispatchTargetRepository notificationDispatchTargetRepository;
    private final FcmClient fcmClient;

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
        int retryCount = 0;
        long afterId = 0L;
        while (true) {
            List<DispatchTargetRow> targets = notificationDispatchTargetRepository.findSendable(
                    dispatch.getId(), afterId, FcmClient.MAX_MULTICAST_TOKENS
            );
            if (targets.isEmpty()) {
                break;
            }
            List<DispatchTargetResult> results = send(dispatch, targets);
            notificationDispatchRecorder.recordResults(results, LocalDateTime.now());
            retryCount += (int) results.stream().filter(result -> result.status().isRetry()).count();
            afterId = targets.getLast().id();
        }
        NotificationDispatch finished = notificationDispatchRecorder.finishAttempt(
                dispatch.getId(), retryCount, LocalDateTime.now()
        );
        log.info("[DISPATCH ATTEMPT] dispatchId={}, attempt={}, retryCount={}, status={}",
                finished.getId(), finished.getAttemptCount(), retryCount, finished.getStatus());
    }

    private List<DispatchTargetResult> send(NotificationDispatch dispatch, List<DispatchTargetRow> targets) {
        List<String> tokens = targets.stream().map(DispatchTargetRow::token).toList();
        try {
            List<FcmSendResult> results = fcmClient.sendDispatch(new SendDispatchByFcmTokensRequest(dispatch, tokens));
            return IntStream.range(0, targets.size())
                    .mapToObj(i -> toResult(targets.get(i), results.get(i)))
                    .toList();
        } catch (RuntimeException e) {
            // 여기서 잡지 않으면 묶음이 PROCESSING에 남아 5분마다 같은 예외로 끝없이 다시 꺼내진다.
            // SDK는 네트워크 오류를 FirebaseMessagingException으로 감싸므로 여기 오는 건 다시 보내도 같은 결과라 FAIL로 남긴다.
            log.error("[DISPATCH SEND ERROR] dispatchId={}, tokenCount={}", dispatch.getId(), tokens.size(), e);
            return targets.stream()
                    .map(target -> new DispatchTargetResult(target.id(), DispatchTargetStatus.FAIL, UNKNOWN_ERROR))
                    .toList();
        }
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
