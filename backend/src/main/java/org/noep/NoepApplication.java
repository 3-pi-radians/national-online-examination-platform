package org.noep;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * National Online Examination Platform (NOEP).
 *
 * <p>This deployable hosts, as separate logical applications (top-level packages):
 * <ul>
 *   <li>{@code org.noep.sa1} – SA1 Candidate Portal &amp; Services (registration, exam application) and exam administration</li>
 *   <li>{@code org.noep.sa2} – SA2 Paper Setter Onboarding &amp; Secure Paper Vault (strict layers: web, workflow, domain, security, data)</li>
 *   <li>{@code org.noep.sa4} – SA4 External Integration Gateway (UIDAI, DigiLocker, payment, notifications)</li>
 *   <li>{@code org.noep.common} – cross-cutting infrastructure (security, audit, errors)</li>
 * </ul>
 * SA1 talks to SA4 only through {@code org.noep.sa4.gateway.api}; this rule is enforced by an ArchUnit test.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
@ConfigurationPropertiesScan
public class NoepApplication {
    public static void main(String[] args) {
        SpringApplication.run(NoepApplication.class, args);
    }
}
