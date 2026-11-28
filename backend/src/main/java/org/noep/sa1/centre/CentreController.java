package org.noep.sa1.centre;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.noep.sa1.allocation.AllocationQueries;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Admin – examination centres")
@RestController
@RequestMapping("/api/admin/centres")
@RequiredArgsConstructor
public class CentreController {

    private final CentreService centres;
    private final AllocationQueries allocations;

    public record Decision(String remarks) {}

    @PreAuthorize("hasAuthority('PERM_CENTRE_MANAGE') or hasAuthority('PERM_CENTRE_APPROVE')")
    @GetMapping
    public List<CentreService.CentreView> list() {
        return centres.list();
    }

    @PreAuthorize("hasAuthority('PERM_CENTRE_MANAGE') or hasAuthority('PERM_CENTRE_APPROVE')")
    @GetMapping("/{id}")
    public CentreService.CentreView get(@PathVariable Long id) {
        return centres.get(id);
    }

    @PreAuthorize("hasAuthority('PERM_CENTRE_MANAGE')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CentreService.CentreView create(@Valid @RequestBody CentreService.CentreInput in) {
        return centres.create(in);
    }

    @PreAuthorize("hasAuthority('PERM_CENTRE_MANAGE')")
    @PutMapping("/{id}")
    public CentreService.CentreView update(@PathVariable Long id, @Valid @RequestBody CentreService.CentreInput in) {
        return centres.update(id, in, allocations::highestSeatInUse);
    }

    @PreAuthorize("hasAuthority('PERM_CENTRE_APPROVE')")
    @PostMapping("/{id}/{action:approve|reject|suspend|activate}")
    public CentreService.CentreView decide(@PathVariable Long id, @PathVariable String action, @RequestBody(required = false) Decision d) {
        if ("suspend".equals(action) && allocations.activeAtCentre(id) > 0) {
            throw org.noep.common.error.ApiException.conflict("CENTRE_HAS_ALLOCATIONS", allocations.activeAtCentre(id)
                    + " candidates are allotted to this centre; reassign them before suspending it");
        }
        return centres.decide(id, action, d == null ? null : d.remarks());
    }

    @PreAuthorize("hasAuthority('PERM_CENTRE_MANAGE') or hasAuthority('PERM_CENTRE_APPROVE')")
    @GetMapping("/{id}/allocations")
    public List<AllocationQueries.AllocationRow> history(@PathVariable Long id) {
        return allocations.forCentre(id);
    }
}
