package backend.mulkkam.notification.dto;

import backend.mulkkam.notification.domain.DispatchTargetStatus;

public record DispatchTargetResult(
        Long id,
        DispatchTargetStatus status,
        String error
) {
}
