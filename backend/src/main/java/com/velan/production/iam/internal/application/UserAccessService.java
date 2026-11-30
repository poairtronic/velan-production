package com.velan.production.iam.internal.application;

import com.velan.production.iam.api.domain.ModuleAccessState;
import com.velan.production.iam.api.domain.ModuleTargetState;
import com.velan.production.iam.api.domain.PermissionSource;
import com.velan.production.iam.api.UserAccessResponse;
import com.velan.production.iam.api.UserPermissionsResponse;
import com.velan.production.iam.internal.domain.PermissionEffect;
import com.velan.production.iam.internal.domain.RoleRecord;
import com.velan.production.iam.internal.domain.RoleRepository;
import com.velan.production.iam.internal.domain.UserAccessRepository;
import com.velan.production.iam.internal.domain.UserDetailRecord;
import com.velan.production.iam.internal.domain.UserOverrideRecord;
import com.velan.production.iam.internal.domain.UserRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionCatalog;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.domain.AppModule;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserAccessService {

    private static final String ENTITY_TYPE = "USER";
    private static final Set<String> PROTECTED_ADMIN_PERMISSIONS = Set.of(
            "USER_LIFECYCLE_MANAGE",
            "ROLE_PERMISSION_MANAGE");

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final UserAccessRepository userAccessRepository;
    private final PermissionService permissionService;
    private final AuditService auditService;
    private final Clock utcClock;

    public UserAccessService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            UserAccessRepository userAccessRepository,
            PermissionService permissionService,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.userAccessRepository = userAccessRepository;
        this.permissionService = permissionService;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public UserAccessResponse getUserAccess(UUID userId) {
        UserDetailRecord user = requireUser(userId);
        List<String> rolePermissions = loadRolePermissions(user.role());
        Map<String, UserOverrideRecord> overrides = userAccessRepository.findOverridesByUserId(userId).stream()
                .collect(Collectors.toMap(UserOverrideRecord::permission, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        return buildAccessResponse(userId, user.role(), Set.copyOf(rolePermissions), overrides);
    }

    @Transactional(readOnly = true)
    public UserPermissionsResponse getEffectivePermissions(UUID userId) {
        UserDetailRecord user = requireUser(userId);
        List<String> rolePermissions = loadRolePermissions(user.role());
        List<UserPermissionsResponse.OverrideItem> overrides = userAccessRepository.findOverridesByUserId(userId).stream()
                .map(o -> new UserPermissionsResponse.OverrideItem(
                        o.permission(), o.effect().name(), o.reason(), o.grantedBy(), o.grantedAt()))
                .toList();
        Set<String> effective = permissionService.effectivePermissions(userId);
        return new UserPermissionsResponse(userId, user.role(), rolePermissions, overrides, effective);
    }

    @Transactional
    public UserAccessResponse updateModuleAccess(
            UUID userId,
            String moduleCode,
            ModuleTargetState targetState,
            String rawReason,
            AuthenticatedUser actor) {
        AppModule module = PermissionCatalog.findModule(moduleCode)
                .orElseThrow(() -> new NotFoundException("Unknown module: " + moduleCode));
        UserDetailRecord user = requireUser(userId);
        enforceSelfEditGuard(userId, actor);
        String reason = rawReason.trim();

        List<PermissionCatalog.PermissionDefinition> defs = PermissionCatalog.permissionsForModule(module);
        List<String> modulePerms = defs.stream().map(PermissionCatalog.PermissionDefinition::code).toList();

        if (targetState == ModuleTargetState.DENY && module == AppModule.ADMIN_GOVERNANCE) {
            enforceAdminDenyProtections(userId, user, actor, "module ADMIN_GOVERNANCE");
        }

        Map<String, UserOverrideRecord> existingOverrides = userAccessRepository.findOverridesByUserId(userId).stream()
                .collect(Collectors.toMap(UserOverrideRecord::permission, Function.identity()));
        ModuleAccessState oldState = computeModuleState(defs, existingOverrides);

        Instant now = Instant.now(utcClock);
        UUID actorId = actor == null ? null : actor.userId();
        if (targetState == ModuleTargetState.ROLE_DEFAULT) {
            userAccessRepository.deleteOverrides(userId, modulePerms);
        } else {
            PermissionEffect effect = targetState == ModuleTargetState.ALLOW
                    ? PermissionEffect.ALLOW
                    : PermissionEffect.DENY;
            userAccessRepository.upsertOverrides(userId, modulePerms, effect, reason, actorId, now);
        }

        Map<String, Object> oldValue = new LinkedHashMap<>();
        oldValue.put("module", module.name());
        oldValue.put("state", oldState.name());
        oldValue.put("affectedPermissions", modulePerms);

        Map<String, Object> newValue = new LinkedHashMap<>();
        newValue.put("module", module.name());
        newValue.put("state", targetState.name());
        newValue.put("affectedPermissions", modulePerms);

        auditService.record(AuditEvent.of(
                AuditAction.PERMISSION_OVERRIDE,
                ENTITY_TYPE,
                userId.toString(),
                null,
                oldValue,
                newValue,
                reason));

        return getUserAccess(userId);
    }

    @Transactional
    public UserAccessResponse upsertPermissionOverride(
            UUID userId,
            String permissionCode,
            PermissionEffect effect,
            String rawReason,
            AuthenticatedUser actor) {
        PermissionCatalog.PermissionDefinition def = PermissionCatalog.findPermission(permissionCode)
                .orElseThrow(() -> new NotFoundException("Unknown permission: " + permissionCode));
        UserDetailRecord user = requireUser(userId);
        enforceSelfEditGuard(userId, actor);
        String reason = rawReason.trim();

        if (effect == PermissionEffect.DENY && PROTECTED_ADMIN_PERMISSIONS.contains(def.code())) {
            enforceAdminDenyProtections(userId, user, actor, def.code());
        }

        Map<String, UserOverrideRecord> existingOverrides = userAccessRepository.findOverridesByUserId(userId).stream()
                .collect(Collectors.toMap(UserOverrideRecord::permission, Function.identity()));
        UserOverrideRecord prev = existingOverrides.get(def.code());

        Instant now = Instant.now(utcClock);
        UUID actorId = actor == null ? null : actor.userId();
        userAccessRepository.upsertOverrides(userId, List.of(def.code()), effect, reason, actorId, now);

        Map<String, Object> oldValue = new LinkedHashMap<>();
        oldValue.put("permission", def.code());
        oldValue.put("effect", prev == null ? "ROLE_DEFAULT" : prev.effect().name());

        Map<String, Object> newValue = new LinkedHashMap<>();
        newValue.put("permission", def.code());
        newValue.put("effect", effect.name());

        auditService.record(AuditEvent.of(
                AuditAction.PERMISSION_OVERRIDE,
                ENTITY_TYPE,
                userId.toString(),
                null,
                oldValue,
                newValue,
                reason));

        return getUserAccess(userId);
    }

    @Transactional
    public UserAccessResponse deletePermissionOverride(
            UUID userId,
            String permissionCode,
            String rawReason,
            AuthenticatedUser actor) {
        PermissionCatalog.PermissionDefinition def = PermissionCatalog.findPermission(permissionCode)
                .orElseThrow(() -> new NotFoundException("Unknown permission: " + permissionCode));
        requireUser(userId);
        enforceSelfEditGuard(userId, actor);
        String reason = rawReason.trim();

        Map<String, UserOverrideRecord> existingOverrides = userAccessRepository.findOverridesByUserId(userId).stream()
                .collect(Collectors.toMap(UserOverrideRecord::permission, Function.identity()));
        UserOverrideRecord prev = existingOverrides.get(def.code());
        if (prev == null) {
            throw new NotFoundException("Override not found for permission: " + def.code());
        }

        userAccessRepository.deleteOverrides(userId, List.of(def.code()));

        Map<String, Object> oldValue = new LinkedHashMap<>();
        oldValue.put("permission", def.code());
        oldValue.put("effect", prev.effect().name());

        Map<String, Object> newValue = new LinkedHashMap<>();
        newValue.put("permission", def.code());
        newValue.put("effect", "ROLE_DEFAULT");

        auditService.record(AuditEvent.of(
                AuditAction.PERMISSION_OVERRIDE,
                ENTITY_TYPE,
                userId.toString(),
                null,
                oldValue,
                newValue,
                reason));

        return getUserAccess(userId);
    }

    private UserDetailRecord requireUser(UUID userId) {
        return userRepository.findDetailById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    private List<String> loadRolePermissions(String roleName) {
        if (roleName == null) {
            return List.of();
        }
        return roleRepository.findRoleByName(roleName)
                .map(RoleRecord::id)
                .map(roleRepository::findPermissionsByRoleId)
                .orElse(List.of());
    }

    private static void enforceSelfEditGuard(UUID targetUserId, AuthenticatedUser actor) {
        if (actor != null && targetUserId.equals(actor.userId()) && !actor.roles().contains("ADMIN")) {
            throw new AccessDeniedException("Non-Admin users cannot modify their own access");
        }
    }

    private void enforceAdminDenyProtections(
            UUID targetUserId,
            UserDetailRecord targetUser,
            AuthenticatedUser actor,
            String targetDescription) {
        if (actor != null && targetUserId.equals(actor.userId())) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Cannot DENY " + targetDescription + " on your own Admin account");
        }
        if ("ADMIN".equals(targetUser.role()) && targetUser.active() && userRepository.countActiveAdmins() <= 1) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Cannot DENY " + targetDescription + " for the last active ADMIN");
        }
    }

    static UserAccessResponse buildAccessResponse(
            UUID userId,
            String role,
            Set<String> rolePerms,
            Map<String, UserOverrideRecord> overrides) {
        List<UserAccessResponse.ModuleAccessItem> modules = Arrays.stream(AppModule.values())
                .map(module -> {
                    List<PermissionCatalog.PermissionDefinition> defs = PermissionCatalog.permissionsForModule(module);
                    ModuleAccessState state = computeModuleState(defs, overrides);
                    List<UserAccessResponse.PermissionAccessItem> perms = defs.stream()
                            .map(def -> {
                                UserOverrideRecord ov = overrides.get(def.code());
                                boolean effective;
                                PermissionSource source;
                                if (ov != null && ov.effect() == PermissionEffect.DENY) {
                                    effective = false;
                                    source = PermissionSource.OVERRIDE_DENY;
                                } else if (ov != null && ov.effect() == PermissionEffect.ALLOW) {
                                    effective = true;
                                    source = PermissionSource.OVERRIDE_ALLOW;
                                } else if (rolePerms.contains(def.code())) {
                                    effective = true;
                                    source = PermissionSource.ROLE;
                                } else {
                                    effective = false;
                                    source = PermissionSource.NONE;
                                }
                                return new UserAccessResponse.PermissionAccessItem(
                                        def.code(),
                                        def.description(),
                                        effective,
                                        source,
                                        ov == null ? null : ov.reason(),
                                        ov == null ? null : ov.grantedBy(),
                                        ov == null ? null : ov.grantedAt());
                            })
                            .toList();
                    return new UserAccessResponse.ModuleAccessItem(
                            module.name(),
                            module.displayName(),
                            module.description(),
                            state,
                            perms);
                })
                .toList();
        return new UserAccessResponse(userId, role, modules);
    }

    static ModuleAccessState computeModuleState(
            List<PermissionCatalog.PermissionDefinition> defs,
            Map<String, UserOverrideRecord> overrides) {
        if (defs.isEmpty()) {
            return ModuleAccessState.ROLE_DEFAULT;
        }
        int allowCount = 0;
        int denyCount = 0;
        for (PermissionCatalog.PermissionDefinition def : defs) {
            UserOverrideRecord ov = overrides.get(def.code());
            if (ov != null) {
                if (ov.effect() == PermissionEffect.ALLOW) {
                    allowCount++;
                } else {
                    denyCount++;
                }
            }
        }
        if (allowCount == 0 && denyCount == 0) {
            return ModuleAccessState.ROLE_DEFAULT;
        }
        if (allowCount == defs.size()) {
            return ModuleAccessState.ALLOW;
        }
        if (denyCount == defs.size()) {
            return ModuleAccessState.DENY;
        }
        return ModuleAccessState.MIXED;
    }
}
