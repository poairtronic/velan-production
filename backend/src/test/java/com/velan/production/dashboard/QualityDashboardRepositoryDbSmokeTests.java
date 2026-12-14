package com.velan.production.dashboard;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class QualityDashboardRepositoryDbSmokeTests {

    @Test
    void runsQualityDashboardQueriesAgainstMigratedSchema() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p39_qual", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            var bf = new StaticListableBeanFactory(Map.of("namedParameterJdbcTemplate", new NamedParameterJdbcTemplate(ds)));
            JdbcDashboardQualityRepository repo = new JdbcDashboardQualityRepository(bf.getBeanProvider(NamedParameterJdbcTemplate.class));
            DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);

            assertEquals(0, repo.findOutOfToleranceItems(filter, 50, 0).size());
            assertEquals(0, repo.findDecisionsWaiting(filter, 50, 0).size());
            assertNotNull(repo.findDispositions(filter, List.of("REJECT_AND_RESTART"), 50, 0));
        });
    }
}
