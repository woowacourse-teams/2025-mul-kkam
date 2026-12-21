package backend.mulkkam.common.exception.errorCode;

import static backend.mulkkam.common.exception.errorCode.InternalServerErrorErrorCode.INTER_SERVER_ERROR_CODE;

import backend.mulkkam.common.exception.CommonException;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import java.util.Arrays;
import java.util.Set;
import org.springframework.http.HttpStatus;

public enum FirebaseErrorCode implements ErrorCode {

    THIRD_PARTY_AUTH_ERROR(HttpStatus.UNAUTHORIZED, false),

    INVALID_ARGUMENT(HttpStatus.BAD_REQUEST, false),

    INTERNAL(HttpStatus.INTERNAL_SERVER_ERROR, true),

    QUOTA_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, true),

    SENDER_ID_MISMATCH(HttpStatus.FORBIDDEN, false),

    UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, true),

    UNREGISTERED(HttpStatus.GONE, false),

    /**
     * FCM 전용 오류 코드가 없거나(네트워크, 상세 없는 HTTP 오류) 아직 모르는 코드인 실패
     */
    UNKNOWN(HttpStatus.INTERNAL_SERVER_ERROR, false);

    /**
     * FCM 전용 오류 코드가 없는 실패(네트워크, 상세 없는 HTTP 오류) 중 다시 보내면 성공할 수 있는 것
     */
    private static final Set<com.google.firebase.ErrorCode> RETRYABLE_PLATFORM_ERRORS = Set.of(
            com.google.firebase.ErrorCode.UNAVAILABLE,
            com.google.firebase.ErrorCode.INTERNAL,
            com.google.firebase.ErrorCode.RESOURCE_EXHAUSTED
    );

    private final HttpStatus httpStatus;
    private final boolean retryable;

    FirebaseErrorCode(HttpStatus httpStatus, boolean retryable) {
        this.httpStatus = httpStatus;
        this.retryable = retryable;
    }

    public static boolean isRetryable(FirebaseMessagingException e) {
        MessagingErrorCode messagingErrorCode = e.getMessagingErrorCode();
        if (messagingErrorCode != null) {
            return from(e).retryable;
        }
        return RETRYABLE_PLATFORM_ERRORS.contains(e.getErrorCode());
    }

    /**
     * 우리 상수는 MessagingErrorCode를 그대로 옮긴 것이라 이름으로 찾고, 없으면 예외 대신 UNKNOWN을 돌려준다
     */
    public static FirebaseErrorCode from(FirebaseMessagingException e) {
        MessagingErrorCode messagingErrorCode = e.getMessagingErrorCode();
        if (messagingErrorCode == null) {
            return UNKNOWN;
        }
        return Arrays.stream(FirebaseErrorCode.values())
                .filter(firebaseErrorCode -> firebaseErrorCode.name().equals(messagingErrorCode.name()))
                .findAny()
                .orElse(UNKNOWN);
    }

    public static FirebaseErrorCode findByName(String name) {
        return Arrays.stream(FirebaseErrorCode.values())
                .filter(firebaseErrorCode -> firebaseErrorCode.name().equals(name))
                .findAny()
                .orElseThrow(() -> new CommonException(INTER_SERVER_ERROR_CODE, name));
    }

    @Override
    public HttpStatus getStatus() {
        return httpStatus;
    }
}
