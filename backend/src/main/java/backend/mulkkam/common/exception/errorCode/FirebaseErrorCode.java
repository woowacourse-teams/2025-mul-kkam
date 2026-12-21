package backend.mulkkam.common.exception.errorCode;

import static backend.mulkkam.common.exception.errorCode.InternalServerErrorErrorCode.INTER_SERVER_ERROR_CODE;

import backend.mulkkam.common.exception.CommonException;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import java.util.Arrays;
import org.springframework.http.HttpStatus;

public enum FirebaseErrorCode implements ErrorCode {

    THIRD_PARTY_AUTH_ERROR(HttpStatus.UNAUTHORIZED),

    INVALID_ARGUMENT(HttpStatus.BAD_REQUEST),

    INTERNAL(HttpStatus.INTERNAL_SERVER_ERROR),

    QUOTA_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS),

    SENDER_ID_MISMATCH(HttpStatus.FORBIDDEN),

    UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),

    UNREGISTERED(HttpStatus.GONE),

    /**
     * FCM 전용 오류 코드가 없거나(네트워크, 상세 없는 HTTP 오류) 아직 모르는 코드인 실패
     */
    UNKNOWN(HttpStatus.INTERNAL_SERVER_ERROR);

    private final HttpStatus httpStatus;

    FirebaseErrorCode(HttpStatus httpStatus) {
        this.httpStatus = httpStatus;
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
