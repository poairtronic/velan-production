package com.velan.production.shared.persistence;

import com.velan.production.quality.api.domain.EcrDeliveryStatus;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Static offline audit of SQL column names and NOT NULL INSERT requirements against the Flyway
 * migration schema model (V001-V037).
 *
 * <p>Limits: This audit reduces schema-drift risk offline, but does NOT replace the consolidated
 * Neon DB gate — it does not execute SQL against Postgres or verify runtime types, CHECK/FK
 * constraints, triggers, or dynamic string-concatenated queries built across multiple helpers.
 */
class SchemaColumnAuditTests {

    private static final Set<String> AUDITED_TABLES = Set.of(
            "operation_parameters",
            "parameters",
            "sc_product_step_parameters",
            "sc_product_dynamic_values",
            "sc_product_template_steps",
            "piece_operations",
            "pieces",
            "piece_events",
            "qc_exceptions",
            "pm_dispositions",
            "piece_replacement_lineage",
            "qc_inspections",
            "measurement_values",
            "rm_intake_attention",
            "vendor_dc_trackers",
            "notifications",
            "notification_recipients",
            "notification_policy_rules",
            "user_notification_overrides",
            "email_event_settings",
            "email_outbox"
    );

    private static final Pattern MIGRATION_VERSION = Pattern.compile("^V(\\d+)__.*\\.sql$");
    private static final Pattern CREATE_TABLE = Pattern.compile(
            "CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?([a-z_]+)\\s*\\(",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ALTER_TABLE = Pattern.compile(
            "ALTER\\s+TABLE\\s+([a-z_]+)\\s+([^;]+);",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern ADD_COLUMN = Pattern.compile(
            "ADD\\s+COLUMN\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?([a-z_]+)\\s+([^,]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern RENAME_COLUMN = Pattern.compile(
            "RENAME\\s+COLUMN\\s+([a-z_]+)\\s+TO\\s+([a-z_]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DROP_COLUMN = Pattern.compile(
            "DROP\\s+COLUMN\\s+(?:IF\\s+EXISTS\\s+)?([a-z_]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DROP_NOT_NULL = Pattern.compile(
            "ALTER\\s+COLUMN\\s+([a-z_]+)\\s+DROP\\s+NOT\\s+NULL",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SET_NOT_NULL = Pattern.compile(
            "ALTER\\s+COLUMN\\s+([a-z_]+)\\s+SET\\s+NOT\\s+NULL",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern TEXT_BLOCK = Pattern.compile("\"\"\"\\s*\\R(.*?)\\s*\"\"\"", Pattern.DOTALL);
    private static final Pattern INSERT_PATTERN = Pattern.compile(
            "INSERT\\s+INTO\\s+([a-z_]+)\\s*\\(([^)]+)\\)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern UPDATE_PATTERN = Pattern.compile(
            "UPDATE\\s+([a-z_]+)(?:\\s+(?:AS\\s+)?([a-z_]+))?\\s+SET\\s+(.*?)(?:\\bFROM\\b|\\bWHERE\\b|$)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TABLE_ALIAS = Pattern.compile(
            "\\b(?:FROM|JOIN|UPDATE)\\s+([a-z_]+)\\s+(?:AS\\s+)?([a-z_][a-z0-9_]*)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ALIAS_COL = Pattern.compile("\\b([a-z_][a-z0-9_]*)\\.([a-z_][a-z0-9_]*)\\b");

    static final class TableSchema {
        final Set<String> columns = new LinkedHashSet<>();
        final Set<String> notNullNoDefault = new LinkedHashSet<>();
    }

    @Test
    void phase29And30RepositoriesMatchMigrationColumnModel() throws IOException {
        Map<String, TableSchema> schema = buildSchemaFromMigrations();
        for (String table : AUDITED_TABLES) {
            assertTrue(schema.containsKey(table), "Expected migration schema for table " + table);
        }

        List<Path> repoFiles = List.of(
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcExceptionExecutionRepository.java"),
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcQcExceptionRepository.java"),
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcQcExecutionRepository.java"),
                Path.of("src/main/java/com/velan/production/integration/internal/infrastructure/JdbcEcrExceptionPayloadQuery.java"),
                Path.of("src/main/java/com/velan/production/integration/internal/infrastructure/JdbcEcrOutboxEnqueueRepository.java"),
                Path.of("src/main/java/com/velan/production/integration/internal/infrastructure/EcrExceptionEnqueueSweepJob.java"),
                Path.of("src/main/java/com/velan/production/integration/internal/infrastructure/JdbcOutboxEventStore.java"),
                Path.of("src/main/java/com/velan/production/integration/internal/infrastructure/JdbcEcrAttentionQueryRepository.java"),
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcReplacementReleaseRepository.java"),
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcContinueExecutionRepository.java")
        );

        List<String> errors = new ArrayList<>();
        for (Path file : repoFiles) {
            String src = Files.readString(file);
            String fileName = file.getFileName().toString();
            for (String sql : extractSqlBlocks(src)) {
                auditSqlStatement(fileName, sql, schema, errors);
            }
        }

        assertTrue(errors.isEmpty(), "Schema column audit failures:\n - " + String.join("\n - ", errors));
    }

    @Test
    void v037AddsEcrColumnsMatchingEcrDeliveryStatusAndOutboxUniqueIndex() throws IOException {
        Map<String, TableSchema> schema = buildSchemaFromMigrations();
        TableSchema qcExceptions = schema.get("qc_exceptions");
        assertTrue(qcExceptions != null, "Expected qc_exceptions in schema");

        List<String> expectedCols = List.of(
                "ecr_outbox_event_id",
                "ecr_status",
                "ecr_report_number",
                "ecr_report_id",
                "ecr_sent_at");
        for (String col : expectedCols) {
            assertTrue(qcExceptions.columns.contains(col), "V037 missing column on qc_exceptions: " + col);
            assertTrue(!qcExceptions.notNullNoDefault.contains(col), "V037 column must be nullable: " + col);
        }

        // Verify V037 does not ADD COLUMN for any column already created in V001-V036,
        // and only DROPs constraints that actually exist in V001-V036.
        Path migrationsDir = Path.of("src/main/resources/db/migration");
        StringBuilder earlierSql = new StringBuilder();
        try (var stream = Files.list(migrationsDir)) {
            List<Path> earlier = stream
                    .filter(p -> {
                        Matcher m = MIGRATION_VERSION.matcher(p.getFileName().toString());
                        return m.matches() && Integer.parseInt(m.group(1)) < 37;
                    })
                    .sorted(Comparator.comparingInt(p -> {
                        Matcher m = MIGRATION_VERSION.matcher(p.getFileName().toString());
                        m.matches();
                        return Integer.parseInt(m.group(1));
                    }))
                    .toList();
            for (Path p : earlier) {
                earlierSql.append(Files.readString(p)).append('\n');
            }
        }
        String earlierAll = earlierSql.toString().toLowerCase(Locale.ROOT);

        String v037 = Files.readString(
                Path.of("src/main/resources/db/migration/V037__phase31_ecr_outbox_wiring.sql"));

        Matcher dropConstraint = Pattern.compile(
                "DROP\\s+CONSTRAINT\\s+(?:IF\\s+EXISTS\\s+)?([a-z_][a-z0-9_]*)",
                Pattern.CASE_INSENSITIVE).matcher(v037);
        while (dropConstraint.find()) {
            String cname = dropConstraint.group(1).toLowerCase(Locale.ROOT);
            assertTrue(
                    earlierAll.contains(cname),
                    "V037 drops constraint '" + cname + "' which does not exist in V001-V036");
        }

        Matcher addCol = ADD_COLUMN.matcher(v037);
        while (addCol.find()) {
            String col = addCol.group(1).toLowerCase(Locale.ROOT);
            assertTrue(
                    !"ecr_status".equals(col) && !"ecr_reference".equals(col) && !"ecr_report_number".equals(col),
                    "V037 must not ADD COLUMN for pre-existing or renamed column '" + col + "'");
        }

        assertTrue(
                !qcExceptions.columns.contains("ecr_reference"),
                "ecr_reference must be renamed to ecr_report_number by V037");

        for (Path javaFile : List.of(
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcExceptionExecutionRepository.java"),
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcQcExceptionRepository.java"),
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcQcExecutionRepository.java"),
                Path.of("src/main/java/com/velan/production/integration/internal/infrastructure/JdbcEcrExceptionPayloadQuery.java"),
                Path.of("src/main/java/com/velan/production/integration/internal/infrastructure/JdbcEcrOutboxEnqueueRepository.java"),
                Path.of("src/main/java/com/velan/production/integration/internal/infrastructure/EcrExceptionEnqueueSweepJob.java"),
                Path.of("src/main/java/com/velan/production/integration/internal/infrastructure/JdbcOutboxEventStore.java"),
                Path.of("src/main/java/com/velan/production/integration/internal/infrastructure/JdbcEcrAttentionQueryRepository.java"),
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcReplacementReleaseRepository.java"),
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcContinueExecutionRepository.java"))) {
            String javaSrc = Files.readString(javaFile);
            for (String sql : extractSqlBlocks(javaSrc)) {
                assertTrue(
                        !sql.toLowerCase(Locale.ROOT).contains("ecr_reference"),
                        javaFile.getFileName() + " SQL must not reference legacy ecr_reference after V037");
            }
        }

        assertTrue(
                v037.contains("uq_outbox_events_ecr_exception_raised")
                        && v037.contains("WHERE event_type = 'ECR_EXCEPTION_RAISED'"),
                "V037 must define partial unique index on outbox_events for ECR_EXCEPTION_RAISED");

        Matcher checkMatcher = Pattern.compile(
                "ADD\\s+CONSTRAINT\\s+chk_qc_exceptions_ecr_status.*?IN\\s*\\(([^)]+)\\)",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(v037);
        assertTrue(checkMatcher.find(), "V037 must define chk_qc_exceptions_ecr_status IN (...)");

        Set<String> checkValues = new LinkedHashSet<>();
        Matcher literalMatcher = Pattern.compile("'([A-Z_]+)'").matcher(checkMatcher.group(1));
        while (literalMatcher.find()) {
            checkValues.add(literalMatcher.group(1));
        }
        Set<String> enumValues = new LinkedHashSet<>();
        for (EcrDeliveryStatus status : EcrDeliveryStatus.values()) {
            enumValues.add(status.name());
        }
        assertTrue(
                checkValues.equals(enumValues),
                "EcrDeliveryStatus " + enumValues + " must equal V037 CHECK " + checkValues);
    }

    private static void auditSqlStatement(
            String fileName,
            String sql,
            Map<String, TableSchema> schema,
            List<String> errors) {
        // (a) & (b) INSERT INTO table (cols)
        Matcher ins = INSERT_PATTERN.matcher(sql);
        while (ins.find()) {
            String table = ins.group(1).toLowerCase(Locale.ROOT);
            TableSchema ts = schema.get(table);
            if (ts == null) {
                continue;
            }
            List<String> cols = splitCommaTrimmed(ins.group(2));
            for (String col : cols) {
                if (!ts.columns.contains(col)) {
                    errors.add(fileName + ": INSERT into " + table + " references unknown column '" + col + "'");
                }
            }
            for (String req : ts.notNullNoDefault) {
                if (!cols.contains(req)) {
                    errors.add(fileName + ": INSERT into " + table + " omits NOT NULL column '" + req + "'");
                }
            }
        }

        // (a) UPDATE table SET col = ...
        Matcher upd = UPDATE_PATTERN.matcher(sql);
        while (upd.find()) {
            String table = upd.group(1).toLowerCase(Locale.ROOT);
            TableSchema ts = schema.get(table);
            if (ts == null) {
                continue;
            }
            String setClause = upd.group(3);
            for (String assign : splitTopLevelCommas(setClause)) {
                int eq = assign.indexOf('=');
                if (eq > 0) {
                    String lhs = assign.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                    if (lhs.contains(".")) {
                        lhs = lhs.substring(lhs.indexOf('.') + 1);
                    }
                    if (!lhs.isEmpty() && lhs.matches("[a-z_][a-z0-9_]*") && !ts.columns.contains(lhs)) {
                        errors.add(fileName + ": UPDATE " + table + " SET references unknown column '" + lhs + "'");
                    }
                }
            }
        }

        // (c) alias.column and table.column checks against all tables in V001-V037
        Map<String, String> aliasToTable = new HashMap<>();
        Matcher aliasMatcher = TABLE_ALIAS.matcher(sql);
        while (aliasMatcher.find()) {
            String tbl = aliasMatcher.group(1).toLowerCase(Locale.ROOT);
            String alias = aliasMatcher.group(2).toLowerCase(Locale.ROOT);
            if (schema.containsKey(tbl) && !Set.of("set", "where", "on", "join", "values", "select").contains(alias)) {
                aliasToTable.put(alias, tbl);
            }
        }
        Matcher colRef = ALIAS_COL.matcher(sql);
        while (colRef.find()) {
            String alias = colRef.group(1).toLowerCase(Locale.ROOT);
            String col = colRef.group(2).toLowerCase(Locale.ROOT);
            String tbl = aliasToTable.get(alias);
            if (tbl == null && schema.containsKey(alias)) {
                tbl = alias;
            }
            if (tbl != null) {
                TableSchema ts = schema.get(tbl);
                if (ts != null && !ts.columns.contains(col)) {
                    errors.add(fileName + ": " + alias + "." + col + " resolves to " + tbl + " which has no column '" + col + "'");
                }
            }
        }
    }

    @Test
    void catchesNonExistentColumnOnNonCoreTableLikeScHeadersPoNumber() throws IOException {
        Map<String, TableSchema> schema = buildSchemaFromMigrations();
        List<String> errors = new ArrayList<>();
        auditSqlStatement(
                "SyntheticTest.java",
                "SELECT sh.po_number FROM sc_headers sh WHERE sh.id = ?",
                schema,
                errors);
        assertTrue(
                errors.stream().anyMatch(e -> e.contains("sc_headers") && e.contains("po_number")),
                "Expected audit to catch sh.po_number on sc_headers, got: " + errors);
    }

    private static List<String> extractSqlBlocks(String javaSrc) {
        List<String> sqls = new ArrayList<>();
        Matcher m = TEXT_BLOCK.matcher(javaSrc);
        while (m.find()) {
            String block = m.group(1);
            String upper = block.toUpperCase(Locale.ROOT);
            if (upper.contains("SELECT ") || upper.contains("INSERT INTO ") || upper.contains("UPDATE ")) {
                sqls.add(block);
            }
        }
        return sqls;
    }

    private static Map<String, TableSchema> buildSchemaFromMigrations() throws IOException {
        Path migDir = Path.of("src/main/resources/db/migration");
        List<Path> migrations = Files.list(migDir)
                .filter(p -> MIGRATION_VERSION.matcher(p.getFileName().toString()).matches())
                .sorted(Comparator.comparingInt(p -> {
                    Matcher m = MIGRATION_VERSION.matcher(p.getFileName().toString());
                    m.matches();
                    return Integer.parseInt(m.group(1));
                }))
                .toList();

        Map<String, TableSchema> schema = new LinkedHashMap<>();
        for (Path mig : migrations) {
            String raw = Files.readString(mig);
            String sql = raw.replaceAll("--[^\\r\\n]*", "");

            // CREATE TABLE
            Matcher ct = CREATE_TABLE.matcher(sql);
            while (ct.find()) {
                String table = ct.group(1).toLowerCase(Locale.ROOT);
                int bodyStart = ct.end();
                int bodyEnd = findMatchingParen(sql, bodyStart - 1);
                if (bodyEnd > bodyStart) {
                    TableSchema ts = schema.computeIfAbsent(table, k -> new TableSchema());
                    parseCreateTableBody(sql.substring(bodyStart, bodyEnd), ts);
                }
            }

            // ALTER TABLE
            Matcher at = ALTER_TABLE.matcher(sql);
            while (at.find()) {
                String table = at.group(1).toLowerCase(Locale.ROOT);
                TableSchema ts = schema.get(table);
                if (ts == null) {
                    continue;
                }
                String body = at.group(2);
                Matcher add = ADD_COLUMN.matcher(body);
                while (add.find()) {
                    String col = add.group(1).toLowerCase(Locale.ROOT);
                    String def = add.group(2).toUpperCase(Locale.ROOT);
                    ts.columns.add(col);
                    if (def.contains("NOT NULL") && !def.contains("DEFAULT")) {
                        ts.notNullNoDefault.add(col);
                    }
                }
                Matcher ren = RENAME_COLUMN.matcher(body);
                while (ren.find()) {
                    String from = ren.group(1).toLowerCase(Locale.ROOT);
                    String to = ren.group(2).toLowerCase(Locale.ROOT);
                    if (ts.columns.remove(from)) {
                        ts.columns.add(to);
                    }
                    if (ts.notNullNoDefault.remove(from)) {
                        ts.notNullNoDefault.add(to);
                    }
                }
                Matcher drop = DROP_COLUMN.matcher(body);
                while (drop.find()) {
                    String col = drop.group(1).toLowerCase(Locale.ROOT);
                    ts.columns.remove(col);
                    ts.notNullNoDefault.remove(col);
                }
                Matcher dropNn = DROP_NOT_NULL.matcher(body);
                while (dropNn.find()) {
                    ts.notNullNoDefault.remove(dropNn.group(1).toLowerCase(Locale.ROOT));
                }
                Matcher setNn = SET_NOT_NULL.matcher(body);
                while (setNn.find()) {
                    ts.notNullNoDefault.add(setNn.group(1).toLowerCase(Locale.ROOT));
                }
            }
        }
        return schema;
    }

    private static void parseCreateTableBody(String body, TableSchema ts) {
        for (String line : splitTopLevelCommas(body)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String upper = trimmed.toUpperCase(Locale.ROOT);
            if (upper.startsWith("CONSTRAINT ") || upper.startsWith("PRIMARY KEY")
                    || upper.startsWith("UNIQUE ") || upper.startsWith("UNIQUE(")
                    || upper.startsWith("FOREIGN KEY") || upper.startsWith("CHECK ")
                    || upper.startsWith("CHECK(")) {
                continue;
            }
            int space = trimmed.indexOf(' ');
            if (space <= 0) {
                continue;
            }
            String col = trimmed.substring(0, space).trim().toLowerCase(Locale.ROOT);
            ts.columns.add(col);
            if (upper.contains("NOT NULL") && !upper.contains("DEFAULT ")) {
                ts.notNullNoDefault.add(col);
            }
        }
    }

    private static int findMatchingParen(String s, int openIdx) {
        int depth = 0;
        for (int i = openIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static List<String> splitCommaTrimmed(String s) {
        List<String> out = new ArrayList<>();
        for (String part : s.split(",")) {
            String c = part.trim().toLowerCase(Locale.ROOT);
            if (!c.isEmpty()) {
                out.add(c);
            }
        }
        return out;
    }

    private static List<String> splitTopLevelCommas(String s) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth = Math.max(0, depth - 1);
            else if (c == ',' && depth == 0) {
                out.add(s.substring(start, i));
                start = i + 1;
            }
        }
        out.add(s.substring(start));
        return out;
    }
}
