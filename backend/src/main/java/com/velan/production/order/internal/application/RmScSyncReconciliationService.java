package com.velan.production.order.internal.application;

import com.velan.production.integration.api.RmScPollCompletedEvent;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Post-sync reconciliation for RM Size Cards:
 * 1. Background auto-import of new RM SCs (reusing {@link RmOnDemandImportService}).
 * 2. Deletion detection for SCs and rm_item_id lines on complete full snapshots only.
 * 3. Change handling (new line auto-add, pre-release qty update, post-release flag).
 */
@Service
public class RmScSyncReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(RmScSyncReconciliationService.class);
    private static final String REASON_SC_DELETED = "SC_DELETED_IN_RM";
    private static final String REASON_ITEM_DELETED = "ITEM_DELETED_IN_RM";
    private static final String REASON_SC_CHANGED = "SC_CHANGED_IN_RM";
    private static final int MAX_LOGGED_IMPORT_FAILURES = 2_000;

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final RmOnDemandImportService importService;
    private final Instant rmFromDate;
    private final Map<String, String> loggedAutoImportFailures = new ConcurrentHashMap<>();

    @Autowired
    public RmScSyncReconciliationService(
            NamedParameterJdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            @Autowired(required = false) RmOnDemandImportService importService,
            @Value("${RM_FROM_DATE:}") String rmFromDateStr) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.importService = importService;
        this.rmFromDate = parseInstantOrNull(rmFromDateStr);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRmScPollCompleted(RmScPollCompletedEvent event) {
        if (event == null || !event.fullSnapshot()) {
            log.warn("Skipping RM SC reconciliation: not a full snapshot");
            return;
        }
        List<String> seenList = event.seenRmScIds();
        if (seenList == null || seenList.isEmpty()) {
            log.warn("Skipping RM SC reconciliation: full snapshot returned zero SCs");
            return;
        }
        Set<String> seenRmScIds = new HashSet<>();
        for (String id : seenList) {
            if (id != null && !id.isBlank()) {
                seenRmScIds.add(id.trim());
            }
        }
        if (seenRmScIds.isEmpty()) {
            log.warn("Skipping RM SC reconciliation: seenRmScIds contained only blanks");
            return;
        }

        // 1. Background auto-import of new RM SCs
        autoImportMissingScs(seenRmScIds, event.failureSink());

        // 2. Deletion detection for SCs (source = 'RM' only, respecting RM creation date vs FROM_DATE)
        reconcileDeletedScs(seenRmScIds);

        // 3. Line-level deletion detection & changes for seen SCs
        reconcileLinesForSeenScs(seenRmScIds);
    }

    private void autoImportMissingScs(
            Set<String> seenRmScIds,
            List<RmScPollCompletedEvent.AutoImportFailure> failureSink) {
        if (importService == null) {
            return;
        }
        List<String> existingRefs = jdbcTemplate.queryForList("""
                SELECT rm_sc_ref
                FROM sc_headers
                WHERE rm_sc_ref IN (:refs)
                """, new MapSqlParameterSource("refs", seenRmScIds), String.class);
        Set<String> existingSet = new HashSet<>(existingRefs);

        for (String rmScId : seenRmScIds) {
            if (existingSet.contains(rmScId)) {
                continue;
            }
            try {
                importService.importByRmScId(rmScId, null);
                loggedAutoImportFailures.remove(rmScId);
                log.info("Background auto-imported RM SC rmScId={}", rmScId);
            } catch (com.velan.production.shared.error.ConflictException alreadyImported) {
                loggedAutoImportFailures.remove(rmScId);
                log.info("RM SC rmScId={} was already imported concurrently; ignoring conflict", rmScId);
            } catch (Exception ex) {
                String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                String scNumber = lookupScNumberForRmScId(rmScId);
                if (failureSink != null) {
                    failureSink.add(new RmScPollCompletedEvent.AutoImportFailure(rmScId, scNumber, msg));
                }
                if (loggedAutoImportFailures.size() >= MAX_LOGGED_IMPORT_FAILURES) {
                    loggedAutoImportFailures.clear();
                }
                loggedAutoImportFailures.put(rmScId, msg);
                log.warn("Background auto-import failed for scNumber={} (rmScId={}): {}",
                        scNumber != null ? scNumber : "UNKNOWN", rmScId, msg);
            }
        }
    }

    private String lookupScNumberForRmScId(String rmScId) {
        try {
            List<String> refs = jdbcTemplate.queryForList("""
                    SELECT external_ref
                    FROM rm_inbox_events
                    WHERE entity_type = 'SC' AND external_id = :rmScId
                    ORDER BY last_seen_at DESC
                    LIMIT 1
                    """, new MapSqlParameterSource("rmScId", rmScId), String.class);
            if (!refs.isEmpty() && refs.getFirst() != null && !refs.getFirst().isBlank()) {
                return refs.getFirst().trim();
            }
        } catch (Exception ignored) {
            // Best-effort lookup only for error reporting
        }
        return null;
    }

    private void reconcileDeletedScs(Set<String> seenRmScIds) {
        List<LocalScRow> localScs = jdbcTemplate.query("""
                SELECT sh.id, sh.sc_number, sh.rm_sc_ref, sh.status,
                       sh.rm_deleted_at IS NOT NULL AS rm_deleted,
                       (SELECT ev.raw_payload->>'createdAt'
                        FROM rm_inbox_events ev
                        WHERE ev.entity_type = 'SC'
                          AND ev.external_id = sh.rm_sc_ref
                        ORDER BY ev.last_seen_at DESC
                        LIMIT 1) AS rm_created_at
                FROM sc_headers sh
                WHERE sh.source = 'RM'
                  AND sh.rm_sc_ref IS NOT NULL
                  AND sh.status NOT IN ('CANCELLED', 'ARCHIVED')
                """,
                (rs, rowNum) -> new LocalScRow(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("sc_number"),
                        rs.getString("rm_sc_ref"),
                        rs.getString("status"),
                        rs.getBoolean("rm_deleted"),
                        rs.getString("rm_created_at")));

        for (LocalScRow sc : localScs) {
            try {
                if (seenRmScIds.contains(sc.rmScRef())) {
                    if (sc.rmDeleted()) {
                        jdbcTemplate.update(
                                "UPDATE sc_headers SET rm_deleted_at = NULL, updated_at = NOW() WHERE id = :id",
                                new MapSqlParameterSource("id", sc.id()));
                        resolveAttention(sc.rmScRef(), REASON_SC_DELETED,
                                sha256Hex(REASON_SC_DELETED + ":" + sc.rmScRef()),
                                "SC reappeared in RM full snapshot");
                    }
                    continue;
                }

                // Missing from full snapshot: check RM creation date vs FROM_DATE
                Instant rmCreated = parseInstantOrNull(sc.rmCreatedAt());
                if (rmCreated == null) {
                    continue;
                }
                if (rmFromDate != null && rmCreated.isBefore(rmFromDate)) {
                    continue;
                }

                jdbcTemplate.update(
                        "UPDATE sc_headers SET rm_deleted_at = COALESCE(rm_deleted_at, NOW()), updated_at = NOW() WHERE id = :id",
                        new MapSqlParameterSource("id", sc.id()));
                String detailJson = String.format(
                        "{\"scId\":\"%s\",\"rmScId\":\"%s\",\"message\":\"SC was deleted or removed in RM\"}",
                        sc.id(), sc.rmScRef());
                upsertAttention(REASON_SC_DELETED, sc.rmScRef(), sc.id(), null, sc.scNumber(),
                        sha256Hex(REASON_SC_DELETED + ":" + sc.rmScRef()), detailJson);
            } catch (Exception ex) {
                log.warn("SC deletion reconciliation failed for scId={}: {}", sc.id(), ex.getMessage());
            }
        }
    }

    private void reconcileLinesForSeenScs(Set<String> seenRmScIds) {
        List<LocalScRow> localScs = jdbcTemplate.query("""
                SELECT sh.id, sh.sc_number, sh.rm_sc_ref, sh.status,
                       sh.rm_deleted_at IS NOT NULL AS rm_deleted,
                       (SELECT ev.raw_payload::text
                        FROM rm_inbox_events ev
                        WHERE ev.entity_type = 'SC'
                          AND ev.external_id = sh.rm_sc_ref
                        ORDER BY ev.last_seen_at DESC
                        LIMIT 1) AS raw_json
                FROM sc_headers sh
                WHERE sh.source = 'RM'
                  AND sh.rm_sc_ref IN (:refs)
                  AND sh.status NOT IN ('CANCELLED', 'ARCHIVED')
                """,
                new MapSqlParameterSource("refs", seenRmScIds),
                (rs, rowNum) -> new LocalScRow(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("sc_number"),
                        rs.getString("rm_sc_ref"),
                        rs.getString("status"),
                        rs.getBoolean("rm_deleted"),
                        rs.getString("raw_json")));

        for (LocalScRow sc : localScs) {
            try {
                if (sc.rmCreatedAt() == null || sc.rmCreatedAt().isBlank()) {
                    continue;
                }
                JsonNode root = objectMapper.readTree(sc.rmCreatedAt());
                JsonNode rmItems = root.path("rmItems");
                if (!rmItems.isArray()) {
                    continue;
                }
                Map<String, RmLine> rmLinesById = new HashMap<>();
                Set<String> skippedRmItemIds = new HashSet<>();
                for (JsonNode item : rmItems) {
                    String rmItemId = item.path("id").asString(null);
                    if (rmItemId == null || rmItemId.isBlank()) {
                        rmItemId = item.path("rmItemId").asString(null);
                    }
                    if (rmItemId == null || rmItemId.isBlank()) {
                        continue;
                    }
                    rmItemId = rmItemId.trim();
                    String partName = item.path("partName").asString("").trim();
                    boolean isSet = item.path("isSet").asBoolean(false);
                    if (!item.hasNonNull("quantity")) {
                        skippedRmItemIds.add(rmItemId);
                        continue;
                    }
                    BigDecimal rawQty;
                    try {
                        rawQty = new BigDecimal(item.get("quantity").asString("0"));
                    } catch (NumberFormatException ex) {
                        log.warn("Skipping invalid quantity '{}' for sc={} rmItemId={}",
                                item.get("quantity").asString(""), sc.scNumber(), rmItemId);
                        skippedRmItemIds.add(rmItemId);
                        continue;
                    }
                    BigDecimal normalized = rawQty.stripTrailingZeros();
                    if (normalized.scale() > 0) {
                        log.warn("Skipping fractional quantity {} for sc={} rmItemId={} (never floored)",
                                rawQty.toPlainString(), sc.scNumber(), rmItemId);
                        skippedRmItemIds.add(rmItemId);
                        continue;
                    }
                    int totalQty;
                    try {
                        totalQty = normalized.intValueExact();
                    } catch (ArithmeticException ex) {
                        log.warn("Skipping out-of-range quantity {} for sc={} rmItemId={}",
                                rawQty.toPlainString(), sc.scNumber(), rmItemId);
                        skippedRmItemIds.add(rmItemId);
                        continue;
                    }
                    if (isSet) {
                        if (totalQty < 2 || totalQty % 2 != 0) {
                            // Odd set totals stay rejected (handled by RmIntakeValidator attention row).
                            skippedRmItemIds.add(rmItemId);
                            continue;
                        }
                        int halfQty = totalQty / 2;
                        rmLinesById.put(rmItemId, new RmLine(rmItemId, partName, halfQty, true));
                    } else {
                        rmLinesById.put(rmItemId, new RmLine(rmItemId, partName, totalQty, false));
                    }
                }
                // Guard against false mass-deletion when rmItems is non-empty but zero lines parsed.
                boolean skipLineDeletion = !rmItems.isEmpty() && rmLinesById.isEmpty();

                List<LocalLineRow> localLines = jdbcTemplate.query("""
                        SELECT sp.id, sp.rm_item_id, sp.quantity, sp.rm_deleted_at IS NOT NULL AS rm_deleted,
                               (SELECT COUNT(DISTINCT p.serial_number)
                                FROM pieces p
                                WHERE p.sc_product_id = sp.id AND p.is_replacement = FALSE) AS released_count
                        FROM sc_products sp
                        WHERE sp.sc_id = :scId
                          AND sp.rm_item_id IS NOT NULL
                          AND BTRIM(sp.rm_item_id) <> ''
                        """,
                        new MapSqlParameterSource("scId", sc.id()),
                        (rs, rowNum) -> new LocalLineRow(
                                UUID.fromString(rs.getString("id")),
                                rs.getString("rm_item_id").trim(),
                                rs.getInt("quantity"),
                                rs.getBoolean("rm_deleted"),
                                rs.getInt("released_count")));

                Set<String> localRmItemIds = new HashSet<>();
                for (LocalLineRow line : localLines) {
                    localRmItemIds.add(line.rmItemId());
                    RmLine rmLine = rmLinesById.get(line.rmItemId());
                    if (rmLine == null) {
                        if (skipLineDeletion || skippedRmItemIds.contains(line.rmItemId())) {
                            continue;
                        }
                        jdbcTemplate.update(
                                "UPDATE sc_products SET rm_deleted_at = COALESCE(rm_deleted_at, NOW()), updated_at = NOW() WHERE id = :id",
                                new MapSqlParameterSource("id", line.id()));
                        String detailJson = String.format(
                                "{\"scProductId\":\"%s\",\"rmItemId\":\"%s\",\"releasedPieces\":%d,\"message\":\"Line deleted in RM; released pieces kept and further release blocked\"}",
                                line.id(), line.rmItemId(), line.releasedCount());
                        upsertAttention(REASON_ITEM_DELETED, sc.rmScRef(), sc.id(), line.rmItemId(), sc.scNumber(),
                                sha256Hex(REASON_ITEM_DELETED + ":" + line.id()), detailJson);
                    } else {
                        if (line.rmDeleted()) {
                            jdbcTemplate.update(
                                    "UPDATE sc_products SET rm_deleted_at = NULL, updated_at = NOW() WHERE id = :id",
                                    new MapSqlParameterSource("id", line.id()));
                            resolveAttention(sc.rmScRef(), REASON_ITEM_DELETED,
                                    sha256Hex(REASON_ITEM_DELETED + ":" + line.id()),
                                    "Line reappeared in RM");
                        }
                        if (rmLine.quantity() > 0 && rmLine.quantity() != line.quantity()) {
                            if (line.releasedCount() == 0) {
                                jdbcTemplate.update(
                                        "UPDATE sc_products SET quantity = :qty, version = version + 1, updated_at = NOW() WHERE id = :id",
                                        new MapSqlParameterSource()
                                                .addValue("qty", rmLine.quantity())
                                                .addValue("id", line.id()));
                            } else {
                                String detailJson = String.format(
                                        "{\"scProductId\":\"%s\",\"rmItemId\":\"%s\",\"oldQty\":%d,\"newQty\":%d,\"releasedPieces\":%d,\"message\":\"RM quantity changed after pieces were released\"}",
                                        line.id(), line.rmItemId(), line.quantity(), rmLine.quantity(), line.releasedCount());
                                upsertAttention(REASON_SC_CHANGED, sc.rmScRef(), sc.id(), line.rmItemId(), sc.scNumber(),
                                        sha256Hex(REASON_SC_CHANGED + ":" + line.id()), detailJson);
                            }
                        }
                    }
                }

                // Auto-add new non-set lines added in RM (set items must split into HM/LM via intake)
                for (RmLine rmLine : rmLinesById.values()) {
                    if (localRmItemIds.contains(rmLine.rmItemId())
                            || rmLine.isSet()
                            || rmLine.quantity() <= 0
                            || rmLine.partName().isBlank()) {
                        continue;
                    }
                    UUID productId = findOrCreateProduct(rmLine.partName());
                    jdbcTemplate.update("""
                            INSERT INTO sc_products (
                                id, sc_id, product_id, quantity, rm_item_id,
                                design_confirmed, is_stock, version, created_at, updated_at
                            )
                            VALUES (
                                :id, :scId, :productId, :qty, :rmItemId,
                                FALSE, FALSE, 0, NOW(), NOW()
                            )
                            ON CONFLICT DO NOTHING
                            """, new MapSqlParameterSource()
                            .addValue("id", UUID.randomUUID())
                            .addValue("scId", sc.id())
                            .addValue("productId", productId)
                            .addValue("qty", rmLine.quantity())
                            .addValue("rmItemId", rmLine.rmItemId()));
                }
            } catch (Exception ex) {
                log.warn("Line reconciliation failed for scId={}: {}", sc.id(), ex.getMessage());
            }
        }
    }

    private UUID findOrCreateProduct(String name) {
        List<UUID> existing = jdbcTemplate.queryForList("""
                SELECT id FROM products
                WHERE LOWER(REGEXP_REPLACE(name, '\\s+', '', 'g')) = LOWER(REGEXP_REPLACE(:name, '\\s+', '', 'g'))
                LIMIT 1
                """, new MapSqlParameterSource("name", name), UUID.class);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO products (id, name, active, created_at, updated_at)
                VALUES (:id, :name, TRUE, NOW(), NOW())
                """, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("name", name));
        return id;
    }

    private void upsertAttention(
            String reasonCode,
            String rmScId,
            UUID scId,
            String rmItemId,
            String scNumber,
            String fingerprint,
            String detailJson) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("reasonCode", reasonCode)
                .addValue("rmScId", rmScId)
                .addValue("scId", scId)
                .addValue("rmItemId", rmItemId)
                .addValue("scNumber", scNumber)
                .addValue("detailJson", detailJson)
                .addValue("fingerprint", fingerprint);

        int updated = jdbcTemplate.update("""
                UPDATE rm_intake_attention
                SET detail_json = CAST(:detailJson AS JSONB),
                    sc_id = :scId,
                    rm_item_id = :rmItemId,
                    sc_number = :scNumber
                WHERE COALESCE(rm_sc_id, '') = COALESCE(:rmScId, '')
                  AND reason_code = :reasonCode
                  AND fingerprint = :fingerprint
                  AND status = 'OPEN'
                """, params);
        if (updated == 0) {
            jdbcTemplate.update("""
                    INSERT INTO rm_intake_attention (
                        id, reason_code, severity, rm_sc_id, sc_id, rm_item_id, sc_number,
                        detail_json, fingerprint, status, created_at
                    )
                    VALUES (
                        :id, :reasonCode, 'WARN', :rmScId, :scId, :rmItemId, :scNumber,
                        CAST(:detailJson AS JSONB), :fingerprint, 'OPEN', NOW()
                    )
                    ON CONFLICT (COALESCE(rm_sc_id, ''), reason_code, fingerprint)
                    WHERE status IN ('OPEN', 'DISMISSED')
                    DO UPDATE SET detail_json = CAST(:detailJson AS JSONB)
                    WHERE rm_intake_attention.status = 'OPEN'
                    """, params);
        }
    }

    private void resolveAttention(String rmScId, String reasonCode, String fingerprint, String note) {
        jdbcTemplate.update("""
                UPDATE rm_intake_attention
                SET status = 'RESOLVED',
                    resolved_by = (SELECT id FROM users ORDER BY created_at ASC LIMIT 1),
                    resolved_at = NOW(),
                    resolution_note = :note
                WHERE COALESCE(rm_sc_id, '') = COALESCE(:rmScId, '')
                  AND reason_code = :reasonCode
                  AND fingerprint = :fingerprint
                  AND status = 'OPEN'
                """, new MapSqlParameterSource()
                .addValue("rmScId", rmScId)
                .addValue("reasonCode", reasonCode)
                .addValue("fingerprint", fingerprint)
                .addValue("note", note));
    }

    private static Instant parseInstantOrNull(String val) {
        if (val == null || val.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(val.trim());
        } catch (Exception ex) {
            return null;
        }
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private record LocalScRow(UUID id, String scNumber, String rmScRef, String status, boolean rmDeleted, String rmCreatedAt) {
    }

    private record LocalLineRow(UUID id, String rmItemId, int quantity, boolean rmDeleted, int releasedCount) {
    }

    private record RmLine(String rmItemId, String partName, int quantity, boolean isSet) {
    }
}
