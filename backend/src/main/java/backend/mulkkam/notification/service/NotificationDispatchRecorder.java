package backend.mulkkam.notification.service;

import static backend.mulkkam.common.exception.errorCode.NotFoundErrorCode.NOT_FOUND_NOTIFICATION_DISPATCH;

import backend.mulkkam.common.exception.CommonException;
import backend.mulkkam.notification.domain.NotificationDispatch;
import backend.mulkkam.notification.dto.DispatchTargetResult;
import backend.mulkkam.notification.repository.NotificationDispatchRepository;
import backend.mulkkam.notification.repository.NotificationDispatchTargetRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 처리기의 짧은 트랜잭션들. FCM 호출은 이 트랜잭션들 밖에서 해서, 응답을 기다리는 동안 커넥션을 쥐지 않는다.
 */
@RequiredArgsConstructor
@Service
public class NotificationDispatchRecorder {

    static final Duration STALE_PROCESSING = Duration.ofMinutes(5);

    private final NotificationDispatchRepository notificationDispatchRepository;
    private final NotificationDispatchTargetRepository notificationDispatchTargetRepository;

    /**
     * 트랜잭션 A: 보낼 차례인 묶음과 5분 넘게 PROCESSING에 멈춘 묶음을 잠가 꺼내 PROCESSING으로 바꾼다.
     */
    @Transactional
    public List<NotificationDispatch> claim(LocalDateTime now) {
        List<NotificationDispatch> dispatches = notificationDispatchRepository.findClaimable(
                now,
                now.minus(STALE_PROCESSING)
        );
        dispatches.forEach(dispatch -> dispatch.startProcessing(now));
        return dispatches;
    }

    /**
     * 트랜잭션 B: multicast 한 번(최대 500개)의 토큰별 결과.
     */
    @Transactional
    public void recordResults(List<DispatchTargetResult> results, LocalDateTime attemptedAt) {
        notificationDispatchTargetRepository.updateResults(results, attemptedAt);
    }

    /**
     * 묶음 한 번의 시도가 끝나면 DONE 또는 다음 시도 시각으로. 시도 횟수를 다 썼으면 남은 RETRY 기기를 FAIL로 남긴다.
     * 처리기가 마지막으로 본 기기(lastTargetId) 뒤에 리마인더 청크가 기기를 더 넣었으면 DONE 대신 다시 보낼 차례로 둔다.
     */
    @Transactional
    public NotificationDispatch finishAttempt(Long dispatchId, int retryCount, Long lastTargetId, LocalDateTime now) {
        NotificationDispatch dispatch = notificationDispatchRepository.findByIdForUpdate(dispatchId)
                .orElseThrow(() -> new CommonException(NOT_FOUND_NOTIFICATION_DISPATCH, "dispatchId=" + dispatchId));
        boolean exhausted = dispatch.finishAttempt(retryCount, now);
        if (exhausted) {
            notificationDispatchTargetRepository.failRemainingRetries(dispatchId);
        }
        if (notificationDispatchTargetRepository.existsReadyAfter(dispatchId, lastTargetId)) {
            dispatch.reopenIfDone(now);
        }
        return dispatch;
    }
}
