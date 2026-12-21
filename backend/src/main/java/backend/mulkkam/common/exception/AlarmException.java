package backend.mulkkam.common.exception;

import backend.mulkkam.common.exception.errorCode.ErrorCode;
import backend.mulkkam.common.exception.errorCode.FirebaseErrorCode;
import com.google.firebase.messaging.FirebaseMessagingException;

public class AlarmException extends CommonException {

    public AlarmException(FirebaseMessagingException firebaseMessagingException) {
        super(getErrorCode(firebaseMessagingException));
    }

    private static ErrorCode getErrorCode(FirebaseMessagingException firebaseMessagingException) {
        return FirebaseErrorCode.from(firebaseMessagingException);
    }
}
