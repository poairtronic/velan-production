package com.velan.production.engineering.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface UnitRepository {

    PageQuery.PageResult<UnitRecord> findPage(PageQuery pageQuery, Boolean active, String q);

    Optional<UnitRecord> findById(UUID id);

    Optional<UnitRecord> findByCode(String code);

    boolean existsByCode(String code);

    UnitRecord insert(UUID id, String code, String name, Instant now);

    UnitRecord updateName(UUID id, String name, Instant now);

    UnitRecord updateActive(UUID id, boolean active, Instant now);
}
