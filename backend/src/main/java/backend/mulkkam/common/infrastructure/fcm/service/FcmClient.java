package backend.mulkkam.common.infrastructure.fcm.service;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.common.exception.AlarmException;
import backend.mulkkam.common.exception.errorCode.FirebaseErrorCode;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendDispatchByFcmTokensRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTokenRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTokensRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTopicRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.response.FcmSendResult;
import com.google.api.core.ApiFutureCallback;
import com.google.api.core.ApiFutures;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.firebase.ErrorCode;
import com.google.firebase.messaging.*;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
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

    /**
     * FCM 전용 오류 코드가 없는 실패(네트워크, 상세 없는 HTTP 오류) 중 다시 보내면 성공할 수 있는 것.
     * SDK는 503만 스스로 재시도하므로 429(RESOURCE_EXHAUSTED)는 여기서 다시 보내지 않으면 사라진다.
     * 읽기 타임아웃(DEADLINE_EXCEEDED)은 FCM이 이미 보냈을 수 있어 넣지 않는다.
     */
    private static final Set<ErrorCode> RETRYABLE_PLATFORM_ERRORS = Set.of(
            ErrorCode.UNAVAILABLE,
            ErrorCode.INTERNAL,
            ErrorCode.RESOURCE_EXHAUSTED
    );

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
     * 발송 기록 묶음을 multicast로 보내고, 응답이 다 오면 토큰별 결과로 끝나는 future를 바로 돌려준다 (보낸 토큰 순서와 같음).
     * 같은 알림이 다시 가도 기기에서 하나로 보이게 Android tag, iOS apns-collapse-id에 collapseKey를 담는다.
     */
    public CompletableFuture<List<FcmSendResult>> sendDispatchAsync(SendDispatchByFcmTokensRequest request) {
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
        CompletableFuture<List<FcmSendResult>> results = new CompletableFuture<>();
        ApiFutures.addCallback(firebaseMessaging.sendEachForMulticastAsync(builder.build()), new ApiFutureCallback<>() {
            @Override
            public void onSuccess(BatchResponse response) {
                results.complete(response.getResponses().stream()
                        .map(sendResponse -> sendResponse.isSuccessful()
                                ? FcmSendResult.sent()
                                : classify(sendResponse.getException()))
                        .toList());
            }

            @Override
            public void onFailure(Throwable t) {
                if (t instanceof FirebaseMessagingException e) {
                    // 묶음 요청 자체가 실패하면 이번에 보낸 토큰 전부에 같은 결과를 남긴다
                    results.complete(Collections.nCopies(request.tokens().size(), classify(e)));
                    return;
                }
                results.completeExceptionally(t);
            }
        }, MoreExecutors.directExecutor());
        return results;
    }

    /**
     * FCM 전용 오류 코드가 없으면 UNKNOWN이 되고, 원래 SDK 공통 코드를 괄호에 남긴다. 예: UNKNOWN(DEADLINE_EXCEEDED)
     */
    private FcmSendResult classify(FirebaseMessagingException e) {
        FirebaseErrorCode errorCode = FirebaseErrorCode.from(e);
        boolean retryable = switch (errorCode) {
            case INTERNAL, UNAVAILABLE, QUOTA_EXCEEDED -> true;
            case THIRD_PARTY_AUTH_ERROR, INVALID_ARGUMENT, SENDER_ID_MISMATCH, UNREGISTERED -> false;
            case UNKNOWN -> RETRYABLE_PLATFORM_ERRORS.contains(e.getErrorCode());
        };
        if (errorCode == FirebaseErrorCode.UNKNOWN) {
            return FcmSendResult.failure(retryable, errorCode.name() + "(" + e.getErrorCode() + ")");
        }
        return FcmSendResult.failure(retryable, errorCode.name());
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