package org.noep.sa2.vault.security;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/** Refuses a production start with the mock KMS, mock adapters or default vault secrets. */
@Component
@RequiredArgsConstructor
public class VaultSafetyCheck {
    private final Environment environment;
    private final VaultProperties props;

    @EventListener(ApplicationStartedEvent.class)
    public void verify() {
        if (!environment.acceptsProfiles(Profiles.of("prod"))) {
            return;
        }
        if (props.mockAdapters()) {
            throw new IllegalStateException("Unsafe production configuration: noep.vault.mock-adapters must be false (configure a real HSM/KMS)");
        }
        if (props.kmsRootSecret().startsWith("dev-only") || props.sa3AckSecret().startsWith("dev-only")) {
            throw new IllegalStateException("Unsafe production configuration: vault secrets must be provided by the environment");
        }
    }
}
