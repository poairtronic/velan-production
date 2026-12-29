package com.velan.production.iam.internal.application;

import com.velan.production.iam.api.AuthTokenResponse;
import com.velan.production.iam.api.MeResponse;
import com.velan.production.iam.internal.domain.AuthRepository;
import com.velan.production.iam.internal.domain.AuthRepository.AuthUserRecord;
import com.velan.production.iam.internal.domain.AuthRepository.FailedAttemptResult;
import com.velan.production.iam.internal.domain.AuthRepository.RefreshTokenRecord;
import com.velan.production.iam.internal.domain.UserPageAccessRecord;
import com.velan.production.iam.internal.domain.UserPageAccessRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.ErrorResponse;
import com.velan.production.shared.error.UnauthorizedException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.JwtService;
import com.velan.production.shared.security.PageAccessCatalog;
import com.velan.production.shared.security.PasswordPolicy;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.security.SecurityProperties;
import com.velan.production.shared.security.domain.PageAccessLevel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Handles login authentication, refresh rotation with strict reuse detection,
 * logout revocation, self-service password change, and /me profile resolution
 * (P1, P2, P4, P5, P6, P7, P8, P9, P11, P12).
 */
@Service
public class AuthService {

    private static final Pattern LOGIN_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{3,64}$");
    private static final String OVER_72_DUMMY_CANDIDATE = "__velan_over_72_bytes_dummy_reject__";

    private final AuthRepository authRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final JwtService jwtService;
    private final SecurityProperties securityProperties;
    private final AuditService auditService;
    private final PermissionService permissionService;
    private final SectionScopeResolver sectionScopeResolver;
    private final UserPageAccessRepository userPageAccessRepository;
    private final Clock utcClock;
    private final String dummyHash;

    public AuthService(
            AuthRepository authRepository,
            PasswordEncoder passwordEncoder,
            PasswordPolicy passwordPolicy,
            JwtService jwtService,
            SecurityProperties securityProperties,
            AuditService auditService,
            ObjectProvider<PermissionService> permissionServiceProvider,
            ObjectProvider<SectionScopeResolver> sectionScopeResolverProvider,
            ObjectProvider<UserPageAccessRepository> userPageAccessRepositoryProvider,
            ObjectProvider<Clock> utcClockProvider) {
        this.authRepository = authRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.jwtService = jwtService;
        this.securityProperties = securityProperties;
        this.auditService = auditService;
        this.permissionService = permissionServiceProvider.getIfAvailable();
        this.sectionScopeResolver = sectionScopeResolverProvider.getIfAvailable();
        this.userPageAccessRepository = userPageAccessRepositoryProvider == null
                ? null
                : userPageAccessRepositoryProvider.getIfAvailable();
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
        this.dummyHash = passwordEncoder.encode("velan-dummy-timing-guard-" + UUID.randomUUID());
    }

    @Transactional
    public LoginResult login(String rawLogin, String rawPassword) {
        String normalizedLogin = rawLogin == null ? "" : rawLogin.trim().toLowerCase(Locale.ROOT);
        boolean validLoginFormat = LOGIN_PATTERN.matcher(normalizedLogin).matches();
        String auditLogin = validLoginFormat ? normalizedLogin : "[invalid-format]";

        AuthUserRecord user = validLoginFormat
                ? authRepository.findByNormalizedLogin(normalizedLogin).orElse(null)
                : null;

        boolean over72Bytes = isOver72Bytes(rawPassword);
        String candidate = over72Bytes ? OVER_72_DUMMY_CANDIDATE : rawPassword;
        String targetHash = (user == null || over72Bytes) ? dummyHash : user.passwordHash();
        boolean passwordMatches = passwordEncoder.matches(candidate, targetHash) && !over72Bytes;

        if (user == null) {
            auditFailure("UNKNOWN_USER", auditLogin, auditLogin);
            return new LoginResult.Failure();
        }

        Instant now = Instant.now(utcClock);
        if (!user.active()) {
            auditFailure("INACTIVE", user.id().toString(), auditLogin);
            return new LoginResult.Failure();
        }

        if (user.lockedUntil() != null) {
            if (user.lockedUntil().isAfter(now)) {
                auditFailure("LOCKED", user.id().toString(), auditLogin);
                return new LoginResult.Failure();
            }
            // Expired lock: reset before evaluating this attempt (P5).
            authRepository.resetLockout(user.id(), now);
        }

        if (!passwordMatches) {
            int maxAttempts = securityProperties.lockout().maxAttempts();
            Instant lockTarget = now.plus(securityProperties.lockout().duration());
            FailedAttemptResult updated = authRepository.recordFailedAttempt(user.id(), maxAttempts, lockTarget, now);
            auditFailure("BAD_PASSWORD", user.id().toString(), auditLogin);
            if (updated.failedLoginCount() == maxAttempts && updated.lockedUntil() != null) {
                Map<String, Object> lockoutDetails = new LinkedHashMap<>();
                lockoutDetails.put("login", auditLogin);
                lockoutDetails.put("failedLoginCount", updated.failedLoginCount());
                lockoutDetails.put("lockedUntil", updated.lockedUntil().toString());
                auditService.recordIndependent(AuditEvent.of(
                        AuditAction.LOCKOUT,
                        "USER",
                        user.id().toString(),
                        null,
                        null,
                        lockoutDetails,
                        "LOCKOUT"));
            }
            return new LoginResult.Failure();
        }

        if (user.failedLoginCount() > 0 || user.lockedUntil() != null) {
            authRepository.resetLockout(user.id(), now);
        }
        authRepository.updateLastLogin(user.id(), now);

        List<String> roles = authRepository.findRoleNames(user.id());
        AuthTokenResponse response = issueSession(user, roles, UUID.randomUUID(), UUID.randomUUID(), now, null);

        Map<String, Object> successDetails = new LinkedHashMap<>();
        successDetails.put("login", user.login());
        successDetails.put("roles", roles);
        successDetails.put("mustChangePassword", user.mustChangePassword());
        auditService.record(AuditEvent.of(
                AuditAction.LOGIN_SUCCESS,
                "USER",
                user.id().toString(),
                null,
                null,
                successDetails,
                "LOGIN_SUCCESS"));

        return new LoginResult.Success(response);
    }

    @Transactional
    public RefreshResult refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return new RefreshResult.Failure();
        }
        try {
            jwtService.validateRefreshToken(rawRefreshToken);
        } catch (JwtException ex) {
            return new RefreshResult.Failure();
        }

        Optional<RefreshTokenRecord> opt = authRepository.findRefreshTokenForUpdate(sha256Hex(rawRefreshToken));
        if (opt.isEmpty()) {
            return new RefreshResult.Failure();
        }

        RefreshTokenRecord row = opt.get();
        Instant now = Instant.now(utcClock);

        // Strict reuse detection (P7): any already-revoked or already-replaced token kills the whole family.
        if (row.revokedAt() != null || row.replacedBy() != null) {
            authRepository.revokeFamily(row.familyId(), now);
            List<String> roles = authRepository.findRoleNames(row.userId());
            String primaryRole = roles.isEmpty() ? null : roles.getFirst();
            auditService.recordIndependent(
                    AuditEvent.of(
                            AuditAction.TOKEN_REUSE_DETECTED,
                            "REFRESH_TOKEN_FAMILY",
                            row.familyId().toString(),
                            null,
                            null,
                            Map.of("familyId", row.familyId().toString()),
                            "TOKEN_REUSE_DETECTED"),
                    row.userId(),
                    primaryRole);
            return new RefreshResult.Failure();
        }

        Instant familyStart = authRepository.findFamilyStart(row.familyId()).orElse(row.issuedAt());
        Instant absoluteCap = familyStart.plus(securityProperties.jwt().refreshAbsoluteMax());
        if (!absoluteCap.isAfter(now)) {
            authRepository.revokeFamily(row.familyId(), now);
            return new RefreshResult.Failure();
        }

        if (!row.expiresAt().isAfter(now)) {
            return new RefreshResult.Failure();
        }

        Optional<AuthUserRecord> userOpt = authRepository.findById(row.userId());
        if (userOpt.isEmpty() || !userOpt.get().active()) {
            authRepository.revokeFamily(row.familyId(), now);
            return new RefreshResult.Failure();
        }

        AuthUserRecord user = userOpt.get();
        List<String> roles = authRepository.findRoleNames(user.id());
        UUID newTokenId = UUID.randomUUID();
        AuthTokenResponse response = issueSession(user, roles, row.familyId(), newTokenId, now, absoluteCap);
        authRepository.markRefreshTokenReplaced(row.id(), now, newTokenId);

        String primaryRole = roles.isEmpty() ? null : roles.getFirst();
        auditService.record(
                AuditEvent.of(
                        AuditAction.TOKEN_REFRESH,
                        "USER",
                        user.id().toString(),
                        null,
                        null,
                        Map.of("familyId", row.familyId().toString()),
                        "TOKEN_REFRESH"),
                user.id(),
                primaryRole);

        return new RefreshResult.Success(response);
    }

    @Transactional
    public void logout(String rawRefreshToken, boolean allSessions) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        try {
            jwtService.validateRefreshToken(rawRefreshToken);
        } catch (JwtException ex) {
            return;
        }

        Optional<RefreshTokenRecord> opt = authRepository.findRefreshTokenForUpdate(sha256Hex(rawRefreshToken));
        if (opt.isEmpty()) {
            return;
        }

        RefreshTokenRecord row = opt.get();
        Instant now = Instant.now(utcClock);
        if (row.revokedAt() != null || row.replacedBy() != null || !row.expiresAt().isAfter(now)) {
            return;
        }

        int revokedCount = allSessions
                ? authRepository.revokeAllUserTokens(row.userId(), now)
                : authRepository.revokeFamily(row.familyId(), now);

        if (revokedCount > 0) {
            List<String> roles = authRepository.findRoleNames(row.userId());
            String primaryRole = roles.isEmpty() ? null : roles.getFirst();
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("allSessions", allSessions);
            details.put("revokedCount", revokedCount);
            auditService.record(
                    AuditEvent.of(
                            AuditAction.LOGOUT,
                            "USER",
                            row.userId().toString(),
                            null,
                            null,
                            details,
                            "LOGOUT"),
                    row.userId(),
                    primaryRole);
        }
    }

    @Transactional
    public AuthTokenResponse changePassword(UUID userId, String currentPassword, String newPassword) {
        AuthUserRecord user = authRepository.findById(userId)
                .filter(u -> u.active())
                .orElseThrow(() -> new UnauthorizedException(ErrorCode.ERR_UNAUTHORIZED, "Authentication required"));

        if (isOver72Bytes(currentPassword) || !passwordEncoder.matches(currentPassword, user.passwordHash())) {
            throw new ValidationException(
                    ErrorCode.ERR_VALIDATION,
                    "Current password is incorrect",
                    List.of(new ErrorResponse.FieldErrorItem(
                            "currentPassword", "INVALID_CURRENT_PASSWORD", "Current password is incorrect")));
        }

        List<ErrorResponse.FieldErrorItem> policyViolations = passwordPolicy.validate(
                newPassword, user.login(), user.employeeId(), currentPassword);
        if (!policyViolations.isEmpty()) {
            List<ErrorResponse.FieldErrorItem> fieldErrors = policyViolations.stream()
                    .map(v -> new ErrorResponse.FieldErrorItem("newPassword", v.code(), v.message()))
                    .toList();
            throw new ValidationException(
                    ErrorCode.ERR_VALIDATION,
                    "Password does not meet policy requirements",
                    fieldErrors);
        }

        Instant now = Instant.now(utcClock);
        String newHash = passwordEncoder.encode(newPassword);
        authRepository.updatePasswordAndResetSecurityState(userId, newHash, now);
        int revokedCount = authRepository.revokeAllUserTokens(userId, now);

        List<String> roles = authRepository.findRoleNames(userId);
        AuthUserRecord updatedUser = new AuthUserRecord(
                user.id(),
                user.name(),
                user.login(),
                newHash,
                user.employeeId(),
                user.active(),
                0,
                null,
                false);
        AuthTokenResponse response = issueSession(updatedUser, roles, UUID.randomUUID(), UUID.randomUUID(), now, null);

        String primaryRole = roles.isEmpty() ? null : roles.getFirst();
        auditService.record(
                AuditEvent.of(
                        AuditAction.PASSWORD_CHANGE,
                        "USER",
                        userId.toString(),
                        null,
                        null,
                        Map.of("revokedCount", revokedCount),
                        "PASSWORD_CHANGE"),
                userId,
                primaryRole);

        return response;
    }

    @Transactional(readOnly = true)
    public MeResponse me(UUID userId) {
        AuthUserRecord user = authRepository.findById(userId)
                .filter(u -> u.active())
                .orElseThrow(() -> new UnauthorizedException(ErrorCode.ERR_UNAUTHORIZED, "Authentication required"));

        List<String> roles = authRepository.findRoleNames(userId);
        List<String> permissions = permissionService == null
                ? List.of()
                : List.copyOf(permissionService.effectivePermissions(userId));
        SectionScope sectionScope = sectionScopeResolver == null
                ? SectionScope.all()
                : sectionScopeResolver.resolve(userId, roles);
        Map<String, String> pageAccess = resolveEffectivePageAccess(userId, roles);

        return new MeResponse(
                new AuthTokenResponse.UserSummary(
                        user.id(),
                        user.employeeId(),
                        user.name(),
                        roles,
                        user.mustChangePassword()),
                permissions,
                sectionScope,
                pageAccess);
    }

    private Map<String, String> resolveEffectivePageAccess(UUID userId, List<String> roles) {
        boolean isAdmin = roles.stream().anyMatch(r -> "ADMIN".equalsIgnoreCase(r));
        String primaryRole = roles.isEmpty() ? null : roles.getFirst();
        Map<String, PageAccessLevel> overrides = new LinkedHashMap<>();
        if (!isAdmin && userPageAccessRepository != null) {
            for (UserPageAccessRecord rec : userPageAccessRepository.findByUserId(userId)) {
                overrides.put(rec.pageKey(), rec.accessLevel());
            }
        }
        Map<String, String> effective = new LinkedHashMap<>();
        for (PageAccessCatalog.PageDefinition def : PageAccessCatalog.ALL) {
            if (isAdmin || def.alwaysFullAccess()) {
                effective.put(def.key(), PageAccessLevel.FULL_ACCESS.name());
                continue;
            }
            PageAccessLevel ov = overrides.get(def.key());
            if (ov != null) {
                effective.put(def.key(), ov.name());
                continue;
            }
            // If user holds multiple roles, take the most permissive default across their roles.
            PageAccessLevel best = PageAccessLevel.DENY;
            for (String role : roles) {
                if (def.defaultLevelForRole(role) == PageAccessLevel.FULL_ACCESS) {
                    best = PageAccessLevel.FULL_ACCESS;
                    break;
                }
            }
            if (roles.isEmpty()) {
                best = def.defaultLevelForRole(primaryRole);
            }
            effective.put(def.key(), best.name());
        }
        return effective;
    }

    private AuthTokenResponse issueSession(
            AuthUserRecord user,
            List<String> roles,
            UUID familyId,
            UUID refreshTokenId,
            Instant now,
            Instant absoluteCap) {
        String accessToken = jwtService.issueAccessToken(user.id(), user.employeeId(), roles);
        String refreshToken = jwtService.issueRefreshToken(user.id(), user.employeeId(), roles);
        Instant slidingExpiry = now.plus(securityProperties.jwt().refreshTtl());
        Instant effectiveCap = absoluteCap != null
                ? absoluteCap
                : now.plus(securityProperties.jwt().refreshAbsoluteMax());
        Instant refreshExpiresAt = slidingExpiry.isBefore(effectiveCap) ? slidingExpiry : effectiveCap;
        authRepository.insertRefreshToken(
                refreshTokenId,
                user.id(),
                sha256Hex(refreshToken),
                familyId,
                now,
                refreshExpiresAt);

        long expiresInSeconds = securityProperties.jwt().accessTtl().toSeconds();
        Instant accessExpiresAt = now.plusSeconds(expiresInSeconds);
        return new AuthTokenResponse(
                accessToken,
                refreshToken,
                "Bearer",
                expiresInSeconds,
                accessExpiresAt,
                new AuthTokenResponse.UserSummary(
                        user.id(),
                        user.employeeId(),
                        user.name(),
                        roles,
                        user.mustChangePassword()));
    }

    private static boolean isOver72Bytes(String rawPassword) {
        return rawPassword == null
                || rawPassword.getBytes(StandardCharsets.UTF_8).length > PasswordPolicy.MAX_BYTES;
    }

    private void auditFailure(String reason, String entityId, String auditLogin) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("login", auditLogin);
        details.put("reason", reason);
        auditService.recordIndependent(AuditEvent.of(
                AuditAction.LOGIN_FAILURE,
                "USER",
                entityId,
                null,
                null,
                details,
                reason));
    }

    static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public sealed interface LoginResult permits LoginResult.Success, LoginResult.Failure {
        record Success(AuthTokenResponse response) implements LoginResult {
        }

        record Failure() implements LoginResult {
        }
    }

    public sealed interface RefreshResult permits RefreshResult.Success, RefreshResult.Failure {
        record Success(AuthTokenResponse response) implements RefreshResult {
        }

        record Failure() implements RefreshResult {
        }
    }
}
