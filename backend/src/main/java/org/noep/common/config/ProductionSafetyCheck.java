package org.noep.common.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Refuses to start a production deployment with development-only shortcuts switched on
 * (mock providers, test-OTP hints, demo seed data, default secrets).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProductionSafetyCheck {

    private final Environment environment;
    private final NoepProperties props;

    @EventListener(ApplicationStartedEvent.class)
    public void verify() {
        boolean prod = environment.acceptsProfiles(Profiles.of("prod"));
        if (!prod) {
            if (props.mock().enabled()) {
                log.warn("DEVELOPMENT MODE: SA4 mock providers are active (UIDAI, DigiLocker, payment, SMS/e-mail). "
                        + "Never use this configuration in production.");
            }
            return;
        }
        assertProd(!props.mock().enabled(), "noep.mock.enabled must be false in production");
        assertProd(!props.mock().exposeDevHints(), "noep.mock.expose-dev-hints must be false in production");
        assertProd(!props.seed().enabled(), "noep.seed.enabled must be false in production");
        assertProd(!props.security().identityPepper().startsWith("dev-only"),
                "noep.security.identity-pepper must be set to a real secret in production");
        assertProd(!environment.getProperty("noep.admit-card.secret", "dev-only").startsWith("dev-only"),
                "noep.admit-card.secret must be set to a real secret in production");
        assertProd(!environment.getProperty("noep.cbt.edge-root-secret", "dev-only").startsWith("dev-only"),
                "noep.cbt.edge-root-secret must be set to a real secret in production");
    }

    private static void assertProd(boolean ok, String message) {
        if (!ok) {
            throw new IllegalStateException("Unsafe production configuration: " + message);
        }
    }
}
