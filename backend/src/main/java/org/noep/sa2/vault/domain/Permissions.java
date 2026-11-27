package org.noep.sa2.vault.domain;

import org.noep.sa2.vault.data.StaffRole;
import org.noep.sa2.vault.data.StaffStatus;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Role → permission policy of SA2 (authorities are "PERM_SA2_&lt;permission&gt;"). Permissions say WHAT a staff
 * member may do; scopes (subjects, exam bodies) and separation-of-duty rules say ON WHAT.
 */
public final class Permissions {
    public static final String QUESTION_AUTHOR = "QUESTION_AUTHOR";
    public static final String QUESTION_MODERATE = "QUESTION_MODERATE";
    public static final String TRANSLATION_AUTHOR = "TRANSLATION_AUTHOR";
    public static final String TRANSLATION_REVIEW = "TRANSLATION_REVIEW";
    public static final String PAPER_REVIEW = "PAPER_REVIEW";
    public static final String CUSTODIAN_APPROVE = "CUSTODIAN_APPROVE";
    public static final String EXAM_CONFIG_SYNC = "EXAM_CONFIG_SYNC";
    public static final String BLUEPRINT_MANAGE = "BLUEPRINT_MANAGE";
    public static final String PAPER_ASSEMBLE = "PAPER_ASSEMBLE";
    public static final String VAULT_MANAGE = "VAULT_MANAGE";
    public static final String RELEASE_MANAGE = "RELEASE_MANAGE";
    public static final String ANSWER_KEY_EXPORT = "ANSWER_KEY_EXPORT";

    private static final Map<StaffRole, Set<String>> BY_ROLE = new EnumMap<>(StaffRole.class);

    static {
        BY_ROLE.put(StaffRole.QUESTION_SETTER, Set.of(QUESTION_AUTHOR));
        BY_ROLE.put(StaffRole.MODERATOR, Set.of(QUESTION_MODERATE, TRANSLATION_REVIEW));
        BY_ROLE.put(StaffRole.TRANSLATOR, Set.of(TRANSLATION_AUTHOR));
        BY_ROLE.put(StaffRole.PAPER_REVIEWER, Set.of(PAPER_REVIEW));
        BY_ROLE.put(StaffRole.KEY_CUSTODIAN, Set.of(CUSTODIAN_APPROVE));
        BY_ROLE.put(StaffRole.EXAM_BODY_ADMIN, Set.of(EXAM_CONFIG_SYNC, BLUEPRINT_MANAGE, PAPER_ASSEMBLE, VAULT_MANAGE,
                RELEASE_MANAGE, ANSWER_KEY_EXPORT));
    }

    /** Roles a person may apply for; exam-body administrators are appointed by the system administrator. */
    public static final Set<StaffRole> APPLICABLE_ROLES = EnumSet.of(StaffRole.QUESTION_SETTER, StaffRole.MODERATOR,
            StaffRole.TRANSLATOR, StaffRole.PAPER_REVIEWER, StaffRole.KEY_CUSTODIAN);

    private Permissions() {}

    public static Set<String> of(StaffRole role) {
        return BY_ROLE.getOrDefault(role, Set.of());
    }

    /** Only APPROVED staff hold any permission: applicants, rejected, suspended and revoked staff hold none. */
    public static boolean statusGrantsPermissions(StaffStatus status) {
        return status == StaffStatus.APPROVED;
    }
}
