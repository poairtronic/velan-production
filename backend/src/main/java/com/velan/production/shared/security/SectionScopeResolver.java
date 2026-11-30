package com.velan.production.shared.security;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Resolves section visibility scope by role:
 * - ADMIN, PM, DESIGNER, MANAGEMENT see all sections.
 * - OPERATOR and QC see only their assigned user_sections (0 rows = sees no sections, fail-closed).
 */
@Service
public class SectionScopeResolver {

    private static final Set<String> SECTION_SCOPED_ROLES = Set.of("OPERATOR", "QC");
    private static final Set<String> ALL_SECTION_ROLES = Set.of("ADMIN", "PM", "DESIGNER", "MANAGEMENT");

    private final PermissionRepository repository;

    public SectionScopeResolver(PermissionRepository repository) {
        this.repository = repository;
    }

    public SectionScope resolve(UUID userId, Collection<String> roles) {
        if (userId == null || roles == null || roles.isEmpty()) {
            return SectionScope.none();
        }
        boolean hasAllSectionRole = roles.stream().anyMatch(ALL_SECTION_ROLES::contains);
        if (hasAllSectionRole) {
            return SectionScope.all();
        }
        boolean hasScopedRole = roles.stream().anyMatch(SECTION_SCOPED_ROLES::contains);
        if (hasScopedRole) {
            return SectionScope.restricted(repository.findUserSections(userId));
        }
        return SectionScope.none();
    }
}
