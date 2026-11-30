package com.velan.production.shared.security;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Port for reading user active status, password-change state, role permissions,
 * per-user overrides, and section scope.
 */
public interface PermissionRepository {

    boolean isUserActive(UUID userId);

    default boolean mustChangePassword(UUID userId) {
        return false;
    }

    default Optional<Instant> passwordChangedAt(UUID userId) {
        return Optional.empty();
    }

    Set<String> findRolePermissions(UUID userId);

    /**
     * Map of permission code -> effect ("ALLOW" or "DENY").
     */
    Map<String, String> findUserOverrides(UUID userId);

    default Set<String> findAllCandidatePermissionCodes() {
        return Set.of();
    }

    Set<UUID> findUserSections(UUID userId);
}
