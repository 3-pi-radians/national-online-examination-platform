package org.noep.sa4.gateway.mock.server;

import lombok.extern.slf4j.Slf4j;
import org.noep.common.util.Refs;
import org.noep.sa4.gateway.mock.ConditionalOnMockProviders;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

/** Simulated SMS gateway / mail server. Keeps an outbox that the development notification panel shows. */
@Slf4j
@Component
@ConditionalOnMockProviders
public class MockMessagingServer {

    public record OutboxMessage(String id, String channel, String recipient, String subject, String body,
                                boolean delivered, Instant at) {}

    private final Deque<OutboxMessage> outbox = new ConcurrentLinkedDeque<>();

    public OutboxMessage record(String channel, String recipient, String subject, String body, boolean delivered) {
        OutboxMessage m = new OutboxMessage("MSG-" + Refs.digits(10), channel, recipient, subject, body, delivered, Instant.now());
        outbox.addFirst(m);
        while (outbox.size() > 300) {
            outbox.pollLast();
        }
        log.info("MOCK {} to={} delivered={} subject={} body={}", channel, recipient, delivered, subject, body);
        return m;
    }

    public List<OutboxMessage> recent(int limit) {
        List<OutboxMessage> list = new ArrayList<>();
        for (OutboxMessage m : outbox) {
            if (list.size() >= limit) {
                break;
            }
            list.add(m);
        }
        return list;
    }
}
