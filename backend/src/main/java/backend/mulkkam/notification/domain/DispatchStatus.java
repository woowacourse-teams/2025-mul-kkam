package backend.mulkkam.notification.domain;

/**
 * 묶음의 처리 단계. 결과(성공·실패)는 수신자 행이 들고 있다.
 */
public enum DispatchStatus {
    WAITING,
    PROCESSING,
    DONE
}
