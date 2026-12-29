package com.velan.production.iam.internal.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UserSummaryRecord(
        UUID id,
        String name,
        String employeeId,
        String login,
        String email,
        String phone,
        boolean active,
        boolean mustChangePassword,
        int failedLoginCount,
        Instant lockedUntil,
        Instant lastLoginAt,
        UUID departmentId,
        String departmentCode,
        String departmentName,
        String role,
        List<UUID> sectionIds,
        Instant createdAt,
        Instant updatedAt) {
}
