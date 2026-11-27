package org.noep.sa1.notification;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;

@Getter
@Setter
@Entity
@Table(name = "notification_template")
@IdClass(NotificationTemplate.Key.class)
public class NotificationTemplate {
    @Id
    private String code;
    @Id
    private String channel;
    private String subject;
    private String body;

    public record Key(String code, String channel) implements Serializable {
        public Key() {
            this(null, null);
        }
    }
}
