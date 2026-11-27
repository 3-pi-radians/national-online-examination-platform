package org.noep.common.security;

import java.util.Optional;

/**
 * Loads the current authorities of a principal for each request (so that disabling an admin or
 * changing a role takes effect immediately). Implemented by the SA1 candidate and admin modules.
 */
public interface PrincipalResolver {
    PrincipalType supports();

    Optional<AuthPrincipal> resolve(Long principalId);
}
