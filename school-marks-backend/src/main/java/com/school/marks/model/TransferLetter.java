package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

/**
 * Every transfer letter the system printed. Only the superadmin can read this log.
 * The code is printed small on the letter; the snapshot holds exactly what was printed.
 */
@Entity
@Table(name = "transfer_letters", indexes = @Index(name = "ix_transfer_letters_code", columnList = "code"))
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class TransferLetter {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long letterId;

    @Column(nullable = false)
    private Long studentId;

    @Column(nullable = false, length = 12)
    private String code;

    /** What the letter said, as JSON */
    @Column(nullable = false, columnDefinition = "text")
    private String snapshot;

    @Column(length = 60)
    private String issuedBy;

    @Column(nullable = false)
    @Builder.Default
    private OffsetDateTime issuedAt = OffsetDateTime.now();
}
