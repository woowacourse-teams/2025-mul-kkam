package backend.mulkkam.notification.service;

import static backend.mulkkam.common.exception.errorCode.BadRequestErrorCode.INVALID_PAGE_SIZE_RANGE;
import static backend.mulkkam.common.exception.errorCode.ForbiddenErrorCode.NOT_PERMITTED_FOR_NOTIFICATION;
import static backend.mulkkam.common.exception.errorCode.UnauthorizedErrorCode.INVALID_SECRET_KEY_FOR_NOTIFICATION;

import backend.mulkkam.averageTemperature.dto.CreateTokenNotificationRequest;
import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.common.dto.MemberDetails;
import backend.mulkkam.common.exception.CommonException;
import backend.mulkkam.common.exception.errorCode.NotFoundErrorCode;
import backend.mulkkam.common.infrastructure.fcm.domain.Action;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTokensRequest;
import backend.mulkkam.common.util.ChunkReader;
import backend.mulkkam.device.domain.Device;
import backend.mulkkam.device.repository.DeviceRepository;
import backend.mulkkam.member.domain.Member;
import backend.mulkkam.member.repository.MemberRepository;
import backend.mulkkam.notification.domain.Notification;
import backend.mulkkam.notification.domain.NotificationType;
import backend.mulkkam.notification.dto.NotificationMessageTemplate;
import backend.mulkkam.notification.dto.ReadNotificationRow;
import backend.mulkkam.notification.dto.ReminderTargetRow;
import backend.mulkkam.notification.dto.request.MaintenanceNotificationRequest;
import backend.mulkkam.notification.dto.request.ReadNotificationsRequest;
import backend.mulkkam.notification.dto.response.GetNotificationResponse;
import backend.mulkkam.notification.dto.response.GetSuggestionNotificationResponse;
import backend.mulkkam.notification.dto.response.GetUnreadNotificationsCountResponse;
import backend.mulkkam.notification.dto.response.NotificationResponse;
import backend.mulkkam.notification.dto.response.ReadNotificationsResponse;
import backend.mulkkam.notification.repository.NotificationRepository;
import backend.mulkkam.notification.repository.ReminderScheduleRepository;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Transactional(readOnly = true)
@RequiredArgsConstructor
@Service
public class NotificationService {

    @Value("${notification.secret-key}")
    private String secretKeyForNotification;

    @Value("${notification.chunk-size:2000}")
    private int chunkSize;

    private static final int DAY_LIMIT = 7;

    private final SuggestionNotificationService suggestionNotificationService;
    private final DeviceRepository deviceRepository;
    private final NotificationRepository notificationRepository;
    private final NotificationChunkProcessor notificationChunkProcessor;
    private final ReminderScheduleRepository reminderScheduleRepository;
    private final MemberRepository memberRepository;
    private final ApplicationEventPublisher publisher;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void processReminderNotifications(LocalDateTime now) {
        NotificationMessageTemplate template = RemindNotificationMessageTemplateProvider.getRandomMessageTemplate();
        String templateKey = RemindNotificationMessageTemplateProvider.templateKeyOf(template);

        Long lastId = null;

        while (true) {
            List<ReminderTargetRow> targets = getTargetsForSendingNotification(now, lastId);

            if (targets.isEmpty()) {
                break;
            }

            List<Long> memberIds = filterReminderEnabled(targets);
            if (!memberIds.isEmpty()) {
                saveAndRecordChunk(now, lastId, targets, memberIds, template, templateKey);
            }

            if (isLastChunk(targets)) {
                break;
            }

            lastId = targets.getLast().scheduleId();
        }
    }

    private List<Long> filterReminderEnabled(List<ReminderTargetRow> targets) {
        List<Long> memberIds = targets.stream()
            .map(ReminderTargetRow::memberId)
            .toList();
        Set<Long> enabledMemberIds = new HashSet<>(memberRepository.findReminderEnabledIdsIn(memberIds));
        return memberIds.stream()
            .filter(enabledMemberIds::contains)
            .toList();
    }

    private void saveAndRecordChunk(
        LocalDateTime now,
        Long lastId,
        List<ReminderTargetRow> targets,
        List<Long> memberIds,
        NotificationMessageTemplate template,
        String templateKey
    ) {
        try {
            notificationChunkProcessor.saveAndRecordDispatch(memberIds, template, templateKey, now);
        } catch (RuntimeException e) {
            log.error("[REMINDER CHUNK FAILED] minute={}, scheduleIdRange=({}, {}], count={}",
                now.truncatedTo(ChronoUnit.MINUTES),
                lastId,
                targets.getLast().scheduleId(),
                targets.size(),
                e
            );
        }
    }

    private List<ReminderTargetRow> getTargetsForSendingNotification(LocalDateTime now, Long lastId) {
        return ChunkReader.readChunk(
            (id, pageable) -> reminderScheduleRepository
                .findAllTargetsBySchedule(
                    now.toLocalTime().truncatedTo(ChronoUnit.MINUTES),
                    id,
                    pageable
                ),
            lastId,
            chunkSize
        );
    }

    @Transactional
    public ReadNotificationsResponse readNotificationsAfter(
        ReadNotificationsRequest readNotificationsRequest,
        MemberDetails memberDetails
    ) {
        validateSizeRange(readNotificationsRequest);

        LocalDateTime clientTime = readNotificationsRequest.clientTime();
        LocalDateTime limitStartDateTime = clientTime.minusDays(DAY_LIMIT);

        int size = readNotificationsRequest.size();
        Pageable pageable = Pageable.ofSize(size + 1);

        Long lastId = readNotificationsRequest.lastId();
        List<ReadNotificationRow> pagedNotificationResponses = getNotificationResponsesByLastIdAndMember(
            memberDetails,
            lastId,
            limitStartDateTime,
            pageable
        );

        boolean hasNext = pagedNotificationResponses.size() > size;

        List<ReadNotificationRow> readNotificationRows = dropExtraNotificationResponse(hasNext,
            pagedNotificationResponses);

        Long nextCursor = getNextCursor(hasNext, readNotificationRows);
        List<NotificationResponse> readNotificationResponses = toNotificationResponses(readNotificationRows);

        List<Long> ids = readNotificationRows.stream()
            .map(ReadNotificationRow::id)
            .toList();

        notificationRepository.markReadInBulk(ids);

        return new ReadNotificationsResponse(readNotificationResponses, nextCursor);
    }

    @Transactional
    public void createAndSendTokenNotification(CreateTokenNotificationRequest createTokenNotificationRequest) {
        Member member = createTokenNotificationRequest.member();
        List<Device> devicesByMember = deviceRepository.findAllByMember(member);

        notificationRepository.save(createTokenNotificationRequest.toNotification());

        sendPushToMemberDevices(createTokenNotificationRequest, devicesByMember);
    }

    public GetUnreadNotificationsCountResponse getUnReadNotificationsCount(MemberDetails memberDetails, LocalDateTime clientTime) {
        Long memberId = memberDetails.id();
        LocalDateTime limitStartDateTime = clientTime.minusDays(DAY_LIMIT);

        long count = notificationRepository.countUnReadByMemberId(memberId, limitStartDateTime);
        return new GetUnreadNotificationsCountResponse(count);
    }

    @Transactional
    public void delete(
        MemberDetails memberDetails,
        Long notificationId
    ) {
        Long memberId = memberDetails.id();

        Notification notification = getNotification(notificationId);

        if (!notification.isOwnedBy(memberId)) {
            throw new CommonException(NOT_PERMITTED_FOR_NOTIFICATION);
        }

        if (notification.isSuggestion()) {
            suggestionNotificationService.delete(notificationId);
        }

        notificationRepository.delete(notification);
    }

    @Transactional
    public void sendMaintenanceNotificationToAllMembers(MaintenanceNotificationRequest maintenanceNotificationRequest) {
        if (!secretKeyForNotification.equals(maintenanceNotificationRequest.secretKey())) {
            throw new CommonException(INVALID_SECRET_KEY_FOR_NOTIFICATION);
        }

        NotificationMessageTemplate template = new NotificationMessageTemplate(
            maintenanceNotificationRequest.title(),
            maintenanceNotificationRequest.body(),
            Action.GO_HOME,
            NotificationType.NOTICE
        );

        Long lastId = null;

        while (true) {
            List<Long> memberIds = getAllMemberIds(lastId);

            if (memberIds.isEmpty()) {
                break;
            }

            notificationChunkProcessor.saveAndSend(memberIds, template);

            if (isLastChunk(memberIds)) {
                break;
            }

            lastId = memberIds.getLast();
        }
    }

    private List<Long> getAllMemberIds(Long lastId) {
        return ChunkReader.readChunk(
            memberRepository::findIdsAfter,
            lastId,
            chunkSize
        );
    }

    private void validateSizeRange(ReadNotificationsRequest readNotificationsRequest) {
        if (readNotificationsRequest.size() < 1) {
            throw new CommonException(INVALID_PAGE_SIZE_RANGE);
        }
    }

    private Long getNextCursor(
        boolean hasNext,
        List<ReadNotificationRow> notifications
    ) {
        if (hasNext) {
            return notifications.getLast().id();
        }
        return null;
    }

    private List<ReadNotificationRow> dropExtraNotificationResponse(
        boolean hasNext,
        List<ReadNotificationRow> notifications
    ) {
        if (hasNext) {
            notifications.removeLast();
        }
        return notifications;
    }

    private List<ReadNotificationRow> getNotificationResponsesByLastIdAndMember(
        MemberDetails memberDetails,
        Long lastId,
        LocalDateTime limitStartDateTime,
        Pageable pageable
    ) {
        Long memberId = memberDetails.id();
        if (lastId == null) {
            return notificationRepository.findLatestRows(memberId, limitStartDateTime, pageable);
        }
        return notificationRepository.findByCursorRows(memberId, lastId, limitStartDateTime, pageable);
    }

    private List<NotificationResponse> toNotificationResponses(List<ReadNotificationRow> readNotificationRows) {
        return readNotificationRows.stream()
            .map(this::getNotificationResponse)
            .collect(Collectors.toList());
    }

    private NotificationResponse getNotificationResponse(ReadNotificationRow readNotificationRow) {
        if (readNotificationRow.notificationType() != NotificationType.SUGGESTION) {
            return new GetNotificationResponse(readNotificationRow);
        }
        return new GetSuggestionNotificationResponse(readNotificationRow);
    }

    private void sendPushToMemberDevices(
        CreateTokenNotificationRequest createTokenNotificationRequest,
        List<Device> devicesByMember
    ) {
        Map<DevicePlatform, List<String>> tokensByPlatform = collectTokensByPlatform(devicesByMember);
        tokensByPlatform.forEach((platform, tokens) -> {
            SendMessageByFcmTokensRequest sendMessageByFcmTokensRequest = createTokenNotificationRequest.toSendMessageByFcmTokensRequest(
                    tokens, platform);
            publisher.publishEvent(sendMessageByFcmTokensRequest);
        });
    }

    private Map<DevicePlatform, List<String>> collectTokensByPlatform(List<Device> devices) {
        return devices.stream()
                .collect(Collectors.groupingBy(Device::getPlatform,
                        () -> new EnumMap<>(DevicePlatform.class),
                        Collectors.mapping(Device::getToken, Collectors.toList())));
    }

    private boolean isLastChunk(List<?> chunk) {
        return chunk.size() < chunkSize;
    }

    private Notification getNotification(Long id) {
        return notificationRepository.findByIdWithMember(id)
            .orElseThrow(() -> new CommonException(NotFoundErrorCode.NOT_FOUND_NOTIFICATION));
    }
}
