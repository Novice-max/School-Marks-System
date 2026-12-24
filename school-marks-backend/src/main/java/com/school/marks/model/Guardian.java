package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

/**
 * A parent or guardian. One guardian can be linked to several learners
 * (siblings share their guardians), so details are typed once.
 * The phone number is stored normalised (2547XXXXXXXX) and is unique:
 * it's how the office recognises a returning parent.
 */
@Entity
@Table(name = "guardians")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Guardian {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long guardianId;

    @Column(nullable = false, length = 120)
    private String fullName;

    @Column(nullable = false, unique = true, length = 20)
    private String phone;

    @Column(length = 20)
    private String altPhone;

    @Column(length = 120)
    private String email;

    @Column(length = 120)
    private String residence;

    @Column(length = 80)
    private String occupation;

    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
}
