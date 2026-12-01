package com.velan.production.engineering.internal.domain;

import com.velan.production.shared.error.MasterDataErrors;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable domain aggregate for reusable process templates with explicit lifecycle transitions.
 */
public record ProcessTemplate(
        UUID id,
        String code,
        String name,
        String description,
        ProcessTemplateStatus status,
        boolean active,
        long version,
        Instant createdAt,
        Instant updatedAt) {

    public ProcessTemplate {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(code, "code must not be null");
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (active != (status == ProcessTemplateStatus.ACTIVE)) {
            throw new IllegalArgumentException("active flag must equal (status == ACTIVE)");
        }
        if (version < 0) {
            throw new IllegalArgumentException("version must be >= 0");
        }
    }

    public static ProcessTemplate createDraft(
            UUID id, String code, String name, String description, Instant now) {
        return new ProcessTemplate(
                id,
                normalizeCode(code),
                normalizeName(name),
                normalizeDescription(description),
                ProcessTemplateStatus.DRAFT,
                false,
                0L,
                now,
                now);
    }

    public ProcessTemplate updateMetadata(String newName, String newDescription, Instant now) {
        return new ProcessTemplate(
                id,
                code,
                normalizeName(newName),
                normalizeDescription(newDescription),
                status,
                active,
                version + 1,
                createdAt,
                now);
    }

    public ProcessTemplate bumpVersion(Instant now) {
        return new ProcessTemplate(
                id,
                code,
                name,
                description,
                status,
                active,
                version + 1,
                createdAt,
                now);
    }

    public ProcessTemplate activate(int stepCount, boolean allOperationsActive, Instant now) {
        if (status != ProcessTemplateStatus.DRAFT) {
            throw MasterDataErrors.businessRule("Only DRAFT process templates can be activated");
        }
        validateActivatable(stepCount, allOperationsActive);
        return new ProcessTemplate(
                id,
                code,
                name,
                description,
                ProcessTemplateStatus.ACTIVE,
                true,
                version + 1,
                createdAt,
                now);
    }

    public ProcessTemplate deactivate(Instant now) {
        if (status != ProcessTemplateStatus.ACTIVE) {
            throw MasterDataErrors.businessRule("Only ACTIVE process templates can be deactivated");
        }
        return new ProcessTemplate(
                id,
                code,
                name,
                description,
                ProcessTemplateStatus.INACTIVE,
                false,
                version + 1,
                createdAt,
                now);
    }

    public ProcessTemplate reactivate(int stepCount, boolean allOperationsActive, Instant now) {
        if (status != ProcessTemplateStatus.INACTIVE) {
            throw MasterDataErrors.businessRule("Only INACTIVE process templates can be reactivated");
        }
        validateActivatable(stepCount, allOperationsActive);
        return new ProcessTemplate(
                id,
                code,
                name,
                description,
                ProcessTemplateStatus.ACTIVE,
                true,
                version + 1,
                createdAt,
                now);
    }

    public ProcessTemplate cloneAsDraft(
            UUID newId, String newCode, String newName, String newDescription, Instant now) {
        return createDraft(newId, newCode, newName, newDescription != null ? newDescription : description, now);
    }

    private static void validateActivatable(int stepCount, boolean allOperationsActive) {
        if (stepCount <= 0) {
            throw MasterDataErrors.businessRule("Cannot activate a process template with zero steps");
        }
        if (!allOperationsActive) {
            throw MasterDataErrors.businessRule(
                    "Cannot activate a process template that references inactive operations");
        }
    }

    private static String normalizeCode(String code) {
        if (code == null || code.trim().isEmpty()) {
            throw MasterDataErrors.businessRule("Process template code is required");
        }
        return code.trim();
    }

    private static String normalizeName(String name) {
        if (name == null || name.trim().isEmpty()) {
            throw MasterDataErrors.businessRule("Process template name is required");
        }
        return name.trim();
    }

    private static String normalizeDescription(String description) {
        if (description == null) {
            return null;
        }
        String trimmed = description.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
