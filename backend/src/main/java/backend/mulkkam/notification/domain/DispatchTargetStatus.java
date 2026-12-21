package backend.mulkkam.notification.domain;

import java.util.Set;

public enum DispatchTargetStatus {
    READY,
    SENT,
    RETRY,
    FAIL;

    /**
     * 아직 받지 않아 보낼 차례가 되면 다시 보내는 상태
     */
    public static final Set<DispatchTargetStatus> SENDABLE = Set.of(READY, RETRY);

    public boolean isSent() {
        return this == SENT;
    }

    public boolean isRetry() {
        return this == RETRY;
    }
}
