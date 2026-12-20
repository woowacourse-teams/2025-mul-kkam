package backend.mulkkam.notification.service;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.common.infrastructure.fcm.domain.Action;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTokensRequest;
import backend.mulkkam.device.repository.DeviceRepository;
import backend.mulkkam.notification.domain.NotificationType;
import backend.mulkkam.notification.dto.NotificationMessageTemplate;
import backend.mulkkam.notification.repository.NotificationBatchRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class NotificationChunkProcessorTest {

    private final NotificationMessageTemplate template = new NotificationMessageTemplate(
            "제목", "본문", Action.GO_HOME, NotificationType.REMIND
    );

    @Mock
    private DeviceRepository deviceRepository;

    @Mock
    private NotificationBatchRepository notificationBatchRepository;

    @Mock
    private ApplicationEventPublisher publisher;

    @InjectMocks
    private NotificationChunkProcessor notificationChunkProcessor;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(notificationChunkProcessor, "batchSize", 1_000);
    }

    @DisplayName("청크의 멤버들에게 알림을 저장하고 플랫폼별 FCM 이벤트를 발행한다")
    @Test
    void success_savesAndPublishes() {
        // given
        List<Long> memberIds = List.of(1L, 2L);
        List<String> tokens = List.of("fcm-token-1", "fcm-token-2");
        when(deviceRepository.findAllTokenByMemberIdInAndPlatform(memberIds, DevicePlatform.ANDROID))
                .thenReturn(tokens);
        when(deviceRepository.findAllTokenByMemberIdInAndPlatform(memberIds, DevicePlatform.IOS))
                .thenReturn(List.of());

        // when
        notificationChunkProcessor.saveAndSend(memberIds, template);

        // then
        verify(notificationBatchRepository).batchInsert(
                argThat(dtos -> dtos.size() == 2 &&
                        dtos.stream().allMatch(dto -> dto.notificationType() == NotificationType.REMIND)
                ),
                eq(1000)
        );
        verify(publisher).publishEvent(
                argThat((SendMessageByFcmTokensRequest event) ->
                        event.allTokens().containsAll(tokens)
                                && event.platform() == DevicePlatform.ANDROID
                )
        );
    }

    @DisplayName("멤버의 디바이스가 없어도 알림은 저장하고 FCM 이벤트는 발행하지 않는다")
    @Test
    void success_whenMemberHasNoDevices() {
        // given
        List<Long> memberIds = List.of(1L, 2L);
        when(deviceRepository.findAllTokenByMemberIdInAndPlatform(memberIds, DevicePlatform.ANDROID))
                .thenReturn(List.of());
        when(deviceRepository.findAllTokenByMemberIdInAndPlatform(memberIds, DevicePlatform.IOS))
                .thenReturn(List.of());

        // when
        notificationChunkProcessor.saveAndSend(memberIds, template);

        // then
        verify(notificationBatchRepository).batchInsert(argThat(dtos -> dtos.size() == 2), eq(1000));
        verify(publisher, never()).publishEvent(any());
    }
}
