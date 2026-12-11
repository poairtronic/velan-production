package com.velan.production.shared.migration;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SeedRowIdCollisionTests {

    private static final Path MIGRATIONS_DIR = Path.of("src/main/resources/db/migration");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "'([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})'(?:::uuid)?");

    @Test
    void detectsNoLiteralSeedPrimaryKeyUuidCollisionsWithinSameTable() throws Exception {
        List<Path> migrations;
        try (var stream = Files.list(MIGRATIONS_DIR)) {
            migrations = stream
                    .filter(p -> p.getFileName().toString().endsWith(".sql"))
                    .sorted()
                    .toList();
        }

        Map<String, Map<String, String>> idsByTable = new HashMap<>();
        List<String> collisions = new ArrayList<>();

        for (Path migration : migrations) {
            String fileName = migration.getFileName().toString();
            String sql = Files.readString(migration);
            for (String statement : sql.split(";")) {
                String upper = statement.toUpperCase();
                if (!upper.contains("INSERT INTO")) {
                    continue;
                }
                String table = extractTable(statement);
                if (table == null) {
                    continue;
                }
                // Check literal UUIDs in VALUES / SELECT seed inserts
                if (table.equals("roles") || table.equals("units") || table.equals("role_permissions")) {
                    Matcher m = UUID_PATTERN.matcher(statement);
                    while (m.find()) {
                        String uuid = m.group(1).toLowerCase();
                        String prev = idsByTable
                                .computeIfAbsent(table, k -> new HashMap<>())
                                .putIfAbsent(uuid, fileName);
                        if (prev != null && !prev.equals(fileName)) {
                            collisions.add(table + " UUID " + uuid + " in " + fileName + " collides with " + prev);
                        }
                    }
                }
            }
        }

        assertTrue(collisions.isEmpty(), "Seed UUID collisions found:\n" + String.join("\n", collisions));
    }

    private static String extractTable(String statement) {
        Matcher m = Pattern.compile("INSERT\\s+INTO\\s+([a-zA-Z0-9_]+)", Pattern.CASE_INSENSITIVE).matcher(statement);
        return m.find() ? m.group(1).toLowerCase() : null;
    }
}
