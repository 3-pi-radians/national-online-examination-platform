package org.noep.sa1.centre;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.security.CurrentPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Examination centres and their laboratories. Lifecycle:
 * PENDING_APPROVAL → ACTIVE / REJECTED, ACTIVE ↔ SUSPENDED. Only ACTIVE centres with active labs receive candidates.
 * Capacity per shift = sum of the seats of the centre's active labs.
 */
@Service
@RequiredArgsConstructor
public class CentreService {

    public static final String PENDING = "PENDING_APPROVAL", ACTIVE = "ACTIVE", REJECTED = "REJECTED", SUSPENDED = "SUSPENDED";

    private final ExamCentreRepository centres;
    private final CentreLabRepository labs;
    private final AuditService audit;

    public record LabInput(Long id, @NotBlank @Pattern(regexp = "[A-Z0-9-]{1,20}") String labCode, @Min(1) @Max(1000) int seats, boolean active) {}

    public record CentreInput(@NotBlank @Pattern(regexp = "[A-Z0-9-]{3,20}") String centreCode, @NotBlank @Size(max = 200) String name,
                              @NotBlank @Size(max = 400) String address, @NotBlank @Size(max = 100) String city,
                              @NotBlank @Size(max = 100) String state, @Pattern(regexp = "\\d{6}") String pinCode,
                              @Size(max = 120) String contactPerson, @Pattern(regexp = "^$|[6-9]\\d{9}") String contactPhone,
                              @Email @Size(max = 200) String contactEmail, @NotEmpty List<@Valid LabInput> labs) {}

    public record LabView(Long id, String labCode, int seats, boolean active) {}

    public record CentreView(Long id, String centreCode, String name, String address, String city, String state, String pinCode,
                             String contactPerson, String contactPhone, String contactEmail, String status, String remarks,
                             int capacityPerShift, List<LabView> labs, String createdBy, Instant createdAt, Instant updatedAt) {}

    @Transactional(readOnly = true)
    public List<CentreView> list() {
        return centres.findAllByOrderByCityAscCentreCodeAsc().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public CentreView get(Long id) {
        return view(find(id));
    }

    @Transactional
    public CentreView create(CentreInput in) {
        if (centres.findByCentreCode(in.centreCode()).isPresent()) {
            throw ApiException.conflict("CENTRE_CODE_EXISTS", "A centre with this code already exists");
        }
        ExamCentre c = new ExamCentre();
        c.setCentreCode(in.centreCode());
        c.setStatus(PENDING);
        c.setCreatedBy(actor());
        c.setCreatedAt(Instant.now());
        apply(c, in);
        c = centres.save(c);
        saveLabs(c, in.labs());
        audit.record("CENTRE_CREATED", "CENTRE", c.getCentreCode(), "city=" + c.getCity() + " capacity=" + capacity(c.getId()));
        return view(c);
    }

    /** Edits details and labs. A lab used by active allocations cannot be shrunk below its highest allotted seat or disabled. */
    @Transactional
    public CentreView update(Long id, CentreInput in, java.util.function.ToIntFunction<Long> highestSeatInUse) {
        ExamCentre c = centres.lockById(id).orElseThrow(() -> ApiException.notFound("Centre"));
        if (!c.getCentreCode().equals(in.centreCode())) throw ApiException.badRequest("CODE_IMMUTABLE", "The centre code cannot be changed");
        Map<Long, CentreLab> existing = new HashMap<>();
        labs.findByCentreIdOrderByLabCodeAsc(id).forEach(l -> existing.put(l.getId(), l));
        in = withLabIds(in, existing.values());
        for (LabInput li : in.labs()) {
            if (li.id() == null) continue;
            CentreLab l = existing.get(li.id());
            if (l == null) throw ApiException.badRequest("UNKNOWN_LAB", "Lab " + li.id() + " does not belong to this centre");
            int used = highestSeatInUse.applyAsInt(l.getId());
            if (used > 0 && (!li.active() || li.seats() < used)) {
                throw new ApiException(HttpStatus.CONFLICT, "LAB_IN_USE", "Lab " + l.getLabCode() + " has allotted seats up to " + used
                        + "; reallocate those candidates before reducing or disabling it");
            }
        }
        Set<Long> kept = new HashSet<>();
        in.labs().forEach(li -> { if (li.id() != null) kept.add(li.id()); });
        for (CentreLab l : existing.values()) {
            if (!kept.contains(l.getId()) && highestSeatInUse.applyAsInt(l.getId()) > 0) {
                throw new ApiException(HttpStatus.CONFLICT, "LAB_IN_USE", "Lab " + l.getLabCode() + " has allotted candidates and cannot be removed");
            }
        }
        String before = "capacity=" + capacity(id);
        apply(c, in);
        c.setUpdatedAt(Instant.now());
        existing.values().stream().filter(l -> !kept.contains(l.getId())).forEach(l -> { l.setActive(false); labs.save(l); });
        saveLabs(c, in.labs());
        audit.record("CENTRE_UPDATED", "CENTRE", c.getCentreCode(), before + " -> capacity=" + capacity(id));
        return view(c);
    }

    @Transactional
    public CentreView decide(Long id, String action, String remarks) {
        ExamCentre c = centres.lockById(id).orElseThrow(() -> ApiException.notFound("Centre"));
        String from = c.getStatus();
        String to = switch (action) {
            case "approve", "activate" -> (PENDING.equals(from) && "approve".equals(action)) || (SUSPENDED.equals(from) && "activate".equals(action)) ? ACTIVE : null;
            case "reject" -> PENDING.equals(from) ? REJECTED : null;
            case "suspend" -> ACTIVE.equals(from) ? SUSPENDED : null;
            default -> null;
        };
        if (to == null) throw ApiException.conflict("INVALID_TRANSITION", "Cannot " + action + " a centre that is " + from);
        if (("reject".equals(action) || "suspend".equals(action)) && (remarks == null || remarks.isBlank())) {
            throw ApiException.badRequest("REASON_REQUIRED", "A reason is required");
        }
        if (ACTIVE.equals(to) && capacity(id) == 0) throw ApiException.unprocessable("NO_CAPACITY", "Add at least one active lab before activating");
        c.setStatus(to);
        c.setRemarks(remarks);
        c.setUpdatedAt(Instant.now());
        audit.record("CENTRE_" + to, "CENTRE", c.getCentreCode(), "from=" + from + (remarks == null ? "" : " reason=" + remarks));
        return view(c);
    }

    public ExamCentre find(Long id) {
        return centres.findById(id).orElseThrow(() -> ApiException.notFound("Centre"));
    }

    public int capacity(Long centreId) {
        return labs.findByCentreIdOrderByLabCodeAsc(centreId).stream().filter(CentreLab::isActive).mapToInt(CentreLab::getSeats).sum();
    }

    CentreView view(ExamCentre c) {
        List<CentreLab> ls = labs.findByCentreIdOrderByLabCodeAsc(c.getId());
        return new CentreView(c.getId(), c.getCentreCode(), c.getName(), c.getAddress(), c.getCity(), c.getState(), c.getPinCode(),
                c.getContactPerson(), c.getContactPhone(), c.getContactEmail(), c.getStatus(), c.getRemarks(),
                ls.stream().filter(CentreLab::isActive).mapToInt(CentreLab::getSeats).sum(),
                ls.stream().map(l -> new LabView(l.getId(), l.getLabCode(), l.getSeats(), l.isActive())).toList(),
                c.getCreatedBy(), c.getCreatedAt(), c.getUpdatedAt());
    }

    /** A lab sent without an id but with the code of an existing lab is that lab. */
    private static CentreInput withLabIds(CentreInput in, Collection<CentreLab> existing) {
        List<LabInput> ls = in.labs().stream().map(li -> li.id() != null ? li : existing.stream()
                .filter(l -> l.getLabCode().equals(li.labCode())).findFirst()
                .map(l -> new LabInput(l.getId(), li.labCode(), li.seats(), li.active())).orElse(li)).toList();
        return new CentreInput(in.centreCode(), in.name(), in.address(), in.city(), in.state(), in.pinCode(), in.contactPerson(),
                in.contactPhone(), in.contactEmail(), ls);
    }

    private void apply(ExamCentre c, CentreInput in) {
        Set<String> codes = new HashSet<>();
        for (LabInput l : in.labs()) {
            if (!codes.add(l.labCode())) throw ApiException.badRequest("DUPLICATE_LAB", "Lab code " + l.labCode() + " is used twice");
        }
        c.setName(in.name().trim());
        c.setAddress(in.address().trim());
        c.setCity(in.city().trim());
        c.setState(in.state().trim());
        c.setPinCode(in.pinCode());
        c.setContactPerson(in.contactPerson());
        c.setContactPhone(in.contactPhone());
        c.setContactEmail(in.contactEmail());
        c.setUpdatedAt(Instant.now());
    }

    private void saveLabs(ExamCentre c, List<LabInput> inputs) {
        Map<Long, CentreLab> existing = new HashMap<>();
        labs.findByCentreIdOrderByLabCodeAsc(c.getId()).forEach(l -> existing.put(l.getId(), l));
        for (LabInput li : inputs) {
            CentreLab l = li.id() == null ? new CentreLab() : existing.get(li.id());
            l.setCentreId(c.getId());
            l.setLabCode(li.labCode());
            l.setSeats(li.seats());
            l.setActive(li.active());
            labs.save(l);
        }
    }

    private static String actor() {
        return CurrentPrincipal.optional().map(p -> p.displayName()).orElse("SYSTEM");
    }
}
