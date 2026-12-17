package com.velan.production.report;

import com.velan.production.shared.error.NotFoundException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReportCatalogService {

    private final NamedParameterJdbcTemplate jdbc;

    public ReportCatalogService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<ReportCatalogItem> listCatalogForUser(Set<String> permissions, boolean isAdmin) {
        List<ReportCatalogItem> all = jdbc.query("""
                SELECT key, name, description, module, required_permission, enabled, sort_order
                FROM report_catalog
                WHERE enabled = TRUE
                ORDER BY sort_order ASC, name ASC
                """, (rs, i) -> new ReportCatalogItem(
                rs.getString("key"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("module"),
                rs.getString("required_permission"),
                rs.getBoolean("enabled"),
                rs.getInt("sort_order")
        ));
        return filterByPermission(all, permissions, isAdmin);
    }

    public static List<ReportCatalogItem> filterByPermission(
            List<ReportCatalogItem> items, Set<String> permissions, boolean isAdmin) {
        if (isAdmin) {
            return items;
        }
        return items.stream()
                .filter(item -> permissions != null && permissions.contains(item.requiredPermission()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<UserReportPreferenceItem> listPreferencesForUser(UUID userId, Set<String> permissions, boolean isAdmin) {
        List<ReportCatalogItem> allowed = listCatalogForUser(permissions, isAdmin);
        List<String> enabledKeys = jdbc.queryForList("""
                SELECT report_key FROM user_report_preferences
                WHERE user_id = :userId AND enabled = TRUE
                """, new MapSqlParameterSource("userId", userId), String.class);
        Set<String> enabledSet = Set.copyOf(enabledKeys);
        return allowed.stream()
                .map(c -> new UserReportPreferenceItem(c.key(), c.name(), enabledSet.contains(c.key())))
                .toList();
    }

    @Transactional
    public UserReportPreferenceItem savePreference(
            UUID userId, String reportKey, boolean enabled, Set<String> permissions, boolean isAdmin) {
        ReportCatalogItem item = listCatalogForUser(permissions, isAdmin).stream()
                .filter(c -> c.key().equals(reportKey))
                .findFirst()
                .orElseThrow(() -> new AccessDeniedException("Report not found or not permitted: " + reportKey));

        jdbc.update("""
                INSERT INTO user_report_preferences (user_id, report_key, enabled, updated_at)
                VALUES (:userId, :reportKey, :enabled, NOW())
                ON CONFLICT (user_id, report_key)
                DO UPDATE SET enabled = :enabled, updated_at = NOW()
                """, new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("reportKey", reportKey)
                .addValue("enabled", enabled));

        return new UserReportPreferenceItem(item.key(), item.name(), enabled);
    }

    @Transactional(readOnly = true)
    public void assertCanRun(String reportKey, Set<String> permissions, boolean isAdmin) {
        List<ReportCatalogItem> all = jdbc.query("""
                SELECT key, name, description, module, required_permission, enabled, sort_order
                FROM report_catalog WHERE key = :key AND enabled = TRUE
                """, new MapSqlParameterSource("key", reportKey), (rs, i) -> new ReportCatalogItem(
                rs.getString("key"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("module"),
                rs.getString("required_permission"),
                rs.getBoolean("enabled"),
                rs.getInt("sort_order")
        ));
        if (all.isEmpty()) {
            throw new NotFoundException("Unknown report key: " + reportKey);
        }
        ReportCatalogItem item = all.get(0);
        if (!isAdmin && (permissions == null || !permissions.contains(item.requiredPermission()))) {
            throw new AccessDeniedException("Missing permission: " + item.requiredPermission());
        }
    }

    @Transactional(readOnly = true)
    public List<List<String>> exportReportRows(
            String reportKey,
            java.time.LocalDate fromDate,
            java.time.LocalDate toDate,
            String scNumber,
            String poNumber) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("scNumber", scNumber != null && !scNumber.isBlank() ? scNumber.trim() : null)
                .addValue("poNumber", poNumber != null && !poNumber.isBlank() ? poNumber.trim() : null);

        return switch (reportKey) {
            case "SC_PROGRESS" -> jdbc.query("""
                    SELECT sh.sc_number,
                           COALESCE(po.po_number, '') AS po_number,
                           sh.status,
                           sh.created_at,
                           sh.packed_at
                    FROM sc_headers sh
                    LEFT JOIN purchase_orders po ON po.id = sh.po_id
                    WHERE (:scNumber IS NULL OR sh.sc_number = :scNumber)
                      AND (:poNumber IS NULL OR po.po_number = :poNumber)
                    ORDER BY sh.sc_number ASC
                    """, params, (rs, i) -> List.of(
                    rs.getString("sc_number"),
                    "",
                    rs.getString("po_number"),
                    rs.getTimestamp("created_at") != null ? rs.getTimestamp("created_at").toInstant().toString() : "",
                    rs.getString("status"),
                    "0",
                    "0",
                    "0%",
                    "No",
                    rs.getTimestamp("packed_at") != null ? rs.getTimestamp("packed_at").toInstant().toString() : ""
            ));
            case "VENDOR_DCS" -> jdbc.query("""
                    SELECT v.dc_number,
                           COALESCE(vn.name, '') AS vendor_name,
                           COALESCE(sh.sc_number, '') AS sc_number,
                           v.quantity_sent,
                           COALESCE(v.quantity_received, 0) AS quantity_received,
                           v.status,
                           v.created_at,
                           v.closed_at
                    FROM vendor_dc_trackers v
                    LEFT JOIN vendors vn ON vn.id = v.vendor_id
                    LEFT JOIN sc_headers sh ON sh.id = v.sc_id
                    WHERE (:scNumber IS NULL OR sh.sc_number = :scNumber)
                    ORDER BY v.created_at DESC
                    """, params, (rs, i) -> List.of(
                    rs.getString("dc_number"),
                    rs.getString("vendor_name"),
                    rs.getString("sc_number"),
                    "",
                    "",
                    String.valueOf(rs.getInt("quantity_sent")),
                    String.valueOf(rs.getInt("quantity_received")),
                    rs.getString("status"),
                    rs.getTimestamp("created_at") != null ? rs.getTimestamp("created_at").toInstant().toString() : "",
                    rs.getTimestamp("closed_at") != null ? rs.getTimestamp("closed_at").toInstant().toString() : "",
                    "0",
                    "Yes"
            ));
            case "WAITING_HALL" -> jdbc.query("""
                    SELECT o.name AS op_name, sh.sc_number, p.serial_number, po.waiting_room_entered_at
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id
                    JOIN sc_headers sh ON sh.id = p.sc_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    JOIN operations o ON o.id = s.operation_id
                    WHERE po.status = 'WAITING'
                      AND (:scNumber IS NULL OR sh.sc_number = :scNumber)
                    ORDER BY po.waiting_room_entered_at ASC
                    """, params, (rs, i) -> List.of(
                    rs.getString("op_name") + "-I",
                    rs.getString("sc_number"),
                    "",
                    rs.getString("serial_number"),
                    rs.getString("op_name"),
                    rs.getTimestamp("waiting_room_entered_at") != null ? rs.getTimestamp("waiting_room_entered_at").toInstant().toString() : "",
                    "0"
            ));
            case "REJECTIONS_REWORK" -> jdbc.query("""
                    SELECT sh.sc_number, p.serial_number, o.name AS op_name, qi.decision, qi.inspected_at
                    FROM qc_inspections qi
                    JOIN piece_operations po ON po.id = qi.piece_operation_id
                    JOIN pieces p ON p.id = po.piece_id
                    JOIN sc_headers sh ON sh.id = p.sc_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    JOIN operations o ON o.id = s.operation_id
                    WHERE (:scNumber IS NULL OR sh.sc_number = :scNumber)
                    ORDER BY qi.inspected_at DESC
                    """, params, (rs, i) -> List.of(
                    rs.getString("sc_number"),
                    "",
                    rs.getString("serial_number"),
                    rs.getString("op_name"),
                    "",
                    "",
                    rs.getString("decision"),
                    rs.getTimestamp("inspected_at") != null ? rs.getTimestamp("inspected_at").toInstant().toString() : "",
                    ""
            ));
            default -> List.of();
        };
    }

    public record ReportCatalogItem(
            String key,
            String name,
            String description,
            String module,
            String requiredPermission,
            boolean enabled,
            int sortOrder) {}

    public record UserReportPreferenceItem(String reportKey, String name, boolean enabled) {}
}
