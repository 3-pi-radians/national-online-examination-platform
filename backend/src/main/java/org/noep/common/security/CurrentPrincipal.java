package org.noep.common.security;

import org.noep.common.error.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

public final class CurrentPrincipal {
    private CurrentPrincipal() {}

    public static Optional<AuthPrincipal> optional() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthPrincipal p) {
            return Optional.of(p);
        }
        return Optional.empty();
    }

    public static AuthPrincipal require() {
        return optional().orElseThrow(() ->
                new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Please log in"));
    }

    /** Id of the logged-in candidate; rejects admins and anonymous callers. */
    public static Long candidateId() {
        AuthPrincipal p = require();
        if (p.type() != PrincipalType.CANDIDATE) {
            throw ApiException.forbidden("Only candidates can perform this action");
        }
        return p.id();
    }
}
