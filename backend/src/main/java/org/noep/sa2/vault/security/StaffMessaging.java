package org.noep.sa2.vault.security;

/** Port: e-mail / SMS to examination staff. */
public interface StaffMessaging {
    void send(Long staffId, String channel, String subject, String body);
}
