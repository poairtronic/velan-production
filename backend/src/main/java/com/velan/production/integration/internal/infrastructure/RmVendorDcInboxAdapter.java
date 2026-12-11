package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.RmVendorDcInboxPort;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Component
class RmVendorDcInboxAdapter implements RmVendorDcInboxPort {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private final RmInboxRepository inboxRepository;
    private final JdbcTemplate jdbcTemplate;
    private final boolean vendorDcLive;

    RmVendorDcInboxAdapter(
            RmInboxRepository inboxRepository,
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider,
            @Value("${app.integration.rm.vendor-dc-live:false}") boolean vendorDcLive) {
        this.inboxRepository = Objects.requireNonNull(inboxRepository, "inboxRepository must not be null");
        this.jdbcTemplate = jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null;
        this.vendorDcLive = vendorDcLive;
    }

    @Override
    public boolean isVendorDcLive() {
        return vendorDcLive;
    }

    @Override
    public CutoverState getOrInitVendorDcCutoverAt(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (jdbcTemplate == null) {
            return new CutoverState(now, false);
        }
        List<Instant> existing = jdbcTemplate.query(
                "SELECT vendor_dc_cutover_at FROM rm_sync_cursors WHERE entity_type = ?",
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("vendor_dc_cutover_at");
                    return ts == null ? null : ts.toInstant();
                },
                RmEntityType.VENDOR_DC.name());
        if (!existing.isEmpty() && existing.getFirst() != null) {
            return new CutoverState(existing.getFirst(), false);
        }
        Timestamp ts = Timestamp.from(now);
        Instant persisted = jdbcTemplate.queryForObject("""
                INSERT INTO rm_sync_cursors (entity_type, vendor_dc_cutover_at)
                VALUES (?, ?)
                ON CONFLICT (entity_type) DO UPDATE
                SET vendor_dc_cutover_at = COALESCE(rm_sync_cursors.vendor_dc_cutover_at, EXCLUDED.vendor_dc_cutover_at)
                RETURNING vendor_dc_cutover_at
                """,
                (rs, rowNum) -> rs.getTimestamp("vendor_dc_cutover_at").toInstant(),
                RmEntityType.VENDOR_DC.name(),
                ts);
        boolean initializedNow = persisted != null && persisted.equals(now);
        return new CutoverState(persisted != null ? persisted : now, initializedNow);
    }

    @Override
    public List<PendingVendorDcEvent> loadPendingVendorDcEvents(int limit) {
        return inboxRepository.findPendingByEntityType(RmEntityType.VENDOR_DC, limit).stream()
                .map(row -> new PendingVendorDcEvent(
                        row.id(),
                        row.externalId(),
                        row.externalRef(),
                        row.payloadHash(),
                        row.normalizedPayloadJson(),
                        row.retryCount(),
                        row.firstSeenAt()))
                .toList();
    }

    @Override
    public Optional<VendorReturnNotice> parseVendorReturnNotice(String normalizedPayloadJson) {
        if (normalizedPayloadJson == null || normalizedPayloadJson.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(MAPPER.readValue(normalizedPayloadJson, VendorReturnNotice.class));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    @Override
    public void markConsumedBatch(List<UUID> eventIds, Instant consumedAt) {
        if (eventIds != null && !eventIds.isEmpty()) {
            inboxRepository.markConsumedBatch(eventIds, consumedAt);
        }
    }

    @Override
    public void markIgnored(UUID eventId, String reason, Instant ignoredAt) {
        inboxRepository.markConsumedBatch(List.of(eventId), ignoredAt);
    }

    @Override
    public void markFailedOrRetry(
            UUID eventId, int currentRetryCount, String errorMessage, int maxRetries, Instant failedAt) {
        int nextRetry = currentRetryCount + 1;
        inboxRepository.updateRetryOrFail(eventId, nextRetry, nextRetry >= maxRetries, errorMessage, failedAt);
    }
}
