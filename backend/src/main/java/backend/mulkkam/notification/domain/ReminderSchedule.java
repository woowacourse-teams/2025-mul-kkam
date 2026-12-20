package backend.mulkkam.notification.domain;


import backend.mulkkam.common.domain.BaseEntity;
import backend.mulkkam.member.domain.Member;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLRestriction;

@Getter
@SQLRestriction("deleted_at IS NULL")
@SQLDelete(sql = "UPDATE reminder_schedule SET deleted_at = NOW() WHERE id = ?")
@NoArgsConstructor
@AllArgsConstructor
@Entity
public class ReminderSchedule extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    private Member member;

    @Column(nullable = false)
    private LocalTime schedule;

    public ReminderSchedule(
            Member member,
            LocalTime schedule
    ) {
        this.member = member;
        this.schedule = truncateToMinute(schedule);
    }

    public void modifyTime(LocalTime schedule) {
        this.schedule = truncateToMinute(schedule);
    }

    /**
     * 매분 조회가 schedule = :schedule 등호 비교라서 초 이하를 버려 저장한다.
     */
    private static LocalTime truncateToMinute(LocalTime schedule) {
        if (schedule == null) {
            return null;
        }
        return schedule.truncatedTo(ChronoUnit.MINUTES);
    }
}
