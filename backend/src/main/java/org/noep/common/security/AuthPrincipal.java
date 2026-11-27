package org.noep.common.security;

import java.util.Set;

/** Authenticated caller. {@code displayName} is the NEID for candidates and the username for admins. */
public record AuthPrincipal(PrincipalType type, Long id, String displayName, Set<String> authorities) {
    public boolean isCandidate() {
        return type == PrincipalType.CANDIDATE;
    }
}
