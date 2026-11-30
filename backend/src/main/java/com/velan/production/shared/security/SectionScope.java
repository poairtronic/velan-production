package com.velan.production.shared.security;

import java.util.Set;
import java.util.UUID;

/**
 * Section visibility scope for a user:
 * - allSections = true for ADMIN, PM, DESIGNER, MANAGEMENT.
 * - allSections = false for OPERATOR and QC (restricted to sectionIds; empty = sees no sections).
 */
public record SectionScope(boolean allSections, Set<UUID> sectionIds) {

    public static SectionScope all() {
        return new SectionScope(true, Set.of());
    }

    public static SectionScope none() {
        return new SectionScope(false, Set.of());
    }

    public static SectionScope restricted(Set<UUID> sectionIds) {
        if (sectionIds == null || sectionIds.isEmpty()) {
            return none();
        }
        return new SectionScope(false, Set.copyOf(sectionIds));
    }
}
