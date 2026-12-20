package backend.mulkkam.common.infrastructure.fcm.service;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.common.exception.AlarmException;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendDispatchByFcmTokensRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTokenRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTokensRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTopicRequest;
import com.google.firebase.messaging.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@RequiredArgsConstructor
@Component
public class FcmClient {

    /**
     * FCM multicast 한 번에 보낼 수 있는 최대 토큰 수
     */
    public static final int MAX_MULTICAST_TOKENS = 500;

    private static final String ACTION = "action";
    private static final String DEFAULT_SOUND = "default";
    private static final int CLEAR_BADGE = 0;
    private static final String APNS_COLLAPSE_ID_HEADER = "apns-collapse-id";

    private final FirebaseMessaging firebaseMessaging;

    public void sendMessageByToken(SendMessageByFcmTokenRequest request) {
        try {
            Message message = messageBuilder(
                    request.title(),
                    request.body(),
                    request.action().name(),
                    request.platform()
            )
                    .setToken(request.token())
                    .build();

            String messageId = firebaseMessaging.send(message);

            log.info("[FCM SUCCESS] token={}, messageId={}, action={}",
                    request.token(), messageId, request.action());

        } catch (FirebaseMessagingException e) {
            log.error("[FCM FAILED] token={}, errorCode={}, errorMessage={}, action={}",
                    request.token(), e.getMessagingErrorCode(), e.getMessage(), request.action());
            throw new AlarmException(e);
        }
    }

    public void sendMessageByTopic(SendMessageByFcmTopicRequest request) {
        try {
            Message message = messageBuilder(
                    request.title(),
                    request.body(),
                    request.action().name(),
                    request.platform()
            )
                    .setTopic(request.topic())
                    .build();

            firebaseMessaging.send(message);

        } catch (FirebaseMessagingException e) {
            throw new AlarmException(e);
        }
    }

    public void sendMulticast(SendMessageByFcmTokensRequest request) {
        try {
            MulticastMessage message = multicastMessageBuilder(
                    request.title(),
                    request.body(),
                    request.action().name(),
                    request.platform()
            )
                    .addAllTokens(request.allTokens())
                    .build();

            BatchResponse response = firebaseMessaging.sendEachForMulticast(message);

            log.info("[FCM MULTICAST] successCount={}, failureCount={}, totalCount={}, action={}",
                    response.getSuccessCount(),
                    response.getFailureCount(),
                    request.allTokens().size(),
                    request.action());
                if (response.getFailureCount() > 0) {
            int index = 0;
            for (SendResponse sendResponse : response.getResponses()) {
                if (!sendResponse.isSuccessful()) {
                    FirebaseMessagingException e = sendResponse.getException();

                    log.error("[FCM FAILURE DETAIL] token={}, errorCode={}, errorMessage={}",
                            request.allTokens().get(index),
                            e != null ? e.getMessagingErrorCode() : "UNKNOWN",
                            e != null ? e.getMessage() : "NO_MESSAGE");
                }
                index++;
            }
        }

        } catch (FirebaseMessagingException e) {
            log.error("[FCM MULTICAST FAILED] tokenCount={}, errorCode={}, errorMessage={}, action={}",
                    request.allTokens().size(),
                    e.getMessagingErrorCode(),
                    e.getMessage(),
                    request.action());
            throw new AlarmException(e);
        }
    }

    /**
     * 발송 기록 묶음을 multicast로 보내고 토큰별 결과를 돌려준다 (보낸 토큰 순서와 같음).
     * 같은 알림이 다시 가도 기기에서 하나로 보이게 Android tag, iOS apns-collapse-id에 collapseKey를 담는다.
     */
    public BatchResponse sendDispatch(SendDispatchByFcmTokensRequest request) throws FirebaseMessagingException {
        MulticastMessage.Builder builder = multicastMessageBuilder(
                request.title(),
                request.body(),
                request.action().name(),
                request.platform()
        )
                .addAllTokens(request.tokens());
        if (request.platform().isIos()) {
            builder.setApnsConfig(buildApnsConfig(request.title(), request.body(), request.collapseKey()));
        } else {
            builder.setAndroidConfig(AndroidConfig.builder()
                    .setNotification(AndroidNotification.builder()
                            .setTag(request.collapseKey())
                            .build())
                    .build());
        }
        return firebaseMessaging.sendEachForMulticast(builder.build());
    }

    private Message.Builder messageBuilder(String title, String body, String action, DevicePlatform platform) {
        Message.Builder builder = Message.builder()

                // ✅ iOS / Android 공통 알림 표시용 (핵심)
                .setNotification(Notification.builder()
                        .setTitle(title)
                        .setBody(body)
                        .build())

                // ✅ 앱 내부 로직 처리용
                .putData("title", title)
                .putData("body", body)
                .putData(ACTION, action);

        if (platform == DevicePlatform.IOS) {
            builder.setApnsConfig(buildApnsConfig(title, body));
        }

        return builder;
    }

    private MulticastMessage.Builder multicastMessageBuilder(String title, String body, String action,
                                                             DevicePlatform platform) {
        MulticastMessage.Builder builder = MulticastMessage.builder()

                // ✅ iOS / Android 공통 알림 표시용
                .setNotification(Notification.builder()
                        .setTitle(title)
                        .setBody(body)
                        .build())

                // ✅ 앱 내부 처리용
                .putData("title", title)
                .putData("body", body)
                .putData(ACTION, action);

        if (platform == DevicePlatform.IOS) {
            builder.setApnsConfig(buildApnsConfig(title, body));
        }

        return builder;
    }

    private ApnsConfig buildApnsConfig(String title, String body) {
        return buildApnsConfigBuilder(title, body).build();
    }

    private ApnsConfig buildApnsConfig(String title, String body, String collapseKey) {
        return buildApnsConfigBuilder(title, body)
                .putHeader(APNS_COLLAPSE_ID_HEADER, collapseKey)
                .build();
    }

    private ApnsConfig.Builder buildApnsConfigBuilder(String title, String body) {
        return ApnsConfig.builder()
                .setAps(Aps.builder()
                        .setAlert(ApsAlert.builder()
                                .setTitle(title)
                                .setBody(body)
                                .build())
                        .setSound(DEFAULT_SOUND)
                        .setBadge(CLEAR_BADGE)
                        .build());
    }
}