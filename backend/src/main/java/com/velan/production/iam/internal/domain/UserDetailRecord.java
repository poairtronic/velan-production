package com.velan.production.iam.internal.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UserDetailRecord(
        UUID id,
        String name,
        String employeeId,
        String login,
        String phone,
        String email,
        boolean active,
        DepartmentRecord department,
        String role,
        List<SectionRecord> sections,
        boolean mustChangePassword,
        int failedLoginCount,
        Instant lockedUntil,
        Instant lastLoginAt,
        Instant passwordChangedAt,
        Instant createdAt,
        Instant updatedAt) {
}
