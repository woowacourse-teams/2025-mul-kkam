package backend.mulkkam.notification.dto;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.notification.domain.NotificationDispatch;
import java.time.LocalDateTime;

/**
 * 매분 고른 리마인더 문구와 그 문구의 키(발송 기록 묶음을 나누는 기준)
 */
public record ReminderMessage(
        String templateKey,
        NotificationMessageTemplate template
) {

    public NotificationDispatch toDispatch(LocalDateTime sendTime, DevicePlatform platform) {
        return template.toDispatch(sendTime, templateKey, platform);
    }
}
