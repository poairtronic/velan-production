package com.velan.production.execution.api;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collection;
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

    @Autowired
    public SizeCardDeliveredGuard(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null;
    }

    public void assertNotDelivered(UUID scId) {
        if (scId == null || jdbcTemplate == null) {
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

    public void assertNoneDelivered(Collection<UUID> scIds) {
        if (scIds == null || scIds.isEmpty() || jdbcTemplate == null) {
            return;
        }
        UUID[] ids = scIds.stream().distinct().toArray(UUID[]::new);
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sc_completion_summaries WHERE sc_id = ANY (?) AND lifecycle_stage = 'DELIVERED'",
                Integer.class,
                (Object) ids);
        if (count != null && count > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SC_DELIVERED");
        }
    }
}
