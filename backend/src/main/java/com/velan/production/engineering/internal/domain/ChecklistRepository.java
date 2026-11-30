package com.velan.production.engineering.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface ChecklistRepository {

    PageQuery.PageResult<ChecklistRecord> findPage(PageQuery pageQuery, Boolean active, String q);

    Optional<ChecklistRecord> findById(UUID id);

    boolean existsByCodeIgnoreCase(String code);

    ChecklistRecord insert(UUID id, String code, String name, String description, Instant now);

    ChecklistRecord update(UUID id, String name, String description, Instant now);

    ChecklistRecord updateActive(UUID id, boolean active, Instant now);
}
