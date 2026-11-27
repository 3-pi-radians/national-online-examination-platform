package org.noep.sa2.vault.workflow;

import lombok.RequiredArgsConstructor;
import org.noep.common.security.AuthPrincipal;
import org.noep.common.security.PrincipalResolver;
import org.noep.common.security.PrincipalType;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.Permissions;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Re-reads a staff member's status and roles on every request: suspending or revoking a staff member, or
 * removing a role, takes effect immediately. Suspended and revoked staff lose their sessions altogether.
 */
@Component
@RequiredArgsConstructor
public class StaffPrincipalResolver implements PrincipalResolver {

    private final StaffRepository staff;
    private final StaffRoleGrantRepository roles;

    @Override
    public PrincipalType supports() {
        return PrincipalType.STAFF;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AuthPrincipal> resolve(Long id) {
        return staff.findById(id)
                .filter(s -> s.getStatus() != StaffStatus.SUSPENDED && s.getStatus() != StaffStatus.REVOKED)
                .map(s -> new AuthPrincipal(PrincipalType.STAFF, s.getId(), s.getStaffCode(), authorities(s)));
    }

    Set<String> authorities(Staff s) {
        Set<String> a = new HashSet<>();
        a.add("ROLE_STAFF");
        if (Permissions.statusGrantsPermissions(s.getStatus())) {
            for (StaffRoleGrant g : roles.findByStaffId(s.getId())) {
                if (!g.isActive()) continue;
                a.add("ROLE_STAFF_" + g.getRole().name());
                Permissions.of(g.getRole()).forEach(p -> a.add("PERM_SA2_" + p));
            }
        }
        return Set.copyOf(a);
    }
}
