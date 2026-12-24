package com.school.marks.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "users")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long userId;

    @Column(unique = true, nullable = false)
    private String username;

    // Never serialise the hash. Mark.enteredBy embeds a User, so without this
    // every marks response leaked the BCrypt hash of whoever entered the mark.
    @JsonIgnore
    @Column(nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @OneToOne
    @JoinColumn(name = "teacher_id")
    private Teacher teacher;

    // Display name for ADMIN / SUPERADMIN accounts (teachers use Teacher.fullName)
    private String fullName;

    @Column(nullable = false)
    @Builder.Default
    private Boolean isFirstLogin = true;

    @Column(nullable = false)
    @Builder.Default
    private Boolean isActive = true;

    private LocalDateTime lastLogin;

    /** Name shown in the UI and the audit log. */
    public String getDisplayName() {
        if (teacher != null) return teacher.getFullName();
        if (fullName != null && !fullName.isBlank()) return fullName;
        if (role == Role.SUPERADMIN) return "Super Admin";
        return role == Role.SECRETARY ? "Secretary" : "Administrator";
    }

    /**
     * HEADTEACHER = a teacher's own login with admin powers added
     * (assignments, exams, teacher profiles, reports). Exactly one at a time,
     * chosen by the superadmin. Never sees the audit log.
     *
     * SECRETARY = school office. Runs student records (admissions, profiles,
     * guardians, leaving) and prints reports; sees marks read-only. No teachers,
     * exams, assignments or mark editing.
     */
    public enum Role {
        SUPERADMIN, ADMIN, HEADTEACHER, TEACHER, SECRETARY
    }
}
