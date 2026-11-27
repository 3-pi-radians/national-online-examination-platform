package org.noep.sa1.candidate;

import lombok.RequiredArgsConstructor;
import org.noep.common.security.AuthPrincipal;
import org.noep.common.security.PrincipalResolver;
import org.noep.common.security.PrincipalType;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class CandidatePrincipalResolver implements PrincipalResolver {

    private final CandidateRepository candidates;

    @Override
    public PrincipalType supports() {
        return PrincipalType.CANDIDATE;
    }

    @Override
    public Optional<AuthPrincipal> resolve(Long id) {
        return candidates.findById(id).filter(c -> "ACTIVE".equals(c.getStatus()))
                .map(c -> new AuthPrincipal(PrincipalType.CANDIDATE, c.getId(), c.getNeid(), Set.of("ROLE_CANDIDATE")));
    }
}
