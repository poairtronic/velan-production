package com.velan.production.shared.audit;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.ContentCachingRequestWrapper;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Fallback audit interceptor guaranteeing every successful mutating API request
 * (POST, PUT, PATCH, DELETE) is recorded in audit_logs when no explicit domain
 * audit event was already emitted during that request.
 */
@Component
public class HttpWriteAuditInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(HttpWriteAuditInterceptor.class);
    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> SKIPPED_PATHS = Set.of(
            "/api/v1/auth/login",
            "/api/v1/auth/refresh",
            "/api/v1/auth/logout",
            "/api/v1/admin/audit-logs/expired");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final int MAX_BODY_CAPTURE_BYTES = 16_384;

    private final AuditService auditService;
    private final AuditProperties auditProperties;
    private final ObjectMapper objectMapper;

    public HttpWriteAuditInterceptor(
            AuditService auditService,
            AuditProperties auditProperties,
            ObjectMapper objectMapper) {
        this.auditService = auditService;
        this.auditProperties = auditProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterCompletion(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler,
            Exception ex) {
        try {
            if (ex != null) {
                return;
            }
            String method = request.getMethod();
            if (method == null || !WRITE_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
                return;
            }
            int status = response.getStatus();
            if (status < 200 || status >= 400) {
                return;
            }
            String uri = request.getRequestURI();
            if (uri == null || !uri.startsWith("/api/") || SKIPPED_PATHS.contains(uri)) {
                return;
            }
            if (Boolean.TRUE.equals(request.getAttribute(AuditService.ATTR_EXPLICIT_AUDIT_RECORDED))) {
                return;
            }

            AuditAction action = inferAction(method, uri);
            EntityInfo entity = inferEntity(uri);
            String operation = handler instanceof HandlerMethod hm
                    ? hm.getBeanType().getSimpleName() + "." + hm.getMethod().getName()
                    : method + " " + uri;

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("httpMethod", method);
            payload.put("path", uri);
            payload.put("status", status);
            payload.put("operation", operation);

            String queryString = request.getQueryString();
            if (queryString != null && !queryString.isBlank()) {
                payload.put("query", queryString.length() > 500 ? queryString.substring(0, 500) : queryString);
            }

            Map<String, Object> requestBody = extractRedactedJsonBody(request);
            if (requestBody != null && !requestBody.isEmpty()) {
                payload.put("requestBody", requestBody);
            }

            auditService.recordIndependent(AuditEvent.of(
                    action,
                    entity.entityType(),
                    entity.entityId(),
                    entity.scId(),
                    null,
                    payload,
                    "Auto-captured " + method + " " + uri));
        } catch (Exception auditEx) {
            log.warn("Fallback write audit failed for {} {}: {}",
                    request.getMethod(), request.getRequestURI(), auditEx.getMessage());
        }
    }

    private Map<String, Object> extractRedactedJsonBody(HttpServletRequest request) {
        String contentType = request.getContentType();
        if (contentType == null || !contentType.toLowerCase(Locale.ROOT).contains("application/json")) {
            return null;
        }
        if (!(request instanceof ContentCachingRequestWrapper wrapper)) {
            return null;
        }
        byte[] bytes = wrapper.getContentAsByteArray();
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BODY_CAPTURE_BYTES) {
            return null;
        }
        try {
            String raw = new String(bytes, StandardCharsets.UTF_8).trim();
            if (!raw.startsWith("{")) {
                return null;
            }
            Map<String, Object> parsed = objectMapper.readValue(
                    raw, new TypeReference<Map<String, Object>>() {});
            return AuditRedactor.redact(parsed, auditProperties.redactKeys());
        } catch (Exception ignore) {
            return null;
        }
    }

    private static AuditAction inferAction(String method, String uri) {
        String lower = uri.toLowerCase(Locale.ROOT);
        if (lower.endsWith("/status") || lower.contains("/status/")) {
            return AuditAction.STATUS_CHANGE;
        }
        if (lower.endsWith("/approve") || lower.endsWith("/approval")) {
            return AuditAction.APPROVAL;
        }
        if (lower.endsWith("/bypass")) {
            return AuditAction.BYPASS;
        }
        if (lower.endsWith("/reopen")) {
            return AuditAction.REOPEN;
        }
        if (lower.endsWith("/cancel")) {
            return AuditAction.CANCELLATION;
        }
        if (lower.endsWith("/role") || lower.endsWith("/assign") || lower.endsWith("/reassign")) {
            return AuditAction.REASSIGNMENT;
        }
        if (lower.contains("/password")) {
            return AuditAction.PASSWORD_CHANGE;
        }
        return switch (method.toUpperCase(Locale.ROOT)) {
            case "POST" -> AuditAction.CREATE;
            case "DELETE" -> AuditAction.DELETE;
            default -> AuditAction.UPDATE;
        };
    }

    private static EntityInfo inferEntity(String uri) {
        String trimmed = uri.replaceFirst("^/api/v\\d+/", "");
        if (trimmed.startsWith("admin/")) {
            trimmed = trimmed.substring("admin/".length());
        }
        String[] parts = trimmed.split("/");
        String resource = parts.length > 0 && !parts[0].isBlank() ? parts[0] : "API";
        String entityType = resource.replace('-', '_').toUpperCase(Locale.ROOT);

        String entityId = uri;
        UUID scId = null;
        for (int i = 0; i < parts.length; i++) {
            if (UUID_PATTERN.matcher(parts[i]).matches()) {
                entityId = parts[i];
                if (i > 0 && (parts[i - 1].equalsIgnoreCase("size-cards") || parts[i - 1].equalsIgnoreCase("sc"))) {
                    scId = UUID.fromString(parts[i]);
                }
                break;
            }
        }
        return new EntityInfo(entityType, entityId, scId);
    }

    private record EntityInfo(String entityType, String entityId, UUID scId) {
    }
}
