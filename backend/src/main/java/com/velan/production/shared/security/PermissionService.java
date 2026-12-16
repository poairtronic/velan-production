package com.velan.production.shared.security;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

/**
 * Resolves effective permissions for the current or specified user:
 * (a) user override DENY -> deny
 * (b) user override ALLOW -> allow
 * (c) any of the user's roles grants it -> allow
 * (d) otherwise deny.
 */
@Service("permissions")
public class PermissionService {

    private final PermissionRepository repository;

    public PermissionService(PermissionRepository repository) {
        this.repository = repository;
    }

    public boolean has(String permissionCode) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedUser user)) {
            return false;
        }
        if (user.roles() != null && user.roles().contains("ADMIN")) {
            return true;
        }
        return hasPermission(user.userId(), permissionCode);
    }

    public boolean hasPermission(UUID userId, String permissionCode) {
        if (userId == null || permissionCode == null || permissionCode.isBlank()) {
            return false;
        }
        Map<String, String> overrides = repository.findUserOverrides(userId);
        Set<String> rolePerms = repository.findRolePermissions(userId);
        return evaluatePermission(permissionCode, overrides, rolePerms);
    }

    public Set<String> effectivePermissions(UUID userId) {
        if (userId == null) {
            return Set.of();
        }
        Map<String, String> overrides = repository.findUserOverrides(userId);
        Set<String> rolePerms = repository.findRolePermissions(userId);
        Set<String> candidates = repository.findAllCandidatePermissionCodes();
        return candidates.stream()
                .filter(code -> evaluatePermission(code, overrides, rolePerms))
                .sorted()
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static boolean evaluatePermission(
            String permissionCode,
            Map<String, String> overrides,
            Set<String> rolePerms) {
        String effect = overrides.get(permissionCode);
        if ("DENY".equals(effect)) {
            return false;
        }
        if ("ALLOW".equals(effect)) {
            return true;
        }
        return rolePerms.contains(permissionCode);
    }
}
