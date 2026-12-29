package com.velan.production.iam.api;

import com.velan.production.iam.internal.application.UserManagementService;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserManagementService userManagementService;

    public UserController(UserManagementService userManagementService) {
        this.userManagementService = userManagementService;
    }

    @GetMapping
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public PageQuery.PageResult<UserSummaryResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) UUID departmentId,
            @RequestParam(required = false) UUID sectionId,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) Boolean active) {
        return userManagementService.list(page, size, sort, q, departmentId, sectionId, role, active);
    }

    @GetMapping("/stats")
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public UserDirectoryStatsResponse stats() {
        return userManagementService.getDirectoryStats();
    }

    @GetMapping("/{id}")
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public UserDetailResponse getById(@PathVariable UUID id) {
        return userManagementService.getById(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public UserCreatedResponse create(
            @AuthenticationPrincipal AuthenticatedUser actor,
            @Valid @RequestBody CreateUserRequest request) {
        UUID actorId = actor == null ? null : actor.userId();
        return userManagementService.create(request, actorId);
    }

    @PutMapping("/{id}")
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public UserDetailResponse update(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateUserRequest request) {
        return userManagementService.update(id, request);
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public UserDetailResponse updateStatus(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser actor,
            @Valid @RequestBody StatusUpdateRequest request) {
        UUID actorId = actor == null ? null : actor.userId();
        return userManagementService.updateStatus(id, Boolean.TRUE.equals(request.active()), request.reason(), actorId);
    }

    @PostMapping("/{id}/reset-password")
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public PasswordResetResponse resetPassword(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser actor,
            @RequestBody(required = false) @Valid ReasonRequest request) {
        UUID actorId = actor == null ? null : actor.userId();
        String reason = request == null ? null : request.reason();
        return userManagementService.resetPassword(id, reason, actorId);
    }

    @PostMapping("/{id}/unlock")
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public UserDetailResponse unlock(
            @PathVariable UUID id,
            @RequestBody(required = false) @Valid ReasonRequest request) {
        String reason = request == null ? null : request.reason();
        return userManagementService.unlock(id, reason);
    }

    @PutMapping("/{id}/role")
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public UserDetailResponse updateRole(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser actor,
            @Valid @RequestBody UpdateUserRoleRequest request) {
        UUID actorId = actor == null ? null : actor.userId();
        return userManagementService.updateRole(id, request.role(), request.reason(), actorId);
    }

    @PutMapping("/{id}/sections")
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public UserDetailResponse updateSections(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateUserSectionsRequest request) {
        return userManagementService.updateSections(id, request.sectionIds(), request.reason());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public void delete(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(required = false) String reason) {
        UUID actorId = actor == null ? null : actor.userId();
        userManagementService.softDelete(id, reason, actorId);
    }
}
