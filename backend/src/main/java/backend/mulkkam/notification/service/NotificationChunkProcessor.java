package backend.mulkkam.notification.service;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.device.dto.DeviceTokenRow;
import backend.mulkkam.device.repository.DeviceRepository;
import backend.mulkkam.notification.domain.NotificationDispatch;
import backend.mulkkam.notification.dto.NotificationInsertDto;
import backend.mulkkam.notification.dto.NotificationMessageTemplate;
import backend.mulkkam.notification.repository.NotificationBatchRepository;
import backend.mulkkam.notification.repository.NotificationDispatchRepository;
import backend.mulkkam.notification.repository.NotificationDispatchTargetRepository;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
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

    @Value("${notification.batch-size:1000}")
    private int batchSize;

    private final DeviceRepository deviceRepository;
    private final NotificationBatchRepository notificationBatchRepository;
    private final ApplicationEventPublisher publisher;
    private final NotificationDispatchRepository notificationDispatchRepository;
    private final NotificationDispatchTargetRepository notificationDispatchTargetRepository;

    @Transactional
    public void saveAndSend(
            List<Long> memberIds,
            NotificationMessageTemplate template
    ) {
        saveNotifications(memberIds, template);
        sendNotifications(memberIds, template);
    }

    /**
     * 리마인더 청크: 알림 저장과 발송 기록(묶음·수신자)을 한 트랜잭션에 남긴다.
     * 전송은 하지 않고, NotificationDispatchProcessor가 기록을 꺼내 보낸다.
     */
    @Transactional
    public void saveAndRecordDispatch(
            List<Long> memberIds,
            NotificationMessageTemplate template,
            String templateKey,
            LocalDateTime sendTime
    ) {
        saveNotifications(memberIds, template);
        for (DevicePlatform platform : DevicePlatform.values()) {
            List<DeviceTokenRow> tokens = deviceRepository.findAllTokenRowsByMemberIdInAndPlatform(memberIds, platform);
            if (tokens.isEmpty()) {
                continue;
            }
            NotificationDispatch dispatch = getOrCreateDispatch(template, templateKey, platform, sendTime);
            notificationDispatchTargetRepository.insertIgnoringDuplicates(dispatch.getId(), tokens, batchSize);
        }
    }

    /**
     * 같은 분·같은 문구·같은 플랫폼 묶음은 UNIQUE라 하나만 생긴다. 첫 청크가 만들고 다음 청크는 이어 쓴다.
     */
    private NotificationDispatch getOrCreateDispatch(
            NotificationMessageTemplate template,
            String templateKey,
            DevicePlatform platform,
            LocalDateTime sendTime
    ) {
        LocalDateTime sendMinute = sendTime.truncatedTo(ChronoUnit.MINUTES);
        return notificationDispatchRepository
                .findBySendMinuteAndTemplateKeyAndPlatform(sendMinute, templateKey, platform)
                .orElseGet(() -> notificationDispatchRepository.saveAndFlush(new NotificationDispatch(
                        sendMinute,
                        templateKey,
                        platform,
                        template.title(),
                        template.body(),
                        template.action()
                )));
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
