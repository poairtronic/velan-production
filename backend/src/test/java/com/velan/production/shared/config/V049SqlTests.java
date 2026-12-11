package com.velan.production.shared.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class V049SqlTests {

    @Test
    void v049ContainsPreflightPackedAtDeliveredAtCheckAndPurgeSc() throws Exception {
        String sql = Files.readString(Path.of(
                "src/main/resources/db/migration/V049__option_b_packed_and_delivered_columns.sql"));
        assertTrue(sql.contains("V049 preflight failed"), "preflight must be present");
        assertTrue(sql.contains("ADD COLUMN IF NOT EXISTS packed_at TIMESTAMPTZ NULL"), "packed_at must be added");
        assertFalse(sql.contains("ADD COLUMN IF NOT EXISTS packed "), "must not add boolean packed column");
        assertTrue(sql.contains("ADD COLUMN IF NOT EXISTS delivered_at TIMESTAMPTZ NULL"), "delivered_at must be added");
        assertTrue(sql.contains("chk_sc_completion_delivered_at"), "CHECK constraint must be present");
        assertTrue(sql.contains("CREATE OR REPLACE FUNCTION purge_sc"), "purge_sc must be present");
        assertTrue(sql.contains("sc_completion_summaries"), "purge_sc must delete sc_completion_summaries");
    }
}
