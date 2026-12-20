package backend.mulkkam.notification.service;

import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 1초마다(앞 실행이 끝난 뒤부터) 보낼 차례인 발송 기록 묶음을 처리한다.
 */
@ConditionalOnProperty(name = "notification.dispatch.scheduling-enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Component
public class NotificationDispatchScheduler {

    private final NotificationDispatchProcessor notificationDispatchProcessor;

    @Scheduled(fixedDelay = 1_000)
    public void processDueDispatches() {
        notificationDispatchProcessor.processDue(LocalDateTime.now());
    }
}
