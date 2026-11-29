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

/** SA4 demo team (password Eval@12345). Idempotent per account. */
@Slf4j
@Component
@Order(50)
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "noep.seed", name = "enabled", havingValue = "true")
public class EvalDemoSeeder implements ApplicationRunner {

    public static final String PASSWORD = "Eval@12345";

    private final AdminUserRepository admins;
    private final AdminRoleRepository roles;
    private final PasswordEncoder encoder;
    private final JdbcTemplate jdbc;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        account("evaladmin", "Evaluation Administrator", "EVALUATION_ADMIN", "*");
        account("evaluator1", "Dr. Kiran Joshi (evaluator)", "EVALUATOR", "*");
        account("evaluator2", "Prof. Leela Menon (evaluator, GATE only)", "EVALUATOR", "GATE-27");
        account("moderator1", "Dr. Arvind Rao (moderator)", "EVAL_MODERATOR", "*");
        account("expert1", "Prof. Sushma Iyer (subject expert)", "SUBJECT_EXPERT", "*");
        account("grievance1", "Grievance Officer", "GRIEVANCE_OFFICER", "*");
        account("official1", "Examination Official", "EXAM_OFFICIAL", "*");
    }

    private void account(String username, String name, String role, String scope) {
        if (admins.findByUsername(username).isPresent()) return;
        AdminUser a = new AdminUser();
        a.setUsername(username);
        a.setFullName(name);
        a.setPasswordHash(encoder.encode(PASSWORD));
        a.setActive(true);
        a.setCreatedAt(Instant.now());
        a.setRoles(Set.of(roles.findByName(role).orElseThrow()));
        admins.save(a);
        jdbc.update("insert into ev_scope (username, exam_code) values (?, ?)", username, scope);
        log.info("Seeded SA4 account {} ({})", username, role);
    }
}
