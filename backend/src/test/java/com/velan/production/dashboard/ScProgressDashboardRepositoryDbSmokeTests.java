package com.velan.production.dashboard;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class ScProgressDashboardRepositoryDbSmokeTests {

    @Test
    void runsScProgressAndReadinessQueriesAgainstMigratedSchema() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p39_scp", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            var bf = new StaticListableBeanFactory(Map.of("namedParameterJdbcTemplate", new NamedParameterJdbcTemplate(ds)));
            JdbcDashboardScProgressRepository repo = new JdbcDashboardScProgressRepository(bf.getBeanProvider(NamedParameterJdbcTemplate.class));
            DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);

            assertEquals(0, repo.findScProgress(filter, 50, 0).size());
            assertEquals(0, repo.findProductProgress(filter, 50, 0).size());
            assertEquals(0, repo.findMissingTemplate(filter, 50, 0).size());
            assertEquals(0, repo.findMissingDrawing(filter, 50, 0).size());
            assertEquals(0, repo.findMissingTolerance(filter, 50, 0).size());
        });
    }
}
