package org.noep.sa2.vault.workflow;

import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.noep.common.security.AuthPrincipal;
import org.noep.common.security.CurrentPrincipal;
import org.noep.common.security.PrincipalType;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.Permissions;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Who is calling and what they may touch. Every SA2 service checks permission (role) AND scope (subject /
 * exam body) here, on the server; the UI only mirrors these rules.
 */
@Component
@RequiredArgsConstructor
public class StaffContext {

    private final StaffRepository staff;
    private final StaffRoleGrantRepository roles;
    private final StaffScopeRepository scopes;

    public record Me(Staff staff, Set<StaffRole> roles, Set<String> permissions, Set<String> subjects,
                     Set<String> examBodies) {
        public Long id() {
            return staff.getId();
        }

        public String code() {
            return staff.getStaffCode();
        }

        public boolean has(String permission) {
            return permissions.contains(permission);
        }

        /** "QUESTION_SETTER,MODERATOR" – recorded with every audit event as the actor's role. */
        public String roleList() {
            return roles.stream().map(Enum::name).sorted().collect(Collectors.joining(","));
        }
    }

    public Me current() {
        AuthPrincipal p = CurrentPrincipal.require();
        if (p.type() != PrincipalType.STAFF) throw ApiException.forbidden("Only examination staff can use this function");
        Staff s = staff.findById(p.id()).orElseThrow(() -> ApiException.forbidden("Unknown staff member"));
        Set<StaffRole> active = EnumSet.noneOf(StaffRole.class);
        Set<String> perms = new HashSet<>();
        if (Permissions.statusGrantsPermissions(s.getStatus())) {
            roles.findByStaffId(s.getId()).stream().filter(StaffRoleGrant::isActive).forEach(g -> {
                active.add(g.getRole());
                perms.addAll(Permissions.of(g.getRole()));
            });
        }
        Set<String> subjects = new TreeSet<>(), bodies = new TreeSet<>();
        scopes.findByStaffId(s.getId()).forEach(sc -> (sc.getScopeType() == ScopeType.SUBJECT ? subjects : bodies).add(sc.getScopeValue()));
        return new Me(s, active, perms, subjects, bodies);
    }

    /** Current staff member holding {@code permission}; 403 otherwise (including unapproved applicants). */
    public Me require(String permission) {
        Me me = current();
        if (me.staff().getStatus() != StaffStatus.APPROVED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "STAFF_NOT_APPROVED",
                    "Your staff account is not approved (status: " + me.staff().getStatus() + ")");
        }
        if (!me.has(permission)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "PERMISSION_DENIED", "Your role does not allow this action (" + permission + ")");
        }
        return me;
    }

    public void requireSubject(Me me, String subjectCode) {
        if (!me.subjects().contains(subjectCode)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SUBJECT_NOT_AUTHORISED",
                    "You are not authorised for subject " + subjectCode);
        }
    }

    public void requireExamBody(Me me, String examBodyCode) {
        if (!me.examBodies().contains(examBodyCode)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EXAM_BODY_NOT_AUTHORISED",
                    "You are not authorised for exam body " + examBodyCode);
        }
    }

    /** Maker-checker: nobody approves their own work. */
    public static void requireDifferent(Long makerId, Me checker, String what) {
        if (Objects.equals(makerId, checker.id())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SELF_APPROVAL_FORBIDDEN", "You cannot " + what + " your own work");
        }
    }
}
