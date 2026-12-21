package backend.mulkkam.common.exception.errorCode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.firebase.ErrorCode;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class FirebaseErrorCodeTest {

    @DisplayName("FCM 전용 오류 코드는 모두 같은 이름의 코드로 바뀐다")
    @ParameterizedTest
    @EnumSource(MessagingErrorCode.class)
    void from_messagingErrorCode(MessagingErrorCode messagingErrorCode) {
        FirebaseMessagingException e = exception(messagingErrorCode, ErrorCode.UNKNOWN);

        assertThat(FirebaseErrorCode.from(e).name()).isEqualTo(messagingErrorCode.name());
    }

    @DisplayName("FCM 전용 오류 코드가 없으면 예외 없이 UNKNOWN이 된다")
    @Test
    void from_withoutMessagingErrorCode() {
        FirebaseMessagingException e = exception(null, ErrorCode.UNAVAILABLE);

        assertThat(FirebaseErrorCode.from(e)).isEqualTo(FirebaseErrorCode.UNKNOWN);
    }

    private FirebaseMessagingException exception(MessagingErrorCode messagingErrorCode, ErrorCode errorCode) {
        FirebaseMessagingException e = mock(FirebaseMessagingException.class);
        when(e.getMessagingErrorCode()).thenReturn(messagingErrorCode);
        when(e.getErrorCode()).thenReturn(errorCode);
        return e;
    }
}
