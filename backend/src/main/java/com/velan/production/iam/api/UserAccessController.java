package com.velan.production.iam.api;

import com.velan.production.iam.internal.application.UserAccessService;
import com.velan.production.shared.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1/users/{id}")
public class UserAccessController {

    private final UserAccessService userAccessService;

    public UserAccessController(UserAccessService userAccessService) {
        this.userAccessService = userAccessService;
    }

    @GetMapping("/access")
    @PreAuthorize("@permissions.has('ROLE_PERMISSION_MANAGE')")
    public UserAccessResponse getUserAccess(@PathVariable UUID id) {
        return userAccessService.getUserAccess(id);
    }

    @GetMapping("/permissions")
    @PreAuthorize("@permissions.has('ROLE_PERMISSION_MANAGE')")
    public UserPermissionsResponse getEffectivePermissions(@PathVariable UUID id) {
        return userAccessService.getEffectivePermissions(id);
    }

    @PutMapping("/access/modules/{module}")
    @PreAuthorize("@permissions.has('ROLE_PERMISSION_MANAGE')")
    public UserAccessResponse updateModuleAccess(
            @PathVariable UUID id,
            @PathVariable String module,
            @AuthenticationPrincipal AuthenticatedUser actor,
            @Valid @RequestBody ModuleAccessUpdateRequest request) {
        return userAccessService.updateModuleAccess(id, module, request.state(), request.reason(), actor);
    }

    @PutMapping("/access/permissions/{permission}")
    @PreAuthorize("@permissions.has('ROLE_PERMISSION_MANAGE')")
    public UserAccessResponse upsertPermissionOverride(
            @PathVariable UUID id,
            @PathVariable String permission,
            @AuthenticationPrincipal AuthenticatedUser actor,
            @Valid @RequestBody PermissionOverrideRequest request) {
        return userAccessService.upsertPermissionOverride(id, permission, request.effect(), request.reason(), actor);
    }

    @DeleteMapping("/access/permissions/{permission}")
    @PreAuthorize("@permissions.has('ROLE_PERMISSION_MANAGE')")
    public UserAccessResponse deletePermissionOverride(
            @PathVariable UUID id,
            @PathVariable String permission,
            @AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam @NotBlank(message = "Reason is required") @Size(max = 255) String reason) {
        return userAccessService.deletePermissionOverride(id, permission, reason, actor);
    }

    @GetMapping("/access/pages")
    @PreAuthorize("@permissions.has('ROLE_PERMISSION_MANAGE')")
    public UserPageAccessResponse getPageAccess(@PathVariable UUID id) {
        return userAccessService.getPageAccess(id);
    }

    @PutMapping("/access/pages")
    @PreAuthorize("@permissions.has('ROLE_PERMISSION_MANAGE')")
    public UserPageAccessResponse updatePageAccess(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser actor,
            @Valid @RequestBody UpdateUserPageAccessRequest request) {
        return userAccessService.updatePageAccess(id, request, actor);
    }
}
