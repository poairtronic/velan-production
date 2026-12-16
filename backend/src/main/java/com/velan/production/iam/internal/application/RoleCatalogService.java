package com.velan.production.iam.internal.application;

import com.velan.production.iam.api.ModuleCatalogResponse;
import com.velan.production.iam.api.RoleDetailResponse;
import com.velan.production.iam.api.RoleSummaryResponse;
import com.velan.production.iam.internal.domain.RoleRecord;
import com.velan.production.iam.internal.domain.RoleRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionCatalog;
import com.velan.production.shared.security.domain.AppModule;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoleCatalogService {

    private final RoleRepository roleRepository;
    private final AuditService auditService;

    public RoleCatalogService(RoleRepository roleRepository) {
        this(roleRepository, (AuditService) null);
    }

    public RoleCatalogService(RoleRepository roleRepository, AuditService auditService) {
        this.roleRepository = roleRepository;
        this.auditService = auditService;
    }

    @Autowired
    public RoleCatalogService(RoleRepository roleRepository, ObjectProvider<AuditService> auditServiceProvider) {
        this(roleRepository, auditServiceProvider != null ? auditServiceProvider.getIfAvailable() : null);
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

    @Transactional
    public RoleDetailResponse updateRolePermission(
            String roleName,
            String permissionCode,
            boolean granted,
            AuthenticatedUser actor) {
        String normalizedRole = roleName == null ? "" : roleName.trim().toUpperCase(Locale.ROOT);
        if ("ADMIN".equals(normalizedRole)) {
            throw new ValidationException("ADMIN role permissions cannot be modified");
        }
        RoleRecord role = roleRepository.findRoleByName(normalizedRole)
                .orElseThrow(() -> new NotFoundException("Role not found: " + normalizedRole));

        String normalizedPerm = permissionCode == null ? "" : permissionCode.trim().toUpperCase(Locale.ROOT);
        PermissionCatalog.findPermission(normalizedPerm)
                .orElseThrow(() -> new NotFoundException("Permission not found: " + normalizedPerm));

        List<String> current = roleRepository.findPermissionsByRoleId(role.id());
        boolean currentlyGranted = current.contains(normalizedPerm);
        if (currentlyGranted != granted) {
            if (granted) {
                roleRepository.grantPermission(role.id(), normalizedPerm);
            } else {
                roleRepository.revokePermission(role.id(), normalizedPerm);
            }
            if (auditService != null) {
                auditService.record(AuditEvent.of(
                        AuditAction.UPDATE,
                        "role_permissions",
                        role.id().toString(),
                        null,
                        Map.of("role", normalizedRole, "permission", normalizedPerm, "granted", currentlyGranted),
                        Map.of("role", normalizedRole, "permission", normalizedPerm, "granted", granted,
                                "actor", actor != null && actor.userId() != null ? actor.userId().toString() : "system"),
                        "Role permission updated"));
            }
        }
        List<String> updated = roleRepository.findPermissionsByRoleId(role.id());
        return new RoleDetailResponse(role.id(), role.name(), role.description(), updated, role.createdAt());
    }
}
