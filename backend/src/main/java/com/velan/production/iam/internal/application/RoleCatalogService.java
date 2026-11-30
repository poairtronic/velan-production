package com.velan.production.iam.internal.application;

import com.velan.production.iam.api.ModuleCatalogResponse;
import com.velan.production.iam.api.RoleDetailResponse;
import com.velan.production.iam.api.RoleSummaryResponse;
import com.velan.production.iam.internal.domain.RoleRecord;
import com.velan.production.iam.internal.domain.RoleRepository;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.security.PermissionCatalog;
import com.velan.production.shared.security.domain.AppModule;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoleCatalogService {

    private final RoleRepository roleRepository;

    public RoleCatalogService(RoleRepository roleRepository) {
        this.roleRepository = roleRepository;
    }

    @Transactional(readOnly = true)
    public List<RoleSummaryResponse> listRoles() {
        return roleRepository.findAllRoles().stream()
                .map(r -> new RoleSummaryResponse(r.id(), r.name(), r.description(), r.permissionCount(), r.createdAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public RoleDetailResponse getRole(String roleName) {
        String normalized = roleName == null ? "" : roleName.trim().toUpperCase(Locale.ROOT);
        RoleRecord role = roleRepository.findRoleByName(normalized)
                .orElseThrow(() -> new NotFoundException("Role not found: " + normalized));
        List<String> permissions = roleRepository.findPermissionsByRoleId(role.id());
        return new RoleDetailResponse(role.id(), role.name(), role.description(), permissions, role.createdAt());
    }

    public List<ModuleCatalogResponse> getPermissionCatalog() {
        return Arrays.stream(AppModule.values())
                .map(module -> new ModuleCatalogResponse(
                        module.name(),
                        module.displayName(),
                        module.description(),
                        PermissionCatalog.permissionsForModule(module).stream()
                                .map(p -> new ModuleCatalogResponse.PermissionItem(p.code(), p.description()))
                                .toList()))
                .toList();
    }
}
