package com.velan.production.order.internal.domain;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductNameNormalizerTests {

    @Test
    void normalizesCaseTabsAndMultipleSpaces() {
        assertEquals("apggatevalve", ProductNameNormalizer.normalize("  APG   Gate\tValve \n "));
        assertEquals("", ProductNameNormalizer.normalize(null));
        assertEquals("", ProductNameNormalizer.normalize("   \t  "));
        assertTrue(ProductNameNormalizer.matches("APG-100 Flange", " apg-100\tflange "));
        assertFalse(ProductNameNormalizer.matches("   ", "   "));
    }

    @Test
    void matchesPostgresRegexpReplaceExpression() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_norm_parity", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            List<String> samples = List.of(
                    "APG Gate Valve",
                    "  apg   gate\tvalve ",
                    "SRG-200\nBody",
                    "Check   Valve  #1",
                    "UPPER_lower 123");
            for (String sample : samples) {
                String sqlNormalized = jdbc.queryForObject(
                        "SELECT LOWER(REGEXP_REPLACE(?, '\\s+', '', 'g'))",
                        String.class,
                        sample);
                assertEquals(sqlNormalized, ProductNameNormalizer.normalize(sample),
                        "Parity mismatch for sample: " + sample);
            }
        });
    }
}
