package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_staff_notification (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_staff_notification")
public class StaffNotification {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long staffId;
    private String channel;
    private String subject;
    private String body;
    private String status;
    private Instant createdAt;
}
