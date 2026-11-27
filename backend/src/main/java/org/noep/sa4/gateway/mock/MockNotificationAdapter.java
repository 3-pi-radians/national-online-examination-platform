package org.noep.sa4.gateway.mock;

import org.noep.common.config.NoepProperties;
import org.noep.sa4.gateway.api.NotificationGateway;
import org.noep.sa4.gateway.mock.server.MockMessagingServer;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Adapter SA1 → (simulated) SMS/e-mail providers. Deterministic failures for testing retries:
 * e-mail addresses at "fail.test" and mobile numbers ending in 0000 are rejected; a random failure
 * rate can also be configured (noep.mock.notification.failure-rate).
 */
@Component
@ConditionalOnMockProviders
public class MockNotificationAdapter implements NotificationGateway {

    private final MockMessagingServer server;
    private final double failureRate;

    public MockNotificationAdapter(MockMessagingServer server, NoepProperties props) {
        this.server = server;
        this.failureRate = props.mock().notification().failureRate();
    }

    @Override
    public DeliveryResult send(Channel channel, String recipient, String subject, String body) {
        boolean fail = recipient.endsWith("@fail.test") || recipient.endsWith("0000")
                || ThreadLocalRandom.current().nextDouble() < failureRate;
        var msg = server.record(channel.name(), recipient, subject, body, !fail);
        return fail
                ? new DeliveryResult(false, null, channel + " delivery failed")
                : new DeliveryResult(true, msg.id(), null);
    }
}
