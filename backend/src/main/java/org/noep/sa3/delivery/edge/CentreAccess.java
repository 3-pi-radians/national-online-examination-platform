package org.noep.sa3.delivery.edge;

import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.noep.common.security.AuthPrincipal;
import org.noep.common.security.CurrentPrincipal;
import org.noep.sa1.allocation.api.AdmitCardApi;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Which centres the signed-in staff member may operate: CBT managers see all, invigilators their assigned centres. */
@Component
@RequiredArgsConstructor
public class CentreAccess {

    private final JdbcTemplate jdbc;
    private final AdmitCardApi sa1;

    public boolean manager() {
        return CurrentPrincipal.optional().map(p -> p.authorities().contains("PERM_CBT_MANAGE")).orElse(false);
    }

    public List<AdmitCardApi.Centre> visibleCentres() {
        List<AdmitCardApi.Centre> all = sa1.centres().stream().filter(c -> "ACTIVE".equals(c.status()) || "SUSPENDED".equals(c.status())).toList();
        if (manager()) return all;
        Set<String> mine = assigned();
        return all.stream().filter(c -> mine.contains(c.centreCode())).toList();
    }

    public void require(String centreCode) {
        if (manager()) return;
        if (!assigned().contains(centreCode)) throw ApiException.forbidden("You are not assigned to centre " + centreCode);
    }

    public Set<String> assigned() {
        AuthPrincipal p = CurrentPrincipal.require();
        return jdbc.queryForList("select centre_code from cbt_invigilator_centre where username = ?", String.class, p.displayName())
                .stream().collect(Collectors.toSet());
    }
}
