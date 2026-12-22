package backend.mulkkam.notification.domain;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.common.infrastructure.fcm.domain.Action;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 같은 분, 같은 문구, 같은 플랫폼으로 보낼 리마인더 묶음. 내용과 재시도 시점을 묶음에 한 번만 둔다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "notification_dispatch")
@Entity
public class NotificationDispatch {

    public static final int MAX_ATTEMPTS = 4;

    private static final Duration BASE_BACKOFF = Duration.ofSeconds(2);
    private static final DateTimeFormatter COLLAPSE_KEY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmm");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private LocalDateTime sendMinute;

    @Column(nullable = false)
    private String templateKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DevicePlatform platform;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Action action;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DispatchStatus status;

    @Column(nullable = false)
    private int attemptCount;

    @Column(nullable = false)
    private LocalDateTime nextAttemptAt;

    private LocalDateTime processingStartedAt;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    public NotificationDispatch(
            LocalDateTime sendTime,
            String templateKey,
            DevicePlatform platform,
            String title,
            String body,
            Action action
    ) {
        this.sendMinute = sendTime.truncatedTo(ChronoUnit.MINUTES);
        this.templateKey = templateKey;
        this.platform = platform;
        this.title = title;
        this.body = body;
        this.action = action;
        this.status = DispatchStatus.WAITING;
        this.attemptCount = 0;
        this.nextAttemptAt = this.sendMinute;
        this.createdAt = LocalDateTime.now();
    }

    /**
     * 처리기가 꺼낸 묶음. 다른 서버는 WAITING만 찾으므로 가져가지 않고, 멈추면 processingStartedAt으로 찾는다.
     */
    public void startProcessing(LocalDateTime now) {
        this.status = DispatchStatus.PROCESSING;
        this.processingStartedAt = now;
    }

    /**
     * 기기에서 같은 알림을 하나로 보이게 하는 키. Android tag, iOS apns-collapse-id에 같은 값을 쓴다.
     */
    public String collapseKey() {
        return sendMinute.format(COLLAPSE_KEY_FORMAT) + "-" + templateKey;
    }

    /**
     * 한 번 보낸 뒤 결과를 반영한다. 다시 보낼 기기가 없으면 DONE, 남았으면 2·4·8초 뒤로 미룬다.
     *
     * @return 시도 횟수를 다 써서 남은 RETRY 기기를 FAIL로 바꿔야 하면 true
     */
    public boolean finishAttempt(int retryCount, LocalDateTime now) {
        this.attemptCount++;
        if (retryCount == 0) {
            this.status = DispatchStatus.DONE;
            return false;
        }
        if (attemptCount >= MAX_ATTEMPTS) {
            this.status = DispatchStatus.DONE;
            return true;
        }
        this.status = DispatchStatus.WAITING;
        this.nextAttemptAt = now.plus(backoff(attemptCount));
        return false;
    }

    /**
     * DONE이 된 뒤에 새 기기가 들어온 묶음을 다시 보낼 차례로 되돌린다.
     * DONE에는 RETRY 기기가 남지 않으므로 시도 횟수는 새로 센다.
     */
    public void reopenIfDone(LocalDateTime now) {
        if (status != DispatchStatus.DONE) {
            return;
        }
        this.status = DispatchStatus.WAITING;
        this.attemptCount = 0;
        this.nextAttemptAt = now;
    }

    static Duration backoff(int attemptCount) {
        return BASE_BACKOFF.multipliedBy(1L << (attemptCount - 1));
    }
}
