package com.velan.production.reconciliation.internal.infrastructure;

import com.velan.production.integration.api.EcrOutboxReconciliationPort;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationQueryPort;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.EcrOutboxRow;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.QcExceptionEcrRow;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.RmVendorDcLine;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.VendorDcAttentionRow;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.VendorDcTrackerRow;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Fixed-query batched JDBC loader for Vendor DC and ECR reconciliation.
 * Reads only; writes nothing.
 */
@Repository
public class JdbcVendorDcAndEcrReconciliationQueryPort implements VendorDcAndEcrReconciliationQueryPort {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final EcrOutboxReconciliationPort ecrOutboxReconciliationPort;

    @Autowired
    public JdbcVendorDcAndEcrReconciliationQueryPort(
            ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider,
            ObjectMapper objectMapper,
            EcrOutboxReconciliationPort ecrOutboxReconciliationPort) {
        this.jdbc = jdbcProvider.getIfAvailable();
        this.objectMapper = objectMapper;
        this.ecrOutboxReconciliationPort = ecrOutboxReconciliationPort;
    }

    public JdbcVendorDcAndEcrReconciliationQueryPort(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper objectMapper,
            EcrOutboxReconciliationPort ecrOutboxReconciliationPort) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.ecrOutboxReconciliationPort = ecrOutboxReconciliationPort;
    }

    public VendorDcAndEcrReconciliationData loadSnapshot(Instant vendorDcCutoverAt, Instant now) {
        List<RmVendorDcLine> rmLines = new ArrayList<>();
        jdbc.query("""
                SELECT DISTINCT ON (external_id) external_id, normalized_payload, first_seen_at
                FROM rm_inbox_events
                WHERE entity_type = 'VENDOR_DC'
                ORDER BY external_id, last_seen_at DESC, first_seen_at DESC
                """, new MapSqlParameterSource(), rs -> {
            String json = rs.getString("normalized_payload");
            Timestamp firstSeenTs = rs.getTimestamp("first_seen_at");
            Instant firstSeenAt = firstSeenTs != null ? firstSeenTs.toInstant() : null;
            RmVendorDcLine parsed = parseVendorDcLine(json, firstSeenAt);
            if (parsed != null) {
                rmLines.add(parsed);
            }
        });

        List<VendorDcTrackerRow> trackers = jdbc.query("""
                SELECT id, sc_id, source, status, rm_dc_id, rm_dc_line_key, dc_number,
                       quantity_sent, rm_received_qty, rm_return_status
                FROM vendor_dc_trackers
                WHERE source = 'RM'
                """, new MapSqlParameterSource(), (rs, i) -> new VendorDcTrackerRow(
                rs.getObject("id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getString("source"),
                rs.getString("status"),
                rs.getString("rm_dc_id"),
                rs.getString("rm_dc_line_key"),
                rs.getString("dc_number"),
                rs.getInt("quantity_sent"),
                rs.getInt("rm_received_qty"),
                rs.getString("rm_return_status")));

        List<VendorDcAttentionRow> attentions = jdbc.query("""
                SELECT id, detail_json, status
                FROM rm_intake_attention
                WHERE reason_code LIKE 'RM_DC_%'
                  AND status IN ('OPEN', 'DISMISSED')
                """, new MapSqlParameterSource(), (rs, i) -> {
            String detailJson = rs.getString("detail_json");
            String rmDcId = null;
            String rmDcLineKey = null;
            if (detailJson != null && !detailJson.isBlank()) {
                try {
                    JsonNode d = objectMapper.readTree(detailJson);
                    rmDcId = d.path("rmDcId").asString(null);
                    rmDcLineKey = d.path("rmDcLineKey").asString(null);
                } catch (Exception ignored) {
                }
            }
            return new VendorDcAttentionRow(
                    rs.getObject("id", UUID.class),
                    rmDcId,
                    rmDcLineKey,
                    rs.getString("status"));
        });

        Set<UUID> cancelledScIds = new HashSet<>(jdbc.queryForList("""
                SELECT id FROM sc_headers WHERE status = 'CANCELLED'
                """, new MapSqlParameterSource(), UUID.class));

        List<EcrOutboxRow> ecrOutboxRows = ecrOutboxReconciliationPort.findEcrOutboxSnapshots().stream()
                .map(s -> new EcrOutboxRow(s.outboxEventId(), s.aggregateId(), s.status(), s.ecrReportNumber(), s.createdAt()))
                .toList();

        List<QcExceptionEcrRow> qcExceptions = jdbc.query("""
                SELECT id, sc_id, ecr_status, ecr_report_number, ecr_outbox_event_id
                FROM qc_exceptions
                WHERE ecr_outbox_event_id IS NOT NULL OR ecr_status IS NOT NULL
                """, new MapSqlParameterSource(), (rs, i) -> new QcExceptionEcrRow(
                rs.getObject("id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getString("ecr_status"),
                rs.getString("ecr_report_number"),
                rs.getObject("ecr_outbox_event_id", UUID.class)));

        return new VendorDcAndEcrReconciliationData(
                vendorDcCutoverAt,
                now,
                rmLines,
                trackers,
                attentions,
                cancelledScIds,
                ecrOutboxRows,
                qcExceptions);
    }

    private RmVendorDcLine parseVendorDcLine(String json, Instant firstSeenAt) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            String rmDcId = root.path("rmDcId").asString(null);
            String rmDcLineKey = root.path("rmDcLineKey").asString(null);
            if (rmDcId == null || rmDcId.isBlank() || rmDcLineKey == null || rmDcLineKey.isBlank()) {
                return null;
            }
            String dcNumber = root.path("dcNumber").asString(null);
            int dispatched = root.path("dispatchedQty").asInt(0);
            int received = root.path("receivedQty").asInt(0);
            String returnStatus = root.path("returnStatus").asString(null);
            String rmCreatedAtStr = root.path("rmCreatedAt").asString(null);
            Instant rmCreatedAt = rmCreatedAtStr != null && !rmCreatedAtStr.isBlank()
                    ? Instant.parse(rmCreatedAtStr) : null;
            return new RmVendorDcLine(rmDcId.trim(), rmDcLineKey.trim(), dcNumber, dispatched, received, returnStatus, rmCreatedAt, firstSeenAt);
        } catch (Exception ex) {
            return null;
        }
    }
}
