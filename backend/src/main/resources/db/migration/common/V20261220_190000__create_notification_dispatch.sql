-- 리마인더 발송 기록 (Outbox). 묶음은 같은 분·같은 문구·같은 플랫폼으로 보낼 내용과 처리 단계를, 수신자는 기기마다 받았는지를 기록한다.
CREATE TABLE notification_dispatch
(
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    send_minute           DATETIME     NOT NULL,
    template_key          VARCHAR(50)  NOT NULL,
    platform              VARCHAR(20)  NOT NULL,
    title                 VARCHAR(255) NOT NULL,
    body                  VARCHAR(255) NOT NULL,
    action                VARCHAR(50)  NOT NULL,
    status                VARCHAR(20)  NOT NULL,
    attempt_count         INT          NOT NULL,
    next_attempt_at       DATETIME(6)  NOT NULL,
    processing_started_at DATETIME(6)  NULL,
    created_at            DATETIME(6)  NOT NULL,
    CONSTRAINT uq_notification_dispatch UNIQUE (send_minute, template_key, platform)
);

CREATE INDEX idx_notification_dispatch_status_next ON notification_dispatch (status, next_attempt_at);

CREATE TABLE notification_dispatch_target
(
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    dispatch_id     BIGINT       NOT NULL,
    member_id       BIGINT       NOT NULL,
    token           VARCHAR(255) NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    sent_at         DATETIME(6)  NULL,
    last_attempt_at DATETIME(6)  NULL,
    last_error      VARCHAR(50)  NULL,
    CONSTRAINT fk_notification_dispatch_target_dispatch FOREIGN KEY (dispatch_id) REFERENCES notification_dispatch (id),
    CONSTRAINT uq_notification_dispatch_target UNIQUE (dispatch_id, token)
);

CREATE INDEX idx_notification_dispatch_target_dispatch ON notification_dispatch_target (dispatch_id);
