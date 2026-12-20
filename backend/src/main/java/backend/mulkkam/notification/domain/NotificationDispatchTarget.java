package backend.mulkkam.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 묶음의 수신자. 기기(토큰) 하나당 한 행. 저장·갱신은 대량이라 NotificationDispatchTargetRepository(JDBC)로 한다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "notification_dispatch_target")
@Entity
public class NotificationDispatchTarget {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long dispatchId;

    @Column(nullable = false)
    private Long memberId;

    @Column(nullable = false)
    private String token;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DispatchTargetStatus status;

    private LocalDateTime sentAt;

    private LocalDateTime lastAttemptAt;

    private String lastError;
}
