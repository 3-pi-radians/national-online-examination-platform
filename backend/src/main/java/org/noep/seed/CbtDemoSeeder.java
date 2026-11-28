package org.noep.seed;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.sa1.admin.AdminRoleRepository;
import org.noep.sa1.admin.AdminUser;
import org.noep.sa1.admin.AdminUserRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;

/** SA3 demo account: an invigilator assigned to the two Delhi centres. Idempotent. */
@Slf4j
@Component
@Order(40)
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "noep.seed", name = "enabled", havingValue = "true")
public class CbtDemoSeeder implements ApplicationRunner {

    public static final String INVIGILATOR = "invigilator";
    public static final String PASSWORD = "Invig@12345";

    private final AdminUserRepository admins;
    private final AdminRoleRepository roles;
    private final PasswordEncoder encoder;
    private final JdbcTemplate jdbc;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (admins.findByUsername(INVIGILATOR).isPresent()) return;
        AdminUser a = new AdminUser();
        a.setUsername(INVIGILATOR);
        a.setFullName("Centre Invigilator (Delhi)");
        a.setPasswordHash(encoder.encode(PASSWORD));
        a.setActive(true);
        a.setCreatedAt(Instant.now());
        a.setRoles(Set.of(roles.findByName("INVIGILATOR").orElseThrow()));
        admins.save(a);
        for (String c : new String[]{"DEL-001", "DEL-002"}) {
            jdbc.update("insert into cbt_invigilator_centre (username, centre_code) values (?, ?)", INVIGILATOR, c);
        }
        log.info("Seeded invigilator account '{}' for DEL-001 and DEL-002", INVIGILATOR);
    }
}
