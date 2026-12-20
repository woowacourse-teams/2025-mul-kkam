package backend.mulkkam.common.infrastructure.fcm.dto.request;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.common.infrastructure.fcm.domain.Action;
import backend.mulkkam.notification.domain.NotificationDispatch;
import java.util.List;

public record SendDispatchByFcmTokensRequest(
        String title,
        String body,
        Action action,
        DevicePlatform platform,
        List<String> tokens,
        String collapseKey
) {

    public SendDispatchByFcmTokensRequest(
            NotificationDispatch dispatch,
            List<String> tokens
    ) {
        this(
                dispatch.getTitle(),
                dispatch.getBody(),
                dispatch.getAction(),
                dispatch.getPlatform(),
                tokens,
                dispatch.collapseKey()
        );
    }
}
