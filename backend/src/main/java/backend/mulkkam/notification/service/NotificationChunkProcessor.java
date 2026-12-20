package backend.mulkkam.notification.service;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.device.repository.DeviceRepository;
import backend.mulkkam.notification.dto.NotificationInsertDto;
import backend.mulkkam.notification.dto.NotificationMessageTemplate;
import backend.mulkkam.notification.repository.NotificationBatchRepository;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 청크 하나의 알림 저장과 전송 이벤트 발행을 한 트랜잭션으로 묶는다.
 * NotificationService 안에서 부르면 프록시를 거치지 않아 트랜잭션이 나뉘지 않으므로 별도 빈으로 둔다.
 */
@RequiredArgsConstructor
@Service
public class NotificationChunkProcessor {

    @Value("${notification.chunk-size:1000}")
    private int batchSize;

    private final DeviceRepository deviceRepository;
    private final NotificationBatchRepository notificationBatchRepository;
    private final ApplicationEventPublisher publisher;

    @Transactional
    public void saveAndSend(
            List<Long> memberIds,
            NotificationMessageTemplate template
    ) {
        saveNotifications(memberIds, template);
        sendNotifications(memberIds, template);
    }

    private void saveNotifications(
            List<Long> memberIds,
            NotificationMessageTemplate template
    ) {
        List<NotificationInsertDto> notificationInsertDtos = memberIds.stream()
                .map(memberId -> new NotificationInsertDto(template, memberId))
                .toList();
        notificationBatchRepository.batchInsert(notificationInsertDtos, batchSize);
    }

    private void sendNotifications(
            List<Long> memberIds,
            NotificationMessageTemplate template
    ) {
        Map<DevicePlatform, List<String>> tokensByPlatform = readDeviceTokensByPlatform(memberIds);
        tokensByPlatform.forEach((platform, tokens) ->
                publisher.publishEvent(template.toSendMessageByFcmTokensRequest(tokens, platform))
        );
    }

    private Map<DevicePlatform, List<String>> readDeviceTokensByPlatform(List<Long> memberIds) {
        Map<DevicePlatform, List<String>> tokensByPlatform = new EnumMap<>(DevicePlatform.class);
        for (DevicePlatform platform : DevicePlatform.values()) {
            List<String> tokens = deviceRepository.findAllTokenByMemberIdInAndPlatform(memberIds, platform);
            if (!tokens.isEmpty()) {
                tokensByPlatform.put(platform, tokens);
            }
        }
        return tokensByPlatform;
    }
}
