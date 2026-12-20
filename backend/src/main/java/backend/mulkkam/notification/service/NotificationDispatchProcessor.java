package backend.mulkkam.notification.service;

import backend.mulkkam.common.infrastructure.fcm.service.FcmClient;
import backend.mulkkam.notification.domain.DispatchTargetStatus;
import backend.mulkkam.notification.domain.NotificationDispatch;
import backend.mulkkam.notification.dto.DispatchTargetResult;
import backend.mulkkam.notification.dto.DispatchTargetRow;
import backend.mulkkam.notification.repository.NotificationDispatchTargetRepository;
import com.google.firebase.ErrorCode;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.SendResponse;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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

    static final int MULTICAST_SIZE = 500;

    private static final Set<MessagingErrorCode> RETRYABLE_MESSAGING_ERRORS = Set.of(
            MessagingErrorCode.UNAVAILABLE,
            MessagingErrorCode.INTERNAL,
            MessagingErrorCode.QUOTA_EXCEEDED
    );
    private static final Set<ErrorCode> RETRYABLE_ERRORS = Set.of(
            ErrorCode.UNAVAILABLE,
            ErrorCode.INTERNAL,
            ErrorCode.RESOURCE_EXHAUSTED
    );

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
                    dispatch.getId(), afterId, MULTICAST_SIZE
            );
            if (targets.isEmpty()) {
                break;
            }
            List<DispatchTargetResult> results = send(dispatch, targets);
            notificationDispatchRecorder.recordResults(results, LocalDateTime.now());
            retryCount += (int) results.stream().filter(result -> result.status() == DispatchTargetStatus.RETRY).count();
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
            BatchResponse response = fcmClient.sendDispatch(
                    dispatch.getTitle(),
                    dispatch.getBody(),
                    dispatch.getAction().name(),
                    dispatch.getPlatform(),
                    tokens,
                    dispatch.collapseKey()
            );
            return toResults(targets, response.getResponses());
        } catch (FirebaseMessagingException e) {
            // 묶음 요청 자체가 실패하면 이번에 보낸 기기 전부에 같은 결과를 남긴다
            return targets.stream().map(target -> failure(target, e)).toList();
        } catch (RuntimeException e) {
            log.error("[DISPATCH SEND ERROR] dispatchId={}, tokenCount={}", dispatch.getId(), tokens.size(), e);
            return targets.stream()
                    .map(target -> new DispatchTargetResult(target.id(), DispatchTargetStatus.RETRY, "UNKNOWN"))
                    .toList();
        }
    }

    /**
     * 응답은 보낸 토큰 순서와 같다.
     */
    private List<DispatchTargetResult> toResults(List<DispatchTargetRow> targets, List<SendResponse> responses) {
        List<DispatchTargetResult> results = new ArrayList<>(targets.size());
        for (int i = 0; i < targets.size(); i++) {
            SendResponse response = responses.get(i);
            DispatchTargetRow target = targets.get(i);
            if (response.isSuccessful()) {
                results.add(new DispatchTargetResult(target.id(), DispatchTargetStatus.SENT, null));
                continue;
            }
            results.add(failure(target, response.getException()));
        }
        return results;
    }

    private DispatchTargetResult failure(DispatchTargetRow target, FirebaseMessagingException e) {
        DispatchTargetStatus status = isRetryable(e) ? DispatchTargetStatus.RETRY : DispatchTargetStatus.FAIL;
        return new DispatchTargetResult(target.id(), status, errorName(e));
    }

    private boolean isRetryable(FirebaseMessagingException e) {
        if (e == null) {
            return true;
        }
        if (e.getMessagingErrorCode() != null) {
            return RETRYABLE_MESSAGING_ERRORS.contains(e.getMessagingErrorCode());
        }
        return RETRYABLE_ERRORS.contains(e.getErrorCode());
    }

    private String errorName(FirebaseMessagingException e) {
        if (e == null) {
            return "UNKNOWN";
        }
        if (e.getMessagingErrorCode() != null) {
            return e.getMessagingErrorCode().name();
        }
        return e.getErrorCode() != null ? e.getErrorCode().name() : "UNKNOWN";
    }
}
