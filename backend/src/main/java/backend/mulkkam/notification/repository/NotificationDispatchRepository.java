package backend.mulkkam.notification.repository;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.notification.domain.NotificationDispatch;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

public interface NotificationDispatchRepository extends JpaRepository<NotificationDispatch, Long> {

    /**
     * jakarta.persistence.lock.timeout에서 -2는 Hibernate가 FOR UPDATE SKIP LOCKED로 바꾸는 값
     */
    String SKIP_LOCKED = "-2";

    Optional<NotificationDispatch> findBySendMinuteAndTemplateKeyAndPlatform(
            LocalDateTime sendMinute,
            String templateKey,
            DevicePlatform platform
    );

    /**
     * 보낼 차례가 된 묶음과 PROCESSING에 멈춘 묶음을 잠가서 꺼낸다 (FOR UPDATE SKIP LOCKED).
     * 다른 서버가 잠근 행은 기다리지 않고 건너뛴다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = SKIP_LOCKED))
    @Query("""
            SELECT d
            FROM NotificationDispatch d
            WHERE (d.status = backend.mulkkam.notification.domain.DispatchStatus.WAITING AND d.nextAttemptAt <= :now)
               OR (d.status = backend.mulkkam.notification.domain.DispatchStatus.PROCESSING AND d.processingStartedAt < :staleBefore)
            ORDER BY d.id
            """)
    List<NotificationDispatch> findClaimable(
            @Param("now") LocalDateTime now,
            @Param("staleBefore") LocalDateTime staleBefore
    );
}
