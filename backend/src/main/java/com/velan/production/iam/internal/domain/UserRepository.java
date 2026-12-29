package com.velan.production.iam.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository {

    record DirectoryStats(long total, long active, long inactive, long locked) {
    }

    PageQuery.PageResult<UserSummaryRecord> findPage(
            PageQuery pageQuery,
            String q,
            UUID departmentId,
            UUID sectionId,
            String role,
            Boolean active);

    DirectoryStats countDirectoryStats(Instant now);

    Optional<UserDetailRecord> findDetailById(UUID id);

    boolean existsByNormalizedLogin(String normalizedLogin);

    boolean existsByEmployeeId(String employeeId, UUID excludeId);

    Optional<UUID> findRoleIdByName(String roleName);

    long countActiveAdmins();

    void insertUser(
            UUID id,
            String name,
            String login,
            String passwordHash,
            String employeeId,
            UUID departmentId,
            String phone,
            String email,
            Instant now);

    void updateUserProfile(
            UUID id,
            String name,
            String employeeId,
            UUID departmentId,
            String phone,
            String email,
            Instant now);

    void updateActive(UUID id, boolean active, Instant now);

    void softDelete(UUID id, UUID deletedBy, Instant now);

    void resetPassword(UUID id, String passwordHash, Instant now);

    void clearLockout(UUID id, Instant now);

    void replaceUserRole(UUID userId, UUID roleId, UUID assignedBy, Instant now);

    void replaceUserSections(UUID userId, List<UUID> sectionIds, Instant now);
}
