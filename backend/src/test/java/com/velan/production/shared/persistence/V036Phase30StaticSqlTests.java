package com.velan.production.shared.persistence;

import com.velan.production.execution.internal.domain.PieceStatus;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V036Phase30StaticSqlTests {

    private static final Pattern STATUS_IN_BLOCK = Pattern.compile(
            "ADD CONSTRAINT chk_pieces_status\\s+CHECK\\s*\\(status IN\\s*\\(([^)]+)\\)\\)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern QUOTED_VALUE = Pattern.compile("'([^']+)'");

    @Test
    void v036DefinesExactPieceStatusesAndPhase30SchemaChanges() throws IOException {
        String sql;
        try (InputStream in = getClass().getResourceAsStream("/db/migration/V036__phase_30_reject_and_restart.sql")) {
            assertNotNull(in, "V036__phase_30_reject_and_restart.sql must exist on classpath");
            sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        Matcher blockMatcher = STATUS_IN_BLOCK.matcher(sql);
        assertTrue(blockMatcher.find(), "Expected chk_pieces_status CHECK (status IN (...)) in V036");

        Set<String> sqlStatuses = new HashSet<>();
        Matcher valueMatcher = QUOTED_VALUE.matcher(blockMatcher.group(1));
        while (valueMatcher.find()) {
            sqlStatuses.add(valueMatcher.group(1));
        }

        Set<String> enumStatuses = Arrays.stream(PieceStatus.values())
                .map(s -> s.name())
                .collect(Collectors.toSet());
        assertEquals(enumStatuses, sqlStatuses, "V036 chk_pieces_status must match PieceStatus enum values");

        assertTrue(sql.contains("replacement_piece_id"), "Expected replacement_piece_id column in V036");
        assertTrue(sql.contains("fk_qc_exceptions_replacement_piece"), "Expected FK fk_qc_exceptions_replacement_piece in V036");
        assertTrue(sql.contains("lineage_depth"), "Expected lineage_depth column in V036");
        assertTrue(sql.contains("CHECK (lineage_depth >= 1)"), "Expected CHECK (lineage_depth >= 1) in V036");
    }
}
