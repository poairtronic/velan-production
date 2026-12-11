package com.velan.production.shared.persistence;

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
 * Offline audit that compares SQL string literals in {@code src/main/java} against
 * Flyway {@code CHECK (col IN (...))} constraints from {@code V001}..{@code V036}.
 *
 * <p>Checks:
 * <ul>
 *   <li>{@code alias.col = 'X'}, {@code alias.col <> 'X'}, {@code alias.col != 'X'}</li>
 *   <li>{@code alias.col IN ('A', 'B', ...)}</li>
 *   <li>{@code UPDATE table [alias] SET col = 'X'}</li>
 *   <li>{@code INSERT INTO table (cols) VALUES (...)} where literal values align with columns</li>
 * </ul>
 *
 * <p>Limits: Only checks static SQL text blocks and single-line SQL string constants where the
 * column/table is determinable; dynamic {@code StringBuilder} queries across helper methods and
 * parameterized {@code ?} bindings are outside static literal inspection. Does not replace the
 * consolidated Neon DB gate.
 */
class SqlLiteralCheckConstraintAuditTests {

    static final Map<String, String> ALLOW_LIST = Map.of(
            "JdbcOrderRepository.java",
            "Dynamic StringBuilder query fragments with variable placeholders (?)"
    );

    private static final Pattern MIGRATION_VERSION = Pattern.compile("^V(\\d+)__.*\\.sql$");
    private static final Pattern CREATE_TABLE = Pattern.compile(
            "CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?([a-z_]+)\\s*\\(",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ALTER_TABLE = Pattern.compile(
            "ALTER\\s+TABLE\\s+([a-z_]+)\\s+([^;]+);",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern DROP_CONSTRAINT = Pattern.compile(
            "DROP\\s+CONSTRAINT\\s+(?:IF\\s+EXISTS\\s+)?([a-z0-9_]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ADD_CHECK_IN = Pattern.compile(
            "(?:ADD\\s+(?:CONSTRAINT\\s+([a-z0-9_]+)\\s+)?)?CHECK\\s*\\(\\s*(?:[a-z_][a-z0-9_]*\\s+IS\\s+NULL\\s+OR\\s+)?([a-z_][a-z0-9_]*)\\s+IN\\s*\\(([^)]+)\\)\\s*\\)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern INLINE_COL_CHECK_IN = Pattern.compile(
            "^([a-z_][a-z0-9_]*)\\b.*?CHECK\\s*\\(\\s*([a-z_][a-z0-9_]*)\\s+IN\\s*\\(([^)]+)\\)\\s*\\)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SINGLE_QUOTED = Pattern.compile("'([^']*)'");

    private static final Pattern TEXT_BLOCK = Pattern.compile("\"\"\"\\s*\\R(.*?)\\s*\"\"\"", Pattern.DOTALL);
    private static final Pattern CTE_NAME = Pattern.compile("(?:WITH|,)\\s*([a-z_][a-z0-9_]*)\\s+AS\\s*\\(", Pattern.CASE_INSENSITIVE);
    private static final Pattern TABLE_ALIAS = Pattern.compile(
            "\\b(?:FROM|JOIN|UPDATE)\\s+([a-z_]+)(?:\\s+(?:AS\\s+)?([a-z_][a-z0-9_]*))?\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ALIAS_COL_EQ = Pattern.compile(
            "\\b([a-z_][a-z0-9_]*)\\.([a-z_][a-z0-9_]*)\\s*(?:=|<>|!=)\\s*'([^']*)'",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ALIAS_COL_IN = Pattern.compile(
            "\\b([a-z_][a-z0-9_]*)\\.([a-z_][a-z0-9_]*)\\s+(?:NOT\\s+)?IN\\s*\\(([^)]+)\\)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern UPDATE_HEAD = Pattern.compile(
            "UPDATE\\s+([a-z_]+)(?:\\s+(?:AS\\s+)?([a-z_][a-z0-9_]*))?\\s+SET\\s+(.*?)(?:\\bFROM\\b|\\bWHERE\\b|$)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SET_ASSIGN_LITERAL = Pattern.compile(
            "\\b([a-z_][a-z0-9_]*)\\s*=\\s*'([^']*)'",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern INSERT_VALUES = Pattern.compile(
            "INSERT\\s+INTO\\s+([a-z_]+)\\s*\\(([^)]+)\\)\\s*VALUES\\s*\\(([^;]+?)\\)(?:\\s+ON\\s+CONFLICT|\\s+RETURNING|;|$)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final Set<String> SQL_KEYWORDS = Set.of(
            "set", "where", "on", "join", "values", "select", "and", "or", "left", "right",
            "inner", "outer", "cross", "lateral", "group", "order", "limit", "offset", "returning", "as");

    @Test
    void allSqlLiteralsMatchMigrationCheckConstraints() throws IOException {
        Map<String, Map<String, Set<String>>> checkModel = buildCheckModelFromMigrations();
        assertTrue(checkModel.containsKey("pm_dispositions"), "Expected pm_dispositions CHECKs");
        assertTrue(checkModel.get("pm_dispositions").get("disposition").contains("RETURN_TO_EARLIER_OPERATION"));

        List<Path> javaFiles;
        try (var stream = Files.walk(Path.of("src/main/java"))) {
            javaFiles = stream
                    .filter(p -> p.toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }

        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles) {
            String fileName = file.getFileName().toString();
            if (ALLOW_LIST.containsKey(fileName)) {
                continue;
            }
            String src = Files.readString(file);
            Matcher tb = TEXT_BLOCK.matcher(src);
            while (tb.find()) {
                String sql = tb.group(1);
                if (looksLikeSql(sql)) {
                    auditSql(fileName, sql, checkModel, violations);
                }
            }
        }

        assertTrue(violations.isEmpty(),
                "SQL literal vs Flyway CHECK constraint mismatches:\n" + String.join("\n", violations));
    }

    @Test
    void auditDetectsOldReturnLiteralViolation() throws IOException {
        Map<String, Map<String, Set<String>>> checkModel = buildCheckModelFromMigrations();
        List<String> violations = new ArrayList<>();
        String oldSql = """
                UPDATE qc_exceptions qe
                SET status = 'RESOLVED', version = qe.version + 1
                FROM piece_operations po
                WHERE po.id = ANY(?)
                  AND EXISTS (
                      SELECT 1 FROM pm_dispositions pd
                      WHERE pd.qc_exception_id = qe.id AND pd.disposition = 'RETURN'
                  )
                """;
        auditSql("JdbcExceptionExecutionRepository.java", oldSql, checkModel, violations);
        assertTrue(violations.size() == 1
                        && violations.get(0).contains("pm_dispositions.disposition literal 'RETURN' is not in Flyway CHECK"),
                "Expected literal audit to fail on old 'RETURN' literal, got: " + violations);
    }

    static void auditSql(
            String fileName,
            String sql,
            Map<String, Map<String, Set<String>>> checkModel,
            List<String> violations) {
        Set<String> ctes = new LinkedHashSet<>();
        Matcher cteMatcher = CTE_NAME.matcher(sql);
        while (cteMatcher.find()) {
            ctes.add(cteMatcher.group(1).toLowerCase(Locale.ROOT));
        }

        Map<String, String> aliasToTable = new HashMap<>();
        Matcher tm = TABLE_ALIAS.matcher(sql);
        while (tm.find()) {
            String table = tm.group(1).toLowerCase(Locale.ROOT);
            if (ctes.contains(table) || !checkModel.containsKey(table)) {
                continue;
            }
            aliasToTable.put(table, table);
            String alias = tm.group(2);
            if (alias != null) {
                String lowerAlias = alias.toLowerCase(Locale.ROOT);
                if (!SQL_KEYWORDS.contains(lowerAlias)) {
                    aliasToTable.put(lowerAlias, table);
                }
            }
        }

        Matcher eq = ALIAS_COL_EQ.matcher(sql);
        while (eq.find()) {
            String alias = eq.group(1).toLowerCase(Locale.ROOT);
            String col = eq.group(2).toLowerCase(Locale.ROOT);
            String literal = eq.group(3);
            checkLiteral(fileName, aliasToTable.get(alias), col, literal, checkModel, violations);
        }

        Matcher in = ALIAS_COL_IN.matcher(sql);
        while (in.find()) {
            String alias = in.group(1).toLowerCase(Locale.ROOT);
            String col = in.group(2).toLowerCase(Locale.ROOT);
            String table = aliasToTable.get(alias);
            if (table == null) {
                continue;
            }
            Matcher lit = SINGLE_QUOTED.matcher(in.group(3));
            while (lit.find()) {
                checkLiteral(fileName, table, col, lit.group(1), checkModel, violations);
            }
        }

        Matcher upd = UPDATE_HEAD.matcher(sql);
        while (upd.find()) {
            String table = upd.group(1).toLowerCase(Locale.ROOT);
            String setBody = upd.group(3);
            Matcher assign = SET_ASSIGN_LITERAL.matcher(setBody);
            while (assign.find()) {
                String col = assign.group(1).toLowerCase(Locale.ROOT);
                String literal = assign.group(2);
                checkLiteral(fileName, table, col, literal, checkModel, violations);
            }
        }

        Matcher ins = INSERT_VALUES.matcher(sql);
        while (ins.find()) {
            String table = ins.group(1).toLowerCase(Locale.ROOT);
            Map<String, Set<String>> tableChecks = checkModel.get(table);
            if (tableChecks == null || tableChecks.isEmpty()) {
                continue;
            }
            List<String> cols = splitTopLevelCsv(ins.group(2));
            List<String> vals = splitTopLevelCsv(ins.group(3));
            if (cols.size() != vals.size()) {
                continue;
            }
            for (int i = 0; i < cols.size(); i++) {
                String col = cols.get(i).trim().toLowerCase(Locale.ROOT);
                String val = vals.get(i).trim();
                if (val.startsWith("'") && val.endsWith("'") && val.length() >= 2) {
                    checkLiteral(fileName, table, col, val.substring(1, val.length() - 1), checkModel, violations);
                }
            }
        }
    }

    private static void checkLiteral(
            String fileName,
            String table,
            String col,
            String literal,
            Map<String, Map<String, Set<String>>> checkModel,
            List<String> violations) {
        if (table == null) {
            return;
        }
        Map<String, Set<String>> cols = checkModel.get(table);
        if (cols == null) {
            return;
        }
        Set<String> allowed = cols.get(col);
        if (allowed != null && !allowed.contains(literal)) {
            violations.add(fileName + ": " + table + "." + col + " literal '" + literal
                    + "' is not in Flyway CHECK " + allowed);
        }
    }

    private static boolean looksLikeSql(String s) {
        String up = s.toUpperCase(Locale.ROOT);
        return up.contains("SELECT ") || up.contains("INSERT INTO ") || up.contains("UPDATE ") || up.contains("DELETE FROM ");
    }

    static Map<String, Map<String, Set<String>>> buildCheckModelFromMigrations() throws IOException {
        Path migDir = Path.of("src/main/resources/db/migration");
        List<Path> migrations;
        try (var stream = Files.list(migDir)) {
            migrations = stream
                    .filter(p -> MIGRATION_VERSION.matcher(p.getFileName().toString()).matches())
                    .sorted(Comparator.comparingInt(p -> {
                        Matcher m = MIGRATION_VERSION.matcher(p.getFileName().toString());
                        return m.find() ? Integer.parseInt(m.group(1)) : 0;
                    }))
                    .toList();
        }

        Map<String, Map<String, Set<String>>> model = new LinkedHashMap<>();
        Map<String, String[]> constraintIndex = new HashMap<>();

        for (Path mig : migrations) {
            String sql = stripSqlComments(Files.readString(mig));

            Matcher ct = CREATE_TABLE.matcher(sql);
            while (ct.find()) {
                String table = ct.group(1).toLowerCase(Locale.ROOT);
                String body = extractBalancedParens(sql, ct.end() - 1);
                if (body == null) {
                    continue;
                }
                Map<String, Set<String>> tableChecks = model.computeIfAbsent(table, k -> new LinkedHashMap<>());
                for (String item : splitTopLevelCsv(body)) {
                    String trimmed = item.trim();
                    Matcher colCheck = INLINE_COL_CHECK_IN.matcher(trimmed);
                    if (colCheck.find()) {
                        String col = colCheck.group(2).toLowerCase(Locale.ROOT);
                        Set<String> vals = extractQuotedLiterals(colCheck.group(3));
                        tableChecks.put(col, vals);
                        constraintIndex.put(table + "_" + col + "_check", new String[]{table, col});
                    } else {
                        Matcher tblCheck = ADD_CHECK_IN.matcher(trimmed);
                        if (tblCheck.find()) {
                            String cName = tblCheck.group(1);
                            String col = tblCheck.group(2).toLowerCase(Locale.ROOT);
                            Set<String> vals = extractQuotedLiterals(tblCheck.group(3));
                            tableChecks.put(col, vals);
                            if (cName != null) {
                                constraintIndex.put(cName.toLowerCase(Locale.ROOT), new String[]{table, col});
                            }
                        }
                    }
                }
            }

            Matcher at = ALTER_TABLE.matcher(sql);
            while (at.find()) {
                String table = at.group(1).toLowerCase(Locale.ROOT);
                String body = at.group(2);
                Map<String, Set<String>> tableChecks = model.computeIfAbsent(table, k -> new LinkedHashMap<>());

                Matcher drop = DROP_CONSTRAINT.matcher(body);
                while (drop.find()) {
                    String cName = drop.group(1).toLowerCase(Locale.ROOT);
                    String[] target = constraintIndex.remove(cName);
                    if (target != null && model.containsKey(target[0])) {
                        model.get(target[0]).remove(target[1]);
                    }
                }

                Matcher add = ADD_CHECK_IN.matcher(body);
                while (add.find()) {
                    String cName = add.group(1);
                    String col = add.group(2).toLowerCase(Locale.ROOT);
                    Set<String> vals = extractQuotedLiterals(add.group(3));
                    tableChecks.put(col, vals);
                    if (cName != null) {
                        constraintIndex.put(cName.toLowerCase(Locale.ROOT), new String[]{table, col});
                    }
                }
            }
        }
        return model;
    }

    private static Set<String> extractQuotedLiterals(String inClause) {
        Set<String> vals = new LinkedHashSet<>();
        Matcher m = SINGLE_QUOTED.matcher(inClause);
        while (m.find()) {
            vals.add(m.group(1));
        }
        return vals;
    }

    private static String stripSqlComments(String sql) {
        return sql.replaceAll("(?m)--.*$", "");
    }

    private static String extractBalancedParens(String s, int openIdx) {
        if (openIdx < 0 || openIdx >= s.length() || s.charAt(openIdx) != '(') {
            return null;
        }
        int depth = 0;
        boolean inQuote = false;
        for (int i = openIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'') {
                inQuote = !inQuote;
            } else if (!inQuote) {
                if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                    if (depth == 0) {
                        return s.substring(openIdx + 1, i);
                    }
                }
            }
        }
        return null;
    }

    private static List<String> splitTopLevelCsv(String s) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        boolean inQuote = false;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'') {
                inQuote = !inQuote;
            } else if (!inQuote) {
                if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                } else if (c == ',' && depth == 0) {
                    out.add(s.substring(start, i));
                    start = i + 1;
                }
            }
        }
        if (start < s.length()) {
            out.add(s.substring(start));
        }
        return out;
    }
}
