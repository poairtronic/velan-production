package com.velan.production.iam.internal.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AuthRepository {

    Optional<AuthUserRecord> findByNormalizedLogin(String normalizedLogin);

    Optional<AuthUserRecord> findById(UUID userId);

    void resetLockout(UUID userId, Instant now);

    default void updateLastLogin(UUID userId, Instant now) {
    }

    FailedAttemptResult recordFailedAttempt(UUID userId, int maxAttempts, Instant lockUntil, Instant now);

    List<String> findRoleNames(UUID userId);

    void insertRefreshToken(
            UUID id,
            UUID userId,
            String tokenHash,
            UUID familyId,
            Instant issuedAt,
            Instant expiresAt);

    Optional<RefreshTokenRecord> findRefreshTokenForUpdate(String tokenHash);

    void markRefreshTokenReplaced(UUID tokenId, Instant revokedAt, UUID replacedBy);

    int revokeFamily(UUID familyId, Instant revokedAt);

    int revokeAllUserTokens(UUID userId, Instant revokedAt);

    Optional<Instant> findFamilyStart(UUID familyId);

    int deleteExpiredRefreshTokens(Instant cutoff);

    void updatePasswordAndResetSecurityState(UUID userId, String newPasswordHash, Instant now);

    record AuthUserRecord(
            UUID id,
            String name,
            String login,
            String passwordHash,
            String employeeId,
            boolean active,
            int failedLoginCount,
            Instant lockedUntil,
            boolean mustChangePassword) {
    }

    record FailedAttemptResult(int failedLoginCount, Instant lockedUntil) {
    }

    record RefreshTokenRecord(
            UUID id,
            UUID userId,
            String tokenHash,
            UUID familyId,
            Instant issuedAt,
            Instant expiresAt,
            Instant revokedAt,
            UUID replacedBy) {
    }
}
