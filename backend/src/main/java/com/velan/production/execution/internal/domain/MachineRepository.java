package com.velan.production.execution.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface MachineRepository {

    PageQuery.PageResult<MachineRecord> findPage(PageQuery pageQuery, Boolean active, UUID sectionId, String q);

    Optional<MachineRecord> findById(UUID id);

    boolean existsByCodeIgnoreCase(String code);

    /**
     * Returns {@code Optional.empty()} if the section does not exist, or {@code Optional.of(active)} if it exists.
     */
    Optional<Boolean> findSectionActive(UUID sectionId);

    MachineRecord insert(UUID id, String code, String name, UUID sectionId, Instant now);

    MachineRecord update(UUID id, String name, UUID sectionId, Instant now);

    MachineRecord updateActive(UUID id, boolean active, Instant now);
}
