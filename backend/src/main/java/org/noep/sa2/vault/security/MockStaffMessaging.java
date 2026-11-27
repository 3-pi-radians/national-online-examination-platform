package org.noep.sa2.vault.security;

import lombok.RequiredArgsConstructor;
import org.noep.sa2.vault.data.StaffNotification;
import org.noep.sa2.vault.data.StaffNotificationRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Simulated e-mail/SMS: the message is recorded with status SIMULATED_SENT and shown in the staff portal. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "noep.vault.mock-adapters", havingValue = "true", matchIfMissing = true)
public class MockStaffMessaging implements StaffMessaging {
    private final StaffNotificationRepository notifications;

    @Override
    public void send(Long staffId, String channel, String subject, String body) {
        StaffNotification n = new StaffNotification();
        n.setStaffId(staffId);
        n.setChannel(channel);
        n.setSubject(subject);
        n.setBody(body.length() > 1000 ? body.substring(0, 1000) : body);
        n.setStatus("SIMULATED_SENT");
        n.setCreatedAt(Instant.now());
        notifications.save(n);
    }
}
