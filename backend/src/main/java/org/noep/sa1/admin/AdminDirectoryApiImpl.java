package org.noep.sa1.admin;

import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.noep.sa1.admin.api.AdminDirectoryApi;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AdminDirectoryApiImpl implements AdminDirectoryApi {

    private final AdminUserRepository users;
    private final AdminRoleRepository roles;
    private final PasswordEncoder encoder;

    @Override
    @Transactional(readOnly = true)
    public List<StaffAccount> withAnyRole(Collection<String> wanted) {
        return users.findAll().stream().filter(u -> u.getRoles().stream().anyMatch(r -> wanted.contains(r.getName())))
                .sorted(Comparator.comparing(AdminUser::getUsername)).map(AdminDirectoryApiImpl::view).toList();
    }

    @Override
    @Transactional
    public StaffAccount create(String username, String fullName, String password, String role, Collection<String> allowed) {
        if (username == null || !username.matches("[a-z][a-z0-9._-]{2,40}")) throw ApiException.badRequest("INVALID_USERNAME", "Use 3–40 lower-case letters, digits, dots, hyphens");
        if (fullName == null || fullName.isBlank()) throw ApiException.badRequest("NAME_REQUIRED", "Enter the full name");
        if (password == null || password.length() < 10 || !password.matches(".*[A-Z].*") || !password.matches(".*[0-9].*") || !password.matches(".*[^A-Za-z0-9].*")) {
            throw ApiException.badRequest("WEAK_PASSWORD", "Password: at least 10 characters with a capital letter, a digit and a symbol");
        }
        if (!allowed.contains(role)) throw ApiException.forbidden("Role " + role + " cannot be granted here");
        if (users.findByUsername(username).isPresent()) throw ApiException.conflict("USERNAME_TAKEN", "That username is already in use");
        AdminUser u = new AdminUser();
        u.setUsername(username);
        u.setFullName(fullName.trim());
        u.setPasswordHash(encoder.encode(password));
        u.setActive(true);
        u.setCreatedAt(Instant.now());
        u.setRoles(new HashSet<>(Set.of(roles.findByName(role).orElseThrow(() -> ApiException.badRequest("UNKNOWN_ROLE", role)))));
        return view(users.save(u));
    }

    @Override
    @Transactional
    public StaffAccount setRoles(String username, Collection<String> wanted, Collection<String> allowed) {
        AdminUser u = users.findByUsername(username).orElseThrow(() -> ApiException.notFound("Account"));
        for (String r : wanted) if (!allowed.contains(r)) throw ApiException.forbidden("Role " + r + " cannot be granted here");
        Set<AdminRole> next = new HashSet<>();
        u.getRoles().stream().filter(r -> !allowed.contains(r.getName())).forEach(next::add);
        for (String r : wanted) next.add(roles.findByName(r).orElseThrow(() -> ApiException.badRequest("UNKNOWN_ROLE", r)));
        if (next.isEmpty()) throw ApiException.badRequest("ROLE_REQUIRED", "An account needs at least one role");
        u.setRoles(next);
        return view(u);
    }

    @Override
    @Transactional
    public StaffAccount setActive(String username, boolean active) {
        AdminUser u = users.findByUsername(username).orElseThrow(() -> ApiException.notFound("Account"));
        u.setActive(active);
        return view(u);
    }

    private static StaffAccount view(AdminUser u) {
        return new StaffAccount(u.getId(), u.getUsername(), u.getFullName(), u.isActive(), u.getRoles().stream().map(AdminRole::getName).sorted().toList());
    }
}
