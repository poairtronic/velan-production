package com.velan.production.execution.api;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * Q36-3: Blocks mutations on a DELIVERED Size Card with HTTP 409 SC_DELIVERED.
 */
@Component
public class SizeCardDeliveredGuard {

    private final JdbcTemplate jdbcTemplate;

    public SizeCardDeliveredGuard(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void assertNotDelivered(UUID scId) {
        if (scId == null) {
            return;
        }
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sc_completion_summaries WHERE sc_id = ? AND lifecycle_stage = 'DELIVERED'",
                Integer.class,
                scId);
        if (count != null && count > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SC_DELIVERED");
        }
    }
}
