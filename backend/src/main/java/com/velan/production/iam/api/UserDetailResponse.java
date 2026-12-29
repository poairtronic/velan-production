package com.velan.production.iam.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UserDetailResponse(
        UUID id,
        String name,
        String employeeId,
        String login,
        String phone,
        String email,
        boolean active,
        DepartmentResponse department,
        String role,
        List<SectionResponse> sections,
        boolean mustChangePassword,
        int failedLoginCount,
        Instant lockedUntil,
        Instant lastLoginAt,
        Instant passwordChangedAt,
        Instant createdAt,
        Instant updatedAt) {
}
