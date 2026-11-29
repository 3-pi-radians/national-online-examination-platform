package org.noep.sa1.admin.api;

import java.util.Collection;
import java.util.List;

/**
 * Published SA1 contract "sa1.admin-directory.v1": platform staff accounts (administrator logins). Other
 * applications may list and manage accounts holding their own roles, never others.
 */
public interface AdminDirectoryApi {

    String CONTRACT_VERSION = "sa1.admin-directory.v1";

    record StaffAccount(Long id, String username, String fullName, boolean active, List<String> roles) {}

    /** Accounts holding at least one of the given roles. */
    List<StaffAccount> withAnyRole(Collection<String> roles);

    /** Creates an account with one role; the role must be in {@code allowedRoles}. */
    StaffAccount create(String username, String fullName, String password, String role, Collection<String> allowedRoles);

    /** Replaces the account's roles within {@code allowedRoles}; roles outside that set are kept unchanged. */
    StaffAccount setRoles(String username, Collection<String> roles, Collection<String> allowedRoles);

    StaffAccount setActive(String username, boolean active);
}
