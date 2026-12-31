package com.velan.production.reconciliation.internal.infrastructure;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.velan.production.reconciliation.internal.application.ScReconciliationQueryPort;
import com.velan.production.reconciliation.internal.application.ScReconciliationData;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.OpenAttentionRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.ProductionScProductRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.ProductionScRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.RmRegistryRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.RmScItemSnapshot;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Fixed-query batched JDBC loader for Size Card, quantity, and material reconciliation.
 * Reads only; writes nothing.
 */
@Repository
public class JdbcScReconciliationQueryPort implements ScReconciliationQueryPort {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    @Autowired
    public JdbcScReconciliationQueryPort(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider, ObjectMapper objectMapper) {
        this.jdbc = jdbcProvider.getIfAvailable();
        this.objectMapper = objectMapper;
    }

    public JdbcScReconciliationQueryPort(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public ScReconciliationData loadSnapshot() {
        List<RmRegistryRow> registryRows = jdbc.query("""
                SELECT rm_sc_id, sc_number, rm_status, is_baseline, imported_sc_id
                FROM rm_sc_registry
                """, new MapSqlParameterSource(), (rs, i) -> new RmRegistryRow(
                rs.getString("rm_sc_id"),
                rs.getString("sc_number"),
                rs.getString("rm_status"),
                rs.getBoolean("is_baseline"),
                rs.getObject("imported_sc_id", UUID.class)));

        List<ProductionScRow> productionScs = jdbc.query("""
                SELECT id, sc_number, status, rm_sc_ref
                FROM sc_headers
                """, new MapSqlParameterSource(), (rs, i) -> new ProductionScRow(
                rs.getObject("id", UUID.class),
                rs.getString("sc_number"),
                rs.getString("status"),
                rs.getString("rm_sc_ref")));

        List<ProductionScProductRow> productionProducts = jdbc.query("""
                SELECT sp.id, sp.sc_id, sp.rm_item_id, sp.set_half, sp.quantity,
                       COALESCE(spm.status = 'ISSUED', FALSE) AS material_issued
                FROM sc_products sp
                LEFT JOIN sc_product_material spm ON spm.sc_product_id = sp.id
                """, new MapSqlParameterSource(), (rs, i) -> new ProductionScProductRow(
                rs.getObject("id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getString("rm_item_id"),
                rs.getString("set_half"),
                rs.getBigDecimal("quantity"),
                rs.getBoolean("material_issued")));

        List<OpenAttentionRow> openAttentions = jdbc.query("""
                SELECT id, rm_sc_id, sc_number, reason_code
                FROM rm_intake_attention
                WHERE status = 'OPEN'
                """, new MapSqlParameterSource(), (rs, i) -> new OpenAttentionRow(
                rs.getObject("id", UUID.class),
                rs.getString("rm_sc_id"),
                rs.getString("sc_number"),
                rs.getString("reason_code")));

        List<UUID> openProposedScs = jdbc.queryForList("""
                SELECT DISTINCT sc_id
                FROM sc_revisions
                WHERE status = 'PROPOSED'
                """, new MapSqlParameterSource(), UUID.class);

        // Newest SC inbox record per external_id
        Map<String, List<RmScItemSnapshot>> rmScItems = new HashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (external_id) external_id, normalized_payload
                FROM rm_inbox_events
                WHERE entity_type = 'SC'
                ORDER BY external_id, last_seen_at DESC, first_seen_at DESC
                """, new MapSqlParameterSource(), rs -> {
            String externalId = rs.getString("external_id");
            String json = rs.getString("normalized_payload");
            rmScItems.put(externalId, parseScItems(json));
        });

        Boolean materialPollSucceeded = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM rm_sync_cursors
                    WHERE entity_type = 'MATERIAL_ISSUE' AND last_success_at IS NOT NULL
                )
                """, new MapSqlParameterSource(), Boolean.class);

        Map<String, Boolean> rmMaterialIssued = new HashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (external_id) external_id, external_ref, normalized_payload
                FROM rm_inbox_events
                WHERE entity_type = 'MATERIAL_ISSUE'
                ORDER BY external_id, last_seen_at DESC, first_seen_at DESC
                """, new MapSqlParameterSource(), rs -> {
            String externalRef = rs.getString("external_ref");
            String json = rs.getString("normalized_payload");
            parseMaterialIssued(externalRef, json, rmMaterialIssued);
        });

        return new ScReconciliationData(
                registryRows,
                productionScs,
                productionProducts,
                openAttentions,
                openProposedScs,
                rmScItems,
                Boolean.TRUE.equals(materialPollSucceeded),
                rmMaterialIssued);
    }

    private List<RmScItemSnapshot> parseScItems(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            JsonNode items = root.path("rmItems");
            if (!items.isArray()) {
                items = root.path("items");
            }
            if (!items.isArray()) {
                return List.of();
            }
            List<RmScItemSnapshot> result = new ArrayList<>();
            for (JsonNode item : items) {
                String rmItemId = item.path("id").asString(null);
                if (rmItemId == null || rmItemId.isBlank()) {
                    rmItemId = item.path("rmItemId").asString(null);
                }
                BigDecimal qty = item.hasNonNull("quantity") ? new BigDecimal(item.get("quantity").asString("0")) : BigDecimal.ZERO;
                if (rmItemId != null && !rmItemId.isBlank()) {
                    result.add(new RmScItemSnapshot(rmItemId.trim(), qty));
                }
            }
            return result;
        } catch (Exception ex) {
            return List.of();
        }
    }

    private void parseMaterialIssued(String externalRef, String json, Map<String, Boolean> target) {
        if (json == null || json.isBlank()) {
            return;
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            String scNumber = root.path("scNumber").asString(externalRef);
            String rmItemId = root.path("rmItemId").asString(null);
            boolean issued = root.path("issued").asBoolean(false);
            if (scNumber != null && rmItemId != null && !rmItemId.isBlank()) {
                String key = scNumber.trim().toUpperCase(Locale.ROOT) + "|" + rmItemId.trim();
                target.merge(key, issued, (a, b) -> a || b);
            }
        } catch (Exception ignored) {
            // Malformed payload skipped
        }
    }
}
