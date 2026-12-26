package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

/** Small server-side settings and secrets (e.g. the transfer-letter signing key). Never sent to the browser. */
@Entity
@Table(name = "app_settings")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor
public class AppSetting {
    @Id
    @Column(name = "setting_key", length = 60)
    private String key;

    @Column(name = "setting_value", nullable = false, columnDefinition = "text")
    private String value;
}
