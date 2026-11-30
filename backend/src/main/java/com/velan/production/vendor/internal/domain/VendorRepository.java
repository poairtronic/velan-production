package com.velan.production.vendor.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface VendorRepository {

    PageQuery.PageResult<VendorRecord> findPage(PageQuery pageQuery, Boolean active, String q);

    Optional<VendorRecord> findById(UUID id);

    boolean existsByCodeIgnoreCase(String code);

    VendorRecord insert(UUID id, String code, String name, Instant now);

    VendorRecord updateName(UUID id, String name, Instant now);

    VendorRecord updateActive(UUID id, boolean active, Instant now);
}
