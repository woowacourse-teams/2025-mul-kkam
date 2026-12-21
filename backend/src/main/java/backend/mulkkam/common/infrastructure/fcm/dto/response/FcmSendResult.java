package backend.mulkkam.common.infrastructure.fcm.dto.response;

/**
 * multicast로 보낸 토큰 하나의 결과. 실패면 다시 보낼지와 실패 이름(error)을 담는다.
 */
public record FcmSendResult(
        Outcome outcome,
        String error
) {

    public enum Outcome {
        SENT,
        RETRYABLE_FAILURE,
        PERMANENT_FAILURE
    }

    public static FcmSendResult sent() {
        return new FcmSendResult(Outcome.SENT, null);
    }

    public static FcmSendResult failure(boolean retryable, String error) {
        return new FcmSendResult(retryable ? Outcome.RETRYABLE_FAILURE : Outcome.PERMANENT_FAILURE, error);
    }
}
