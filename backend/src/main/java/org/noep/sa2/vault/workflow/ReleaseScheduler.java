package org.noep.sa2.vault.workflow;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Scheduled key release: ceremonies that meet every condition are released automatically at their time. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "noep.vault.auto-release", havingValue = "true", matchIfMissing = true)
public class ReleaseScheduler {
    private final ReleaseService releases;

    @Scheduled(fixedDelayString = "${noep.vault.auto-release-interval-ms:30000}", initialDelay = 20000)
    public void releaseDue() {
        int n = releases.releaseDue();
        if (n > 0) log.info("Scheduled key release: {} ceremony(ies) released", n);
    }
}
