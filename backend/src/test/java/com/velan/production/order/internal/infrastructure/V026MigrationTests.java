package com.velan.production.order.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class V026MigrationTests {

    @Test
    void v026AppliesConstraintsIndexesAndBackfillsExistingRowsInIsolatedSchema() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v026_test", (conn, schema) -> {
            // Migrate to V025 first and seed existing manual SC, product, and sc_revisions rows
            Flyway upToV025 = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("025")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load();
            upToV025.migrate();

            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID prod1Id = UUID.randomUUID();
            UUID prod2Id = UUID.randomUUID();
            UUID prod3Id = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID manualScId = UUID.randomUUID();
            UUID manualSc2Id = UUID.randomUUID();
            UUID existingRevId = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D26', 'Dept 26')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'User 26', 'user26', 'hash', 'EMP26', '" + deptId + "')");
                st.execute("INSERT INTO products (id, name) VALUES ('" + prod1Id + "', 'APG 100')");
                st.execute("INSERT INTO products (id, name) VALUES ('" + prod2Id + "', 'SRG hm')");
                st.execute("INSERT INTO products (id, name) VALUES ('" + prod3Id + "', 'SRG lm')");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, created_by) "
                        + "VALUES ('" + poId + "', 'PO-V26', 'MANUAL', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + manualScId + "', 'SC-MAN-1', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + manualSc2Id + "', 'SC-MAN-2', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + manualScId + "', '" + prod1Id + "', 10)");
                st.execute("INSERT INTO sc_revisions (id, sc_id, revision_no, summary, created_by) "
                        + "VALUES ('" + existingRevId + "', '" + manualScId + "', 1, 'Initial manual rev', '" + userId + "')");
            }

            // Now apply V026
            Flyway toV026 = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load();
            toV026.migrate();
            toV026.validate();

            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            // 1. Existing sc_revisions backfilled as MANUAL / APPLIED and existing manual rows survive
            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
                try (ResultSet rs = st.executeQuery(
                        "SELECT source, status, rm_version FROM sc_revisions WHERE id = '" + existingRevId + "'")) {
                    assertTrue(rs.next());
                    assertEquals("MANUAL", rs.getString("source"));
                    assertEquals("APPLIED", rs.getString("status"));
                    assertNull(rs.getObject("rm_version"));
                }

                // 2. sc_headers: multiple NULL rm_sc_ref allowed, blank rejected, duplicate non-null rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_headers (id, sc_number, po_id, source, status, rm_sc_ref, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'SC-RM-BLK', '" + poId + "', 'RM', 'DRAFT_INTAKE', '   ', '" + userId + "')"));

                UUID rmScId = UUID.randomUUID();
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, rm_sc_ref, rm_content_hash, rm_revision_no, rm_status, created_by) "
                        + "VALUES ('" + rmScId + "', 'SC-RM-1', '" + poId + "', 'RM', 'DRAFT_INTAKE', 'rm-uuid-1', '" + "a".repeat(64) + "', 1, 'SUBMITTED', '" + userId + "')");

                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_headers (id, sc_number, po_id, source, status, rm_sc_ref, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'SC-RM-2', '" + poId + "', 'RM', 'DRAFT_INTAKE', 'rm-uuid-1', '" + userId + "')"));

                // 3. sc_products: set_half requires rm_item_id; HM+LM share rm_item_id; duplicate half/plain rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_products (id, sc_id, product_id, quantity, set_half) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', '" + prod2Id + "', 5, 'HM')"));
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', '" + prod2Id + "', 5, 'item-x', 'BAD')"));
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', '" + prod1Id + "', 5, '  ')"));

                // Valid plain RM item + HM/LM pair
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', '" + prod1Id + "', 5, 'rm-item-plain', NULL)");
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', '" + prod2Id + "', 5, 'rm-item-plain', NULL)"));

                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', '" + prod2Id + "', 10, 'rm-item-set', 'HM')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', '" + prod3Id + "', 10, 'rm-item-set', 'LM')");
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', '" + prod1Id + "', 10, 'rm-item-set', 'HM')"));

                // 4. rm_sync_cursors.baseline_completed_at
                st.execute("INSERT INTO rm_sync_cursors (entity_type, last_cursor, last_success_at, baseline_completed_at) "
                        + "VALUES ('SC', NOW(), NOW(), NOW())");

                // 5. rm_sc_registry: accepts external rm_status, sets imported_sc_id NULL on delete
                st.execute("INSERT INTO rm_sc_registry (rm_sc_id, sc_number, po_number, rm_status, rm_version, is_baseline, imported_sc_id, last_payload_hash) "
                        + "VALUES ('rm-reg-1', 'SC-RM-1', 'PO-V26', 'CUSTOM_EXTERNAL_STATUS', 2, FALSE, '" + rmScId + "', '" + "b".repeat(64) + "')");
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO rm_sc_registry (rm_sc_id, sc_number, po_number, rm_status, last_payload_hash) "
                                + "VALUES ('  ', 'SC-X', 'PO-X', 'SUBMITTED', '" + "b".repeat(64) + "')"));

                // 6. rm_intake_attention: severity/status/resolved CHECKs & OPEN/DISMISSED dedupe vs RESOLVED re-open
                UUID att1 = UUID.randomUUID();
                String fp = "c".repeat(64);
                st.execute("INSERT INTO rm_intake_attention (id, reason_code, severity, rm_sc_id, sc_id, sc_number, detail_json, fingerprint, status) "
                        + "VALUES ('" + att1 + "', 'SC_NUMBER_CLASH', 'ERROR', 'rm-uuid-1', '" + rmScId + "', 'SC-RM-1', '{}'::jsonb, '" + fp + "', 'OPEN')");
                // Duplicate OPEN with same fingerprint rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO rm_intake_attention (id, reason_code, severity, rm_sc_id, sc_number, detail_json, fingerprint, status) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'SC_NUMBER_CLASH', 'ERROR', 'rm-uuid-1', 'SC-RM-1', '{}'::jsonb, '" + fp + "', 'OPEN')"));

                // DISMISSED still blocks duplicate fingerprint
                st.execute("UPDATE rm_intake_attention SET status = 'DISMISSED', resolved_by = '" + userId + "', resolved_at = NOW() WHERE id = '" + att1 + "'");
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO rm_intake_attention (id, reason_code, severity, rm_sc_id, sc_number, detail_json, fingerprint, status) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'SC_NUMBER_CLASH', 'ERROR', 'rm-uuid-1', 'SC-RM-1', '{}'::jsonb, '" + fp + "', 'OPEN')"));

                // RESOLVED allows opening a new card with the same fingerprint
                st.execute("UPDATE rm_intake_attention SET status = 'RESOLVED' WHERE id = '" + att1 + "'");
                st.execute("INSERT INTO rm_intake_attention (id, reason_code, severity, rm_sc_id, sc_number, detail_json, fingerprint, status) "
                        + "VALUES ('" + UUID.randomUUID() + "', 'SC_NUMBER_CLASH', 'ERROR', 'rm-uuid-1', 'SC-RM-1', '{}'::jsonb, '" + fp + "', 'OPEN')");

                // Invalid severity/status/resolved metadata rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO rm_intake_attention (id, reason_code, severity, rm_sc_id, detail_json, fingerprint, status) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'BLANK_PART_NAME', 'FATAL', 'rm-2', '{}'::jsonb, '" + fp + "', 'OPEN')"));
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO rm_intake_attention (id, reason_code, severity, rm_sc_id, detail_json, fingerprint, status) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'BLANK_PART_NAME', 'ERROR', 'rm-2', '{}'::jsonb, '" + fp + "', 'RESOLVED')"));

                // Dedupe also works when rm_sc_id is NULL (missing rmScId payloads)
                st.execute("INSERT INTO rm_intake_attention (id, reason_code, severity, rm_sc_id, detail_json, fingerprint, status) "
                        + "VALUES ('" + UUID.randomUUID() + "', 'MISSING_RM_SC_ID', 'ERROR', NULL, '{}'::jsonb, '" + fp + "', 'OPEN')");
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO rm_intake_attention (id, reason_code, severity, rm_sc_id, detail_json, fingerprint, status) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'MISSING_RM_SC_ID', 'ERROR', NULL, '{}'::jsonb, '" + fp + "', 'OPEN')"));

                // 7. sc_revisions: RM allows created_by NULL, MANUAL requires created_by, PROPOSED forbids applied_by/applied_at, gaps allowed
                st.execute("INSERT INTO sc_revisions (id, sc_id, revision_no, summary, created_by, rm_version, source, status, diff_json) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', 1, 'Proposed rev', NULL, 2, 'RM', 'PROPOSED', '{\"changes\":[]}'::jsonb)");
                st.execute("INSERT INTO sc_revisions (id, sc_id, revision_no, summary, created_by, rm_version, source, status, diff_json, applied_by, applied_at) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', 3, 'Applied rev with gap', NULL, 3, 'RM', 'APPLIED', '{}'::jsonb, '" + userId + "', NOW())");

                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_revisions (id, sc_id, revision_no, summary, created_by, source, status) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', 4, 'Manual no actor', NULL, 'MANUAL', 'APPLIED')"));
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_revisions (id, sc_id, revision_no, summary, created_by, source, status, applied_at) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + rmScId + "', 5, 'Proposed with applied_at', NULL, 'RM', 'PROPOSED', NOW())"));
            }

            Integer idxCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM pg_indexes WHERE schemaname = ? "
                            + "AND indexname IN ('uq_sc_headers_rm_sc_ref', 'uq_sc_products_sc_rm_item_half', "
                            + "'uq_rm_intake_attention_active_fp', 'idx_sc_revisions_sc_status', 'idx_rm_sc_registry_available')",
                    Integer.class, schema);
            assertEquals(5, idxCount);
        });
    }

    @Test
    void v026PreflightFailsLoudlyOnDuplicateOrBlankRmScRef() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();

        // Duplicate non-null rm_sc_ref
        assertPreflightFailure(cfg, "velan_v026_pf_dup", st -> {
            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DP26', 'Dept PF')");
            st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                    + "VALUES ('" + userId + "', 'User PF', 'userpf26', 'hash', 'EMPPF26', '" + deptId + "')");
            st.execute("INSERT INTO sc_headers (id, sc_number, source, status, rm_sc_ref, created_by) "
                    + "VALUES ('" + UUID.randomUUID() + "', 'SC-DUP-1', 'RM', 'DRAFT_INTAKE', 'dup-rm-ref-99', '" + userId + "')");
            st.execute("INSERT INTO sc_headers (id, sc_number, source, status, rm_sc_ref, created_by) "
                    + "VALUES ('" + UUID.randomUUID() + "', 'SC-DUP-2', 'RM', 'DRAFT_INTAKE', 'dup-rm-ref-99', '" + userId + "')");
        }, "dup-rm-ref-99");

        // Blank rm_sc_ref
        assertPreflightFailure(cfg, "velan_v026_pf_blk", st -> {
            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DB26', 'Dept PF2')");
            st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                    + "VALUES ('" + userId + "', 'User PF2', 'userpf26b', 'hash', 'EMPPF26B', '" + deptId + "')");
            st.execute("INSERT INTO sc_headers (id, sc_number, source, status, rm_sc_ref, created_by) "
                    + "VALUES ('" + UUID.randomUUID() + "', 'SC-BLK-1', 'RM', 'DRAFT_INTAKE', '   ', '" + userId + "')");
        }, "blank sc_headers.rm_sc_ref");
    }

    @FunctionalInterface
    private interface SqlSeeder {
        void seed(Statement st) throws SQLException;
    }

    private static void assertPreflightFailure(
            DatabaseTestSupport.DbConfig cfg,
            String prefix,
            SqlSeeder seeder,
            String expectedToken) throws Exception {
        DatabaseTestSupport.withIsolatedSchema(cfg, prefix, (conn, schema) -> {
            Flyway upToV025 = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("025")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load();
            upToV025.migrate();

            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
                seeder.seed(st);
            }

            Flyway toV026 = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load();

            FlywayException ex = assertThrows(FlywayException.class, toV026::migrate);
            String msg = collectMessages(ex);
            assertTrue(msg.contains("V026 preflight failed") && msg.contains(expectedToken),
                    "Expected V026 preflight error containing '" + expectedToken + "', got: " + msg);
        });
    }

    private static String collectMessages(Throwable t) {
        StringBuilder sb = new StringBuilder();
        Throwable cur = t;
        while (cur != null) {
            if (cur.getMessage() != null) {
                sb.append(cur.getMessage()).append(" | ");
            }
            cur = cur.getCause();
        }
        return sb.toString();
    }
}
