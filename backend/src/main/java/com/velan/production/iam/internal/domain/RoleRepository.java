package com.velan.production.iam.internal.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RoleRepository {

    List<RoleRecord> findAllRoles();

    Optional<RoleRecord> findRoleByName(String name);

    List<String> findPermissionsByRoleId(UUID roleId);

    void grantPermission(UUID roleId, String permission);

    void revokePermission(UUID roleId, String permission);
}
