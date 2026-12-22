package backend.mulkkam.common.infrastructure.fcm.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.common.infrastructure.fcm.domain.Action;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendDispatchByFcmTokensRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.response.FcmSendResult;
import backend.mulkkam.common.infrastructure.fcm.dto.response.FcmSendResult.Outcome;
import com.google.api.core.ApiFutures;
import com.google.firebase.ErrorCode;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.MulticastMessage;
import com.google.firebase.messaging.SendResponse;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FcmClientDispatchTest {

    private final FirebaseMessaging firebaseMessaging = mock(FirebaseMessaging.class);
    private final FcmClient fcmClient = new FcmClient(firebaseMessaging);

    @DisplayName("FCM 전용 오류 코드는 INTERNAL, UNAVAILABLE, QUOTA_EXCEEDED만 다시 보내고 실패 이름은 그 코드 이름으로 남긴다")
    @ParameterizedTest
    @CsvSource({
            "INTERNAL, RETRYABLE_FAILURE",
            "UNAVAILABLE, RETRYABLE_FAILURE",
            "QUOTA_EXCEEDED, RETRYABLE_FAILURE",
            "THIRD_PARTY_AUTH_ERROR, PERMANENT_FAILURE",
            "INVALID_ARGUMENT, PERMANENT_FAILURE",
            "SENDER_ID_MISMATCH, PERMANENT_FAILURE",
            "UNREGISTERED, PERMANENT_FAILURE"
    })
    void classify_messagingErrorCode(MessagingErrorCode messagingErrorCode, Outcome expected) {
        // given
        respondWith(failed(messagingErrorCode, ErrorCode.UNKNOWN));

        // when
        List<FcmSendResult> results = fcmClient.sendDispatchAsync(request("a")).join();

        // then
        assertThat(results).containsExactly(new FcmSendResult(expected, messagingErrorCode.name()));
    }

    @DisplayName("FCM 전용 오류 코드가 없으면 UNKNOWN(공통 코드)로 남기고, UNAVAILABLE·INTERNAL·RESOURCE_EXHAUSTED만 다시 보낸다")
    @ParameterizedTest
    @CsvSource({
            "UNAVAILABLE, RETRYABLE_FAILURE",
            "INTERNAL, RETRYABLE_FAILURE",
            "RESOURCE_EXHAUSTED, RETRYABLE_FAILURE",
            "DEADLINE_EXCEEDED, PERMANENT_FAILURE",
            "UNKNOWN, PERMANENT_FAILURE",
            "PERMISSION_DENIED, PERMANENT_FAILURE"
    })
    void classify_platformErrorCode(ErrorCode errorCode, Outcome expected) {
        // given
        respondWith(failed(null, errorCode));

        // when
        List<FcmSendResult> results = fcmClient.sendDispatchAsync(request("a")).join();

        // then
        assertThat(results).containsExactly(new FcmSendResult(expected, "UNKNOWN(" + errorCode.name() + ")"));
    }

    @DisplayName("토큰별 결과를 보낸 토큰 순서대로 돌려준다")
    @Test
    void resultsInTokenOrder() {
        // given
        respondWith(succeeded(), failed(MessagingErrorCode.UNREGISTERED, ErrorCode.NOT_FOUND), succeeded());

        // when
        List<FcmSendResult> results = fcmClient.sendDispatchAsync(request("a", "b", "c")).join();

        // then
        assertThat(results).containsExactly(
                FcmSendResult.sent(),
                new FcmSendResult(Outcome.PERMANENT_FAILURE, "UNREGISTERED"),
                FcmSendResult.sent()
        );
    }

    @DisplayName("묶음 요청 자체가 실패하면 보낸 토큰 전부에 같은 결과를 돌려준다")
    @Test
    void wholeRequestFailure() {
        // given
        FirebaseMessagingException e = exception(null, ErrorCode.UNAVAILABLE);
        when(firebaseMessaging.sendEachForMulticastAsync(any(MulticastMessage.class)))
                .thenReturn(ApiFutures.immediateFailedFuture(e));

        // when
        List<FcmSendResult> results = fcmClient.sendDispatchAsync(request("a", "b")).join();

        // then
        assertThat(results).containsOnly(new FcmSendResult(Outcome.RETRYABLE_FAILURE, "UNKNOWN(UNAVAILABLE)"))
                .hasSize(2);
    }

    private SendDispatchByFcmTokensRequest request(String... tokens) {
        return new SendDispatchByFcmTokensRequest(
                "title", "body", Action.GO_HOME, DevicePlatform.ANDROID, List.of(tokens), "202612201400-REMIND_1"
        );
    }

    @DisplayName("FCM 예외가 아닌 실패는 결과로 바꾸지 않고 future를 예외로 끝낸다")
    @Test
    void nonFirebaseFailureCompletesExceptionally() {
        // given
        IllegalStateException e = new IllegalStateException("boom");
        when(firebaseMessaging.sendEachForMulticastAsync(any(MulticastMessage.class)))
                .thenReturn(ApiFutures.immediateFailedFuture(e));

        // when & then
        assertThatThrownBy(() -> fcmClient.sendDispatchAsync(request("a")).join())
                .isInstanceOf(CompletionException.class)
                .hasCause(e);
    }

    private void respondWith(SendResponse... responses) {
        BatchResponse batchResponse = mock(BatchResponse.class);
        when(batchResponse.getResponses()).thenReturn(List.of(responses));
        when(firebaseMessaging.sendEachForMulticastAsync(any(MulticastMessage.class)))
                .thenReturn(ApiFutures.immediateFuture(batchResponse));
    }

    private SendResponse succeeded() {
        SendResponse response = mock(SendResponse.class);
        when(response.isSuccessful()).thenReturn(true);
        return response;
    }

    private SendResponse failed(MessagingErrorCode messagingErrorCode, ErrorCode errorCode) {
        SendResponse response = mock(SendResponse.class);
        FirebaseMessagingException e = exception(messagingErrorCode, errorCode);
        when(response.isSuccessful()).thenReturn(false);
        when(response.getException()).thenReturn(e);
        return response;
    }

    private FirebaseMessagingException exception(MessagingErrorCode messagingErrorCode, ErrorCode errorCode) {
        FirebaseMessagingException e = mock(FirebaseMessagingException.class);
        when(e.getMessagingErrorCode()).thenReturn(messagingErrorCode);
        when(e.getErrorCode()).thenReturn(errorCode);
        return e;
    }
}
