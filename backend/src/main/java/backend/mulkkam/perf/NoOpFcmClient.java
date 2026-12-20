package backend.mulkkam.perf;

import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTokenRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTokensRequest;
import backend.mulkkam.common.infrastructure.fcm.dto.request.SendMessageByFcmTopicRequest;
import backend.mulkkam.common.infrastructure.fcm.service.FcmClient;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 측정용: 전송 단계를 끊는다. 이벤트 발행과 리스너까지는 그대로 타고, FCM 호출만 하지 않는다.
 */
@Primary
@Profile("perf")
@Component
public class NoOpFcmClient extends FcmClient {

    public NoOpFcmClient() {
        super(null);
    }

    @Override
    public void sendMessageByToken(SendMessageByFcmTokenRequest request) {
    }

    @Override
    public void sendMessageByTopic(SendMessageByFcmTopicRequest request) {
    }

    @Override
    public void sendMulticast(SendMessageByFcmTokensRequest request) {
    }
}
