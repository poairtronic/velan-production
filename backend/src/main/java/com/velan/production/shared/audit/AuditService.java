package com.velan.production.shared.audit;

import com.velan.production.shared.error.CorrelationIdFilter;
import com.velan.production.shared.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.ObjectMapper;

/**
 * Append-only audit logging service writing to audit_logs.
 */
@Service
public class AuditService {

    public static final UUID SYSTEM_ACTOR_ID = UUID.fromString("00000000-0000-0000-0000-000000000000");
    public static final String ATTR_EXPLICIT_AUDIT_RECORDED = "velan.audit.explicitRecorded";
    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuditLogRepository repository;
    private final AuditProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock utcClock;

    public AuditService(
            AuditLogRepository repository,
            AuditProperties properties,
            ObjectMapper objectMapper,
            ObjectProvider<Clock> utcClockProvider) {
        this.repository = repository;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    public static AuditService forJdbc(
            org.springframework.jdbc.core.JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper) {
        ObjectProvider<org.springframework.jdbc.core.JdbcTemplate> jdbcProvider = new ObjectProvider<>() {
            @Override public org.springframework.jdbc.core.JdbcTemplate getObject() {
                if (jdbcTemplate == null) {
                    throw new IllegalStateException("JdbcTemplate is not available");
                }
                return jdbcTemplate;
            }
            @Override public org.springframework.jdbc.core.JdbcTemplate getIfAvailable() { return jdbcTemplate; }
            @Override public org.springframework.jdbc.core.JdbcTemplate getIfUnique() { return jdbcTemplate; }
        };
        return new AuditService(
                new AuditLogRepository(jdbcProvider),
                new AuditProperties(List.of("password", "secret")),
                objectMapper,
                new ObjectProvider<>() {
                    @Override public Clock getObject() { return Clock.systemUTC(); }
                    @Override public Clock getIfAvailable() { return Clock.systemUTC(); }
                    @Override public Clock getIfUnique() { return Clock.systemUTC(); }
                });
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void record(AuditEvent event) {
        doInsert(event, null, null);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void record(AuditEvent event, UUID actorId, String actorRole) {
        doInsert(event, actorId, actorRole);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void recordBatch(List<AuditEvent> events, UUID actorId, String actorRole) {
        if (events == null || events.isEmpty()) {
            return;
        }
        ActorInfo actor = actorId != null
                ? new ActorInfo(actorId, actorRole)
                : resolveActor();
        String requestId = MDC.get(CorrelationIdFilter.MDC_KEY);
        String ip = resolveClientIp();
        Instant now = Instant.now(utcClock);
        List<AuditLogRepository.AuditLogRow> rows = new java.util.ArrayList<>(events.size());
        for (AuditEvent event : events) {
            rows.add(new AuditLogRepository.AuditLogRow(
                    UUID.randomUUID(),
                    event.scId(),
                    requestId,
                    actor.actorId(),
                    actor.actorRole(),
                    event.action().name(),
                    event.entityType(),
                    event.entityId(),
                    buildDetailsJson(event, ip),
                    now));
        }
        repository.insertBatch(rows);
        markExplicitAuditRecorded();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependent(AuditEvent event) {
        recordIndependent(event, null, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependent(AuditEvent event, UUID actorId, String actorRole) {
        try {
            doInsert(event, actorId, actorRole);
        } catch (Exception ex) {
            log.error("Independent audit insert failed for action={} entityType={} entityId={}",
                    event.action(), event.entityType(), event.entityId(), ex);
        }
    }

    private void doInsert(AuditEvent event, UUID explicitActorId, String explicitActorRole) {
        ActorInfo actor = explicitActorId != null
                ? new ActorInfo(explicitActorId, explicitActorRole)
                : resolveActor();
        String detailsJson = buildDetailsJson(event, resolveClientIp());
        repository.insert(
                UUID.randomUUID(),
                event.scId(),
                MDC.get(CorrelationIdFilter.MDC_KEY),
                actor.actorId(),
                actor.actorRole(),
                event.action().name(),
                event.entityType(),
                event.entityId(),
                detailsJson,
                Instant.now(utcClock));
        markExplicitAuditRecorded();
    }

    private static void markExplicitAuditRecorded() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            attrs.getRequest().setAttribute(ATTR_EXPLICIT_AUDIT_RECORDED, Boolean.TRUE);
        }
    }

    private String buildDetailsJson(AuditEvent event, String ip) {
        Map<String, Object> details = new LinkedHashMap<>();
        if (event.oldValue() != null) {
            details.put("oldValue", AuditRedactor.redact(event.oldValue(), properties.redactKeys()));
        }
        if (event.newValue() != null) {
            details.put("newValue", AuditRedactor.redact(event.newValue(), properties.redactKeys()));
        }
        if (event.reason() != null && !event.reason().isBlank()) {
            details.put("reason", event.reason());
        }
        if (ip != null) {
            details.put("ipAddress", ip);
        }
        return details.isEmpty() ? null : objectMapper.writeValueAsString(details);
    }

    private static ActorInfo resolveActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            String role = user.roles().isEmpty() ? null : user.roles().getFirst();
            return new ActorInfo(user.userId(), role);
        }
        return new ActorInfo(SYSTEM_ACTOR_ID, "SYSTEM");
    }

    private static String resolveClientIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest req = attrs.getRequest();
            String forwarded = req.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",")[0].trim();
            }
            return req.getRemoteAddr();
        }
        return null;
    }

    private record ActorInfo(UUID actorId, String actorRole) {
    }
}
