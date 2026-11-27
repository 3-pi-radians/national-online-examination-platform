package org.noep.sa1.notification;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.error.ApiException;
import org.noep.sa4.gateway.api.NotificationGateway;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Template-based SMS/e-mail notifications. A notification is stored first (QUEUED) and dispatched
 * through the SA4 NotificationGateway only after the business transaction commits, so a rolled-back
 * action never notifies anybody. Failed deliveries are retried with back-off (max 3 attempts).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    public static final int MAX_ATTEMPTS = 3;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\w+)}}");

    private final NotificationRepository notifications;
    private final NotificationTemplateRepository templates;
    private final NotificationDispatcher dispatcher;

    @Transactional
    public void notify(Long candidateId, String channel, String templateCode, String recipient, Map<String, String> vars) {
        NotificationTemplate t = templates.findById(new NotificationTemplate.Key(templateCode, channel)).orElse(null);
        if (t == null) {
            log.warn("No {} template {}; notification skipped", channel, templateCode);
            return;
        }
        Notification n = new Notification();
        n.setCandidateId(candidateId);
        n.setChannel(channel);
        n.setTemplateCode(templateCode);
        n.setRecipient(recipient);
        n.setSubject(t.getSubject() == null ? null : render(t.getSubject(), vars));
        n.setBody(render(t.getBody(), vars));
        n.setStatus("QUEUED");
        n.setCreatedAt(Instant.now());
        n.setNextRetryAt(Instant.now());
        notifications.save(n);
        Long id = n.getId();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatcher.dispatch(id);
                }
            });
        } else {
            dispatcher.dispatch(id);
        }
    }

    static String render(String template, Map<String, String> vars) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = vars.getOrDefault(m.group(1), "");
            m.appendReplacement(sb, Matcher.quoteReplacement(v));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Retries failed/queued notifications whose back-off has elapsed. */
    @Scheduled(fixedDelayString = "${noep.notification.retry-interval-ms:15000}", initialDelay = 10000)
    public void retryDue() {
        List<Notification> due = notifications.findTop50ByStatusInAndNextRetryAtBeforeOrderByNextRetryAtAsc(
                List.of("QUEUED", "FAILED"), Instant.now());
        due.forEach(n -> dispatcher.dispatch(n.getId()));
    }

    @Transactional
    public Notification manualRetry(Long id) {
        Notification n = notifications.findById(id).orElseThrow(() -> ApiException.notFound("Notification"));
        if ("SENT".equals(n.getStatus())) {
            throw ApiException.conflict("ALREADY_SENT", "Notification was already delivered");
        }
        n.setStatus("FAILED");
        n.setAttempts(Math.min(n.getAttempts(), MAX_ATTEMPTS - 1));
        n.setNextRetryAt(Instant.now());
        notifications.saveAndFlush(n);
        dispatcher.dispatch(id);
        return notifications.findById(id).orElseThrow();
    }

    /** Separate bean so each dispatch runs in its own transaction. */
    @Service
    @RequiredArgsConstructor
    public static class NotificationDispatcher {
        private final NotificationRepository notifications;
        private final NotificationGateway gateway;

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void dispatch(Long id) {
            Notification n = notifications.findById(id).orElse(null);
            if (n == null || "SENT".equals(n.getStatus()) || "GAVE_UP".equals(n.getStatus())) {
                return;
            }
            n.setAttempts(n.getAttempts() + 1);
            NotificationGateway.DeliveryResult r;
            try {
                r = gateway.send(NotificationGateway.Channel.valueOf(n.getChannel()), n.getRecipient(), n.getSubject(), n.getBody());
            } catch (RuntimeException e) {
                r = new NotificationGateway.DeliveryResult(false, null, "Gateway error: " + e.getClass().getSimpleName());
            }
            if (r.accepted()) {
                n.setStatus("SENT");
                n.setSentAt(Instant.now());
                n.setProviderMessageId(r.providerMessageId());
                n.setLastError(null);
                n.setNextRetryAt(null);
            } else {
                n.setLastError(r.error());
                if (n.getAttempts() >= MAX_ATTEMPTS) {
                    n.setStatus("GAVE_UP");
                    n.setNextRetryAt(null);
                } else {
                    n.setStatus("FAILED");
                    n.setNextRetryAt(Instant.now().plus(Duration.ofSeconds(30L * n.getAttempts())));
                }
            }
        }
    }
}
