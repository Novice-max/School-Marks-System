package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.OffsetDateTime;

/**
 * One school year ('2026'). Exactly one is current.
 * A CLOSED year is history: its marks can no longer be edited from the
 * normal screens (only a superadmin correction, which is audited).
 */
@Entity
@Table(name = "academic_years")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AcademicYear {

    @Id
    @Column(name = "academic_year", length = 9)
    private String academicYear;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    @Builder.Default
    private Status status = Status.OPEN;

    @Column(nullable = false)
    @Builder.Default
    private Boolean isCurrent = false;

    private OffsetDateTime closedAt;

    @Column(length = 100)
    private String closedBy;

    // The headteacher for this year: their name prints on this year's report
    // cards, so reprints of a past year keep the name of who led it.
    @ManyToOne
    @JoinColumn(name = "headteacher_id")
    private Teacher headteacher;

    public enum Status { OPEN, CLOSED }

    public boolean isClosed() {
        return status == Status.CLOSED;
    }
}
