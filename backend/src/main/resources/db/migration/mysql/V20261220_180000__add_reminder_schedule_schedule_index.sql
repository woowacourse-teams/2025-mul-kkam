-- ALLOW_DROP
-- reason: idx_reminder_schedule_member(member_id)는 uq_member_schedule_active(member_id, schedule, active_key)의 앞부분과 같아,
--         회원별 조회·삭제와 FK가 유니크 인덱스로 처리된다. 쓰기 비용만 늘리는 중복 인덱스라 제거한다.

-- 매분 리마인더 조회를 schedule = ? 등호 비교로 바꾸면서, 초 단위가 남은 행을 분 단위로 버리고 인덱스를 추가한다.
UPDATE reminder_schedule
SET schedule = SEC_TO_TIME(TIME_TO_SEC(schedule) DIV 60 * 60)
WHERE SECOND(schedule) <> 0;

CREATE INDEX idx_reminder_schedule_schedule ON reminder_schedule (schedule);

DROP INDEX idx_reminder_schedule_member ON reminder_schedule;
