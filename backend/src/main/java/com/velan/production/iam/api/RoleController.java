package com.velan.production.iam.api;

import com.velan.production.iam.internal.application.RoleCatalogService;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class RoleController {

    private final RoleCatalogService roleCatalogService;

    public RoleController(RoleCatalogService roleCatalogService) {
        this.roleCatalogService = roleCatalogService;
    }

    @GetMapping("/roles")
    @PreAuthorize("@permissions.has('ROLE_PERMISSION_MANAGE')")
    public List<RoleSummaryResponse> listRoles() {
        return roleCatalogService.listRoles();
    }

    @GetMapping("/roles/{roleName}")
    @PreAuthorize("@permissions.has('ROLE_PERMISSION_MANAGE')")
    public RoleDetailResponse getRole(@PathVariable String roleName) {
        return roleCatalogService.getRole(roleName);
    }

    @GetMapping("/permissions/catalog")
    @PreAuthorize("@permissions.has('ROLE_PERMISSION_MANAGE')")
    public List<ModuleCatalogResponse> getPermissionCatalog() {
        return roleCatalogService.getPermissionCatalog();
    }
}
