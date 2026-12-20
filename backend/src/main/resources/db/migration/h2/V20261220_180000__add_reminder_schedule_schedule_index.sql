-- 매분 리마인더 조회를 schedule = ? 등호 비교로 바꾸면서, 초 단위가 남은 행을 분 단위로 버리고 인덱스를 추가한다.
UPDATE reminder_schedule
SET schedule = DATEADD(SECOND, -EXTRACT(SECOND FROM schedule), schedule)
WHERE EXTRACT(SECOND FROM schedule) <> 0;

CREATE INDEX idx_reminder_schedule_schedule ON reminder_schedule (schedule);
