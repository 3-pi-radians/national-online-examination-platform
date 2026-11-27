package org.noep.sa1.admin;

import lombok.RequiredArgsConstructor;
import org.noep.common.security.AuthPrincipal;
import org.noep.common.security.PrincipalResolver;
import org.noep.common.security.PrincipalType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/** Admin authorities: ROLE_ADMIN, ROLE_ADMIN_&lt;role&gt; and PERM_&lt;permission&gt; (re-read every request). */
@Component
@RequiredArgsConstructor
public class AdminPrincipalResolver implements PrincipalResolver {

    private final AdminUserRepository admins;

    @Override
    public PrincipalType supports() {
        return PrincipalType.ADMIN;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AuthPrincipal> resolve(Long id) {
        return admins.findById(id).filter(AdminUser::isActive).map(a -> {
            Set<String> authorities = new HashSet<>();
            authorities.add("ROLE_ADMIN");
            a.getRoles().forEach(r -> {
                authorities.add("ROLE_ADMIN_" + r.getName());
                r.getPermissions().forEach(p -> authorities.add("PERM_" + p.getName()));
            });
            return new AuthPrincipal(PrincipalType.ADMIN, a.getId(), a.getUsername(), Set.copyOf(authorities));
        });
    }
}
