package com.velan.production.iam.internal.application;

import com.velan.production.iam.api.CreateUserRequest;
import com.velan.production.iam.api.DepartmentResponse;
import com.velan.production.iam.api.PasswordResetResponse;
import com.velan.production.iam.api.SectionResponse;
import com.velan.production.iam.api.UpdateUserRequest;
import com.velan.production.iam.api.UserCreatedResponse;
import com.velan.production.iam.api.UserDetailResponse;
import com.velan.production.iam.api.UserDirectoryStatsResponse;
import com.velan.production.iam.api.UserSummaryResponse;
import com.velan.production.iam.internal.domain.AuthRepository;
import com.velan.production.iam.internal.domain.DepartmentRecord;
import com.velan.production.iam.internal.domain.DepartmentRepository;
import com.velan.production.iam.internal.domain.SectionRecord;
import com.velan.production.iam.internal.domain.SectionRepository;
import com.velan.production.iam.internal.domain.UserAccessRepository;
import com.velan.production.iam.internal.domain.UserDetailRecord;
import com.velan.production.iam.internal.domain.UserOverrideRecord;
import com.velan.production.iam.internal.domain.UserPageAccessRecord;
import com.velan.production.iam.internal.domain.UserPageAccessRepository;
import com.velan.production.iam.internal.domain.UserRepository;
import com.velan.production.iam.internal.domain.UserSummaryRecord;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.PasswordPolicy;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserManagementService {

    private static final String ENTITY_TYPE = "USER";
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("name", "login", "employeeId", "createdAt", "lastLoginAt");
    private static final Set<String> SECTION_ROLES = Set.of("OPERATOR", "QC");
    private static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghijkmnopqrstuvwxyz";
    private static final String DIGITS = "23456789";
    private static final String SYMBOLS = "!@#$%&*";
    private static final String ALL_PASSWORD_CHARS = UPPER + LOWER + DIGITS + SYMBOLS;
    private static final int TEMP_PASSWORD_LENGTH = 16;

    private final UserRepository userRepository;
    private final DepartmentRepository departmentRepository;
    private final SectionRepository sectionRepository;
    private final AuthRepository authRepository;
    private final UserAccessRepository userAccessRepository;
    private final UserPageAccessRepository userPageAccessRepository;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final Clock utcClock;
    private final SecureRandom secureRandom = new SecureRandom();

    public UserManagementService(
            UserRepository userRepository,
            DepartmentRepository departmentRepository,
            SectionRepository sectionRepository,
            AuthRepository authRepository,
            UserAccessRepository userAccessRepository,
            PasswordPolicy passwordPolicy,
            PasswordEncoder passwordEncoder,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this(
                userRepository,
                departmentRepository,
                sectionRepository,
                authRepository,
                userAccessRepository,
                null,
                passwordPolicy,
                passwordEncoder,
                auditService,
                utcClockProvider);
    }

    @Autowired
    public UserManagementService(
            UserRepository userRepository,
            DepartmentRepository departmentRepository,
            SectionRepository sectionRepository,
            AuthRepository authRepository,
            UserAccessRepository userAccessRepository,
            ObjectProvider<UserPageAccessRepository> userPageAccessRepositoryProvider,
            PasswordPolicy passwordPolicy,
            PasswordEncoder passwordEncoder,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this.userRepository = userRepository;
        this.departmentRepository = departmentRepository;
        this.sectionRepository = sectionRepository;
        this.authRepository = authRepository;
        this.userAccessRepository = userAccessRepository;
        this.userPageAccessRepository = userPageAccessRepositoryProvider == null
                ? null
                : userPageAccessRepositoryProvider.getIfAvailable();
        this.passwordPolicy = passwordPolicy;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public UserDirectoryStatsResponse getDirectoryStats() {
        UserRepository.DirectoryStats stats = userRepository.countDirectoryStats(Instant.now(utcClock));
        if (stats == null) {
            return new UserDirectoryStatsResponse(0L, 0L, 0L, 0L);
        }
        return new UserDirectoryStatsResponse(stats.total(), stats.active(), stats.inactive(), stats.locked());
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<UserSummaryResponse> list(
            Integer page,
            Integer size,
            String sort,
            String q,
            UUID departmentId,
            UUID sectionId,
            String role,
            Boolean active) {
        PageQuery pageQuery = buildPageQuery(page, size, sort);
        PageQuery.PageResult<UserSummaryRecord> result = userRepository.findPage(
                pageQuery, q, departmentId, sectionId, role, active);
        return new PageQuery.PageResult<>(
                result.items().stream().map(UserManagementService::toSummaryResponse).toList(),
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages());
    }

    @Transactional(readOnly = true)
    public UserDetailResponse getById(UUID id) {
        UserDetailRecord detail = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        return toDetailResponse(detail);
    }

    @Transactional
    public UserCreatedResponse create(CreateUserRequest request, UUID actorId) {
        String name = normalizeRequired(request.name());
        String employeeId = normalizeRequired(request.employeeId());
        String login = normalizeRequired(request.login());
        String normalizedLogin = login.toLowerCase(Locale.ROOT);
        String phone = normalizeOptional(request.phone());
        String email = normalizeOptional(request.email());
        String role = normalizeRequired(request.role()).toUpperCase(Locale.ROOT);

        if (userRepository.existsByNormalizedLogin(normalizedLogin)) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Login already exists");
        }
        if (userRepository.existsByEmployeeId(employeeId, null)) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Employee ID already exists");
        }

        requireActiveDepartment(request.departmentId());
        UUID roleId = userRepository.findRoleIdByName(role)
                .orElseThrow(() -> new ValidationException("Unknown role: " + role));

        List<UUID> sectionIds = validateAndDeduplicateSections(role, request.sectionIds());
        String temporaryPassword = generateTemporaryPassword(login, employeeId);
        String passwordHash = passwordEncoder.encode(temporaryPassword);

        Instant now = Instant.now(utcClock);
        UUID userId = UUID.randomUUID();
        try {
            userRepository.insertUser(
                    userId, name, login, passwordHash, employeeId,
                    request.departmentId(), phone, email, now);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Login or Employee ID already exists");
        }
        userRepository.replaceUserRole(userId, roleId, actorId, now);
        if (!sectionIds.isEmpty()) {
            userRepository.replaceUserSections(userId, sectionIds, now);
        }

        UserDetailRecord created = userRepository.findDetailById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        AuditDiff.DiffResult diff = AuditDiff.of(null, auditProfileState(created));
        auditService.record(AuditEvent.of(
                AuditAction.CREATE,
                ENTITY_TYPE,
                userId.toString(),
                null,
                diff.oldValue(),
                diff.newValue(),
                null));
        return new UserCreatedResponse(toDetailResponse(created), temporaryPassword);
    }

    @Transactional
    public UserDetailResponse update(UUID id, UpdateUserRequest request) {
        UserDetailRecord existing = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));

        if (request.login() != null && !request.login().trim().equals(existing.login())) {
            throw new ValidationException("Login cannot be changed after creation");
        }

        String name = normalizeRequired(request.name());
        String employeeId = normalizeRequired(request.employeeId());
        String phone = normalizeOptional(request.phone());
        String email = normalizeOptional(request.email());

        if (userRepository.existsByEmployeeId(employeeId, id)) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Employee ID already exists");
        }
        requireActiveDepartment(request.departmentId());

        Instant now = Instant.now(utcClock);
        try {
            userRepository.updateUserProfile(id, name, employeeId, request.departmentId(), phone, email, now);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Employee ID already exists");
        }

        UserDetailRecord updated = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        AuditDiff.DiffResult diff = AuditDiff.of(auditProfileState(existing), auditProfileState(updated));
        if (!diff.newValue().isEmpty()) {
            auditService.record(AuditEvent.of(
                    AuditAction.UPDATE,
                    ENTITY_TYPE,
                    id.toString(),
                    null,
                    diff.oldValue(),
                    diff.newValue(),
                    null));
        }
        return toDetailResponse(updated);
    }

    @Transactional
    public UserDetailResponse updateStatus(UUID id, boolean active, String reason, UUID actorId) {
        UserDetailRecord existing = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        if (existing.active() == active) {
            return toDetailResponse(existing);
        }
        if (!active) {
            if (id.equals(actorId)) {
                throw new ConflictException(ErrorCode.ERR_CONFLICT, "Cannot deactivate your own account");
            }
            if ("ADMIN".equals(existing.role()) && userRepository.countActiveAdmins() <= 1) {
                throw new ConflictException(ErrorCode.ERR_CONFLICT, "Cannot deactivate the last active ADMIN");
            }
        }

        Instant now = Instant.now(utcClock);
        userRepository.updateActive(id, active, now);
        if (!active) {
            authRepository.revokeAllUserTokens(id, now);
        }

        UserDetailRecord updated = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        AuditDiff.DiffResult diff = AuditDiff.of(
                Map.of("active", existing.active()),
                Map.of("active", updated.active()));
        auditService.record(AuditEvent.of(
                AuditAction.STATUS_CHANGE,
                ENTITY_TYPE,
                id.toString(),
                null,
                diff.oldValue(),
                diff.newValue(),
                reason));
        return toDetailResponse(updated);
    }

    @Transactional
    public void softDelete(UUID id, String reason, UUID actorId) {
        UserDetailRecord existing = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        if (id.equals(actorId)) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Cannot delete your own account");
        }
        if ("ADMIN".equals(existing.role()) && existing.active() && userRepository.countActiveAdmins() <= 1) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Cannot delete the last active ADMIN");
        }

        Instant now = Instant.now(utcClock);
        userRepository.softDelete(id, actorId, now);
        authRepository.revokeAllUserTokens(id, now);

        Map<String, Object> oldState = auditProfileState(existing);
        oldState.put("deleted", false);
        Map<String, Object> newState = new LinkedHashMap<>();
        newState.put("active", false);
        newState.put("deleted", true);
        newState.put("deletedAt", now.toString());

        auditService.record(AuditEvent.of(
                AuditAction.DELETE,
                ENTITY_TYPE,
                id.toString(),
                null,
                oldState,
                newState,
                normalizeOptional(reason)));
    }

    @Transactional
    public PasswordResetResponse resetPassword(UUID id, String reason, UUID actorId) {
        UserDetailRecord existing = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        if (id.equals(actorId)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Cannot reset your own password; use /api/v1/auth/change-password");
        }

        String temporaryPassword = generateTemporaryPassword(existing.login(), existing.employeeId());
        String passwordHash = passwordEncoder.encode(temporaryPassword);
        Instant now = Instant.now(utcClock);

        userRepository.resetPassword(id, passwordHash, now);
        authRepository.revokeAllUserTokens(id, now);

        auditService.record(AuditEvent.of(
                AuditAction.PASSWORD_CHANGE,
                ENTITY_TYPE,
                id.toString(),
                null,
                null,
                Map.of("adminReset", true, "mustChangePassword", true),
                reason));
        return new PasswordResetResponse(id, temporaryPassword);
    }

    @Transactional
    public UserDetailResponse unlock(UUID id, String reason) {
        UserDetailRecord existing = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));

        Instant now = Instant.now(utcClock);
        userRepository.clearLockout(id, now);

        UserDetailRecord updated = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("failedLoginCount", existing.failedLoginCount());
        before.put("lockedUntil", existing.lockedUntil() == null ? null : existing.lockedUntil().toString());
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("failedLoginCount", 0);
        after.put("lockedUntil", null);
        AuditDiff.DiffResult diff = AuditDiff.of(before, after);
        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                ENTITY_TYPE,
                id.toString(),
                null,
                diff.oldValue(),
                diff.newValue(),
                reason));
        return toDetailResponse(updated);
    }

    @Transactional
    public UserDetailResponse updateRole(UUID id, String rawRole, String reason, UUID actorId) {
        UserDetailRecord existing = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        String targetRole = normalizeRequired(rawRole).toUpperCase(Locale.ROOT);
        UUID roleId = userRepository.findRoleIdByName(targetRole)
                .orElseThrow(() -> new ValidationException("Unknown role: " + targetRole));

        if (targetRole.equals(existing.role())) {
            return toDetailResponse(existing);
        }
        if ("ADMIN".equals(existing.role())
                && !"ADMIN".equals(targetRole)
                && existing.active()
                && userRepository.countActiveAdmins() <= 1) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Cannot change role of the last active ADMIN");
        }

        Instant now = Instant.now(utcClock);
        userRepository.replaceUserRole(id, roleId, actorId, now);
        authRepository.revokeAllUserTokens(id, now);

        auditService.record(AuditEvent.of(
                AuditAction.REASSIGNMENT,
                ENTITY_TYPE,
                id.toString(),
                null,
                Map.of("role", existing.role() == null ? "" : existing.role()),
                Map.of("role", targetRole),
                reason));

        if (!SECTION_ROLES.contains(targetRole) && !existing.sections().isEmpty()) {
            List<String> oldSectionIds = existing.sections().stream().map(s -> s.id().toString()).toList();
            userRepository.replaceUserSections(id, List.of(), now);
            auditService.record(AuditEvent.of(
                    AuditAction.REASSIGNMENT,
                    ENTITY_TYPE,
                    id.toString(),
                    null,
                    Map.of("sectionIds", oldSectionIds),
                    Map.of("sectionIds", List.of()),
                    "Cleared sections on role change to " + targetRole));
        }

        List<UserOverrideRecord> existingOverrides = userAccessRepository.findOverridesByUserId(id);
        if (!existingOverrides.isEmpty()) {
            userAccessRepository.deleteAllOverrides(id);
            List<Map<String, Object>> clearedRows = existingOverrides.stream()
                    .map(o -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("permission", o.permission());
                        item.put("effect", o.effect().name());
                        item.put("reason", o.reason());
                        return item;
                    })
                    .toList();
            auditService.record(AuditEvent.of(
                    AuditAction.PERMISSION_OVERRIDE,
                    ENTITY_TYPE,
                    id.toString(),
                    null,
                    Map.of("clearedOverrides", clearedRows),
                    Map.of("clearedOverrides", List.of()),
                    "Cleared overrides on role change to " + targetRole));
        }

        if (userPageAccessRepository != null) {
            List<UserPageAccessRecord> existingPageOverrides = userPageAccessRepository.findByUserId(id);
            if (!existingPageOverrides.isEmpty()) {
                userPageAccessRepository.deleteAllByUserId(id);
                List<Map<String, Object>> clearedPages = existingPageOverrides.stream()
                        .map(p -> {
                            Map<String, Object> item = new LinkedHashMap<>();
                            item.put("pageKey", p.pageKey());
                            item.put("accessLevel", p.accessLevel().name());
                            item.put("reason", p.reason());
                            return item;
                        })
                        .toList();
                auditService.record(AuditEvent.of(
                        AuditAction.PERMISSION_OVERRIDE,
                        ENTITY_TYPE,
                        id.toString(),
                        null,
                        Map.of("clearedPageOverrides", clearedPages),
                        Map.of("clearedPageOverrides", List.of()),
                        "Cleared page access overrides on role change to " + targetRole));
            }
        }

        UserDetailRecord updated = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        return toDetailResponse(updated);
    }

    @Transactional
    public UserDetailResponse updateSections(UUID id, List<UUID> rawSectionIds, String reason) {
        UserDetailRecord existing = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        if (!SECTION_ROLES.contains(existing.role())) {
            throw new ValidationException("Sections can only be assigned to OPERATOR and QC users");
        }

        List<UUID> sectionIds = validateAndDeduplicateSections(existing.role(), rawSectionIds);
        Instant now = Instant.now(utcClock);
        userRepository.replaceUserSections(id, sectionIds, now);

        List<String> oldIds = existing.sections().stream().map(s -> s.id().toString()).toList();
        List<String> newIds = sectionIds.stream().map(uid -> uid.toString()).toList();
        auditService.record(AuditEvent.of(
                AuditAction.REASSIGNMENT,
                ENTITY_TYPE,
                id.toString(),
                null,
                Map.of("sectionIds", oldIds),
                Map.of("sectionIds", newIds),
                reason));

        UserDetailRecord updated = userRepository.findDetailById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        return toDetailResponse(updated);
    }

    private void requireActiveDepartment(UUID departmentId) {
        DepartmentRecord dept = departmentRepository.findById(departmentId)
                .orElseThrow(() -> new ValidationException("Department not found"));
        if (!dept.active()) {
            throw new ValidationException("Department is inactive");
        }
    }

    private List<UUID> validateAndDeduplicateSections(String role, List<UUID> rawSectionIds) {
        if (rawSectionIds == null || rawSectionIds.isEmpty()) {
            return List.of();
        }
        if (!SECTION_ROLES.contains(role)) {
            throw new ValidationException("Sections can only be assigned to OPERATOR and QC users");
        }
        Set<UUID> unique = new LinkedHashSet<>();
        for (UUID sectionId : rawSectionIds) {
            if (sectionId == null) {
                throw new ValidationException("Section ID must not be null");
            }
            if (unique.add(sectionId)) {
                SectionRecord section = sectionRepository.findById(sectionId)
                        .orElseThrow(() -> new ValidationException("Section not found: " + sectionId));
                if (!section.active()) {
                    throw new ValidationException("Section is inactive: " + section.code());
                }
            }
        }
        return List.copyOf(unique);
    }

    private String generateTemporaryPassword(String login, String employeeId) {
        for (int attempt = 0; attempt < 10; attempt++) {
            List<Character> chars = new ArrayList<>(TEMP_PASSWORD_LENGTH);
            chars.add(UPPER.charAt(secureRandom.nextInt(UPPER.length())));
            chars.add(LOWER.charAt(secureRandom.nextInt(LOWER.length())));
            chars.add(DIGITS.charAt(secureRandom.nextInt(DIGITS.length())));
            chars.add(SYMBOLS.charAt(secureRandom.nextInt(SYMBOLS.length())));
            for (int i = 4; i < TEMP_PASSWORD_LENGTH; i++) {
                chars.add(ALL_PASSWORD_CHARS.charAt(secureRandom.nextInt(ALL_PASSWORD_CHARS.length())));
            }
            Collections.shuffle(chars, secureRandom);
            StringBuilder sb = new StringBuilder(TEMP_PASSWORD_LENGTH);
            for (char c : chars) {
                sb.append(c);
            }
            String candidate = sb.toString();
            if (passwordPolicy.validate(candidate, login, employeeId, null).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to generate a compliant temporary password");
    }

    private static PageQuery buildPageQuery(Integer page, Integer size, String sort) {
        try {
            PageQuery pq = PageQuery.of(page, size, sort);
            pq.validateSort(ALLOWED_SORT_FIELDS);
            return pq;
        } catch (IllegalArgumentException ex) {
            throw new ValidationException(ex.getMessage());
        }
    }

    private static String normalizeRequired(String value) {
        return value == null ? "" : value.trim();
    }

    private static String normalizeOptional(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static Map<String, Object> auditProfileState(UserDetailRecord record) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("name", record.name());
        state.put("employeeId", record.employeeId());
        state.put("login", record.login());
        state.put("departmentId", record.department().id().toString());
        state.put("phone", record.phone());
        state.put("email", record.email());
        state.put("role", record.role());
        state.put("active", record.active());
        return state;
    }

    private static UserSummaryResponse toSummaryResponse(UserSummaryRecord record) {
        return new UserSummaryResponse(
                record.id(),
                record.name(),
                record.employeeId(),
                record.login(),
                record.email(),
                record.phone(),
                record.active(),
                record.mustChangePassword(),
                record.failedLoginCount(),
                record.lockedUntil(),
                record.lastLoginAt(),
                record.departmentId(),
                record.departmentCode(),
                record.departmentName(),
                record.role(),
                record.sectionIds(),
                record.createdAt(),
                record.updatedAt());
    }

    private static UserDetailResponse toDetailResponse(UserDetailRecord record) {
        DepartmentResponse dept = new DepartmentResponse(
                record.department().id(),
                record.department().code(),
                record.department().name(),
                record.department().active(),
                record.department().createdAt(),
                record.department().updatedAt());
        List<SectionResponse> sections = record.sections().stream()
                .map(s -> new SectionResponse(
                        s.id(), s.code(), s.name(), s.active(), s.createdAt(), s.updatedAt()))
                .toList();
        return new UserDetailResponse(
                record.id(),
                record.name(),
                record.employeeId(),
                record.login(),
                record.phone(),
                record.email(),
                record.active(),
                dept,
                record.role(),
                sections,
                record.mustChangePassword(),
                record.failedLoginCount(),
                record.lockedUntil(),
                record.lastLoginAt(),
                record.passwordChangedAt(),
                record.createdAt(),
                record.updatedAt());
    }
}
