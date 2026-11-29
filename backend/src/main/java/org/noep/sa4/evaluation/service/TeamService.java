package org.noep.sa4.evaluation.service;

import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.noep.sa1.admin.api.AdminDirectoryApi;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** The evaluation team: accounts holding SA4 roles (managed through SA1's directory contract) and their exam scopes. */
@Service
@RequiredArgsConstructor
public class TeamService {

    public static final List<String> ROLES = List.of("EVALUATION_ADMIN", "EVALUATOR", "EVAL_MODERATOR", "SUBJECT_EXPERT", "GRIEVANCE_OFFICER", "EXAM_OFFICIAL");

    private final AdminDirectoryApi directory;
    private final JdbcTemplate jdbc;
    private final EvalSupport support;

    public record Member(String username, String fullName, boolean active, List<String> roles, List<String> scopes) {}

    public record CreateRequest(String username, String fullName, String password, String role, List<String> scopes) {}

    @Transactional(readOnly = true)
    public List<Member> list() {
        return directory.withAnyRole(ROLES).stream().map(a -> new Member(a.username(), a.fullName(), a.active(),
                a.roles().stream().filter(ROLES::contains).toList(), scopes(a.username()))).toList();
    }

    @Transactional
    public Member create(CreateRequest r) {
        requireSystemAdmin();
        AdminDirectoryApi.StaffAccount a = directory.create(r.username(), r.fullName(), r.password(), r.role(), ROLES);
        setScopes(a.username(), r.scopes());
        support.audit("EV_TEAM_CREATED", "ADMIN_USER", a.username(), "role=" + r.role() + " scopes=" + r.scopes());
        return find(a.username());
    }

    @Transactional
    public Member update(String username, List<String> roles, List<String> scopes, Boolean active) {
        requireSystemAdmin();
        if (roles != null) directory.setRoles(username, roles, ROLES);
        if (active != null) directory.setActive(username, active);
        if (scopes != null) setScopes(username, scopes);
        support.audit("EV_TEAM_UPDATED", "ADMIN_USER", username, "roles=" + roles + " scopes=" + scopes + " active=" + active);
        return find(username);
    }

    private Member find(String username) {
        return list().stream().filter(m -> m.username().equals(username)).findFirst().orElseThrow(() -> ApiException.notFound("Account"));
    }

    private List<String> scopes(String username) {
        return jdbc.queryForList("select exam_code from ev_scope where username = ? order by exam_code", String.class, username);
    }

    private void setScopes(String username, List<String> scopes) {
        if (scopes == null) return;
        for (String s : scopes) if (!s.matches("\\*|[A-Z0-9-]{2,30}")) throw ApiException.badRequest("INVALID_SCOPE", "Invalid examination code " + s);
        jdbc.update("delete from ev_scope where username = ?", username);
        new LinkedHashSet<>(scopes).forEach(s -> jdbc.update("insert into ev_scope (username, exam_code) values (?, ?)", username, s));
    }

    private void requireSystemAdmin() {
        if (!support.superAdmin()) throw ApiException.forbidden("Only a system administrator manages the evaluation team");
    }
}
