package com.velan.production.iam.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface DepartmentRepository {

    PageQuery.PageResult<DepartmentRecord> findPage(PageQuery pageQuery, Boolean active, String q);

    Optional<DepartmentRecord> findById(UUID id);

    boolean existsByCode(String code, UUID excludeId);

    DepartmentRecord insert(UUID id, String code, String name, Instant now);

    DepartmentRecord update(UUID id, String code, String name, Instant now);

    DepartmentRecord updateActive(UUID id, boolean active, Instant now);

    long countActiveUsers(UUID departmentId);
}
