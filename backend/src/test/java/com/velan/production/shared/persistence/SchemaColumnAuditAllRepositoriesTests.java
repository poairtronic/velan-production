package com.velan.production.shared.persistence;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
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
 * Generalized offline schema-column audit across ALL SQL-bearing classes under {@code src/main/java}.
 *
 * <p>Builds the full table/column/NOT NULL model from all Flyway migrations (V001-V036) and checks:
 * (a) INSERT/UPDATE column names exist, (b) NOT NULL columns without DEFAULT are supplied on INSERT,
 * and (c) alias.column references resolve when the alias maps to a known migration table (excluding
 * CTEs, unnest/derived-table aliases, and SQL functions).
 *
 * <p>Limits: Reduces schema-drift risk offline, but does NOT replace the consolidated Neon DB gate.
 */
class SchemaColumnAuditAllRepositoriesTests {

    record AllowListEntry(String fileName, String reason) {
    }

    static final Map<String, String> ALLOW_LIST = Map.of(
            "JdbcImportBatchRepository.java",
            "Uses dynamic string-concatenated INSERT/UPDATE helpers across multi-line StringBuilder fragments",
            "JdbcOrderRepository.java",
            "Uses dynamic StringBuilder multi-row INSERTs and conditional WHERE clauses built across helpers"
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
    private static final Pattern CTE_NAME = Pattern.compile("(?:WITH|,)\\s*([a-z_][a-z0-9_]*)\\s+AS\\s*\\(", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNNEST_OR_VALUES_ALIAS = Pattern.compile("\\bAS\\s+([a-z_][a-z0-9_]*)\\s*\\(", Pattern.CASE_INSENSITIVE);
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

    private static final Set<String> SQL_KEYWORDS = Set.of(
            "set", "where", "on", "join", "values", "select", "and", "or", "left", "right",
            "inner", "outer", "cross", "lateral", "group", "order", "limit", "offset", "returning");

    static final class TableSchema {
        final Set<String> columns = new LinkedHashSet<>();
        final Set<String> notNullNoDefault = new LinkedHashSet<>();
    }

    @Test
    void allRepositoriesMatchMigrationColumnModel() throws IOException {
        Map<String, TableSchema> schema = buildAllTablesSchemaFromMigrations();
        List<Path> sqlFiles;
        try (var stream = Files.walk(Path.of("src/main/java"))) {
            sqlFiles = stream
                    .filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> {
                        try {
                            String c = Files.readString(p);
                            return c.contains("JdbcTemplate") || c.contains("NamedParameterJdbcTemplate")
                                    || c.contains("@Query") || c.contains("INSERT INTO ") || c.contains("UPDATE ");
                        } catch (IOException e) {
                            return false;
                        }
                    })
                    .sorted()
                    .toList();
        }

        assertTrue(!sqlFiles.isEmpty(), "Expected SQL-bearing classes under src/main/java");
        List<String> errors = new ArrayList<>();
        for (Path file : sqlFiles) {
            String fileName = file.getFileName().toString();
            if (ALLOW_LIST.containsKey(fileName)) {
                continue;
            }
            String src = Files.readString(file);
            for (String sql : extractSqlBlocks(src)) {
                auditSqlStatement(fileName, sql, schema, errors);
            }
        }

        assertTrue(errors.isEmpty(), "Schema column audit failures across repositories:\n - " + String.join("\n - ", errors));
    }

    private static void auditSqlStatement(
            String fileName,
            String sql,
            Map<String, TableSchema> schema,
            List<String> errors) {
        // Collect CTE and unnest/derived aliases so they are never treated as real tables
        Set<String> derivedAliases = new HashSet<>();
        Matcher cte = CTE_NAME.matcher(sql);
        while (cte.find()) {
            derivedAliases.add(cte.group(1).toLowerCase(Locale.ROOT));
        }
        Matcher ua = UNNEST_OR_VALUES_ALIAS.matcher(sql);
        while (ua.find()) {
            derivedAliases.add(ua.group(1).toLowerCase(Locale.ROOT));
        }

        Matcher ins = INSERT_PATTERN.matcher(sql);
        while (ins.find()) {
            String table = ins.group(1).toLowerCase(Locale.ROOT);
            TableSchema ts = schema.get(table);
            if (ts == null || derivedAliases.contains(table)) {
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

        Matcher upd = UPDATE_PATTERN.matcher(sql);
        while (upd.find()) {
            String table = upd.group(1).toLowerCase(Locale.ROOT);
            TableSchema ts = schema.get(table);
            if (ts == null || derivedAliases.contains(table)) {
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

        Map<String, String> aliasToTable = new HashMap<>();
        Matcher aliasMatcher = TABLE_ALIAS.matcher(sql);
        while (aliasMatcher.find()) {
            String tbl = aliasMatcher.group(1).toLowerCase(Locale.ROOT);
            String alias = aliasMatcher.group(2).toLowerCase(Locale.ROOT);
            if (schema.containsKey(tbl) && !derivedAliases.contains(tbl) && !SQL_KEYWORDS.contains(alias)) {
                aliasToTable.put(alias, tbl);
            }
        }
        Matcher colRef = ALIAS_COL.matcher(sql);
        while (colRef.find()) {
            String alias = colRef.group(1).toLowerCase(Locale.ROOT);
            String col = colRef.group(2).toLowerCase(Locale.ROOT);
            if (derivedAliases.contains(alias)) {
                continue;
            }
            String tbl = aliasToTable.get(alias);
            if (tbl != null) {
                TableSchema ts = schema.get(tbl);
                if (ts != null && !ts.columns.contains(col)) {
                    errors.add(fileName + ": " + alias + "." + col + " resolves to " + tbl + " which has no column '" + col + "'");
                }
            }
        }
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

    private static Map<String, TableSchema> buildAllTablesSchemaFromMigrations() throws IOException {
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
            String sql = Files.readString(mig).replaceAll("--[^\\r\\n]*", "");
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
                    if (ts.columns.remove(from)) ts.columns.add(to);
                    if (ts.notNullNoDefault.remove(from)) ts.notNullNoDefault.add(to);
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
            if (trimmed.isEmpty()) continue;
            String upper = trimmed.toUpperCase(Locale.ROOT);
            if (upper.startsWith("CONSTRAINT ") || upper.startsWith("PRIMARY KEY")
                    || upper.startsWith("UNIQUE ") || upper.startsWith("UNIQUE(")
                    || upper.startsWith("FOREIGN KEY") || upper.startsWith("CHECK ")
                    || upper.startsWith("CHECK(")) {
                continue;
            }
            int space = trimmed.indexOf(' ');
            if (space <= 0) continue;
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
            if (!c.isEmpty()) out.add(c);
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
