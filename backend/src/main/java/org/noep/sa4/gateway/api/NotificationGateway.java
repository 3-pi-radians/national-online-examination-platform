package org.noep.sa4.gateway.api;

/** Transactional SMS (DLT templates) and e-mail delivery. */
public interface NotificationGateway {

    enum Channel { SMS, EMAIL }

    DeliveryResult send(Channel channel, String recipient, String subject, String body);

    record DeliveryResult(boolean accepted, String providerMessageId, String error) {}
}
