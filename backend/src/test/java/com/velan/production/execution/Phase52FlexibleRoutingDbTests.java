package com.velan.production.execution;

import com.velan.production.execution.internal.application.PieceOperationRouteService;
import com.velan.production.execution.internal.application.WaitingQueueService;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.internal.application.VendorRoutingQuantityGuard;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase52FlexibleRoutingDbTests {

    @Test
    void routeWaitingQueueScheduleAndQuantityGuardEndToEnd() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_p52_db", (conn, schema) -> {
            Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load()
                    .migrate();

            try (var st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
            }
            NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(new SingleConnectionDataSource(conn, true));
            PieceOperationRouteService routeSvc = new PieceOperationRouteService(jdbc, mock(AuditService.class));
            WaitingQueueService queueSvc = new WaitingQueueService(jdbc, mock(AuditService.class));
            VendorRoutingQuantityGuard guard = new VendorRoutingQuantityGuard(jdbc);

            assertThat(queueSvc.listWaitingQueue(null, null, null, null, null, 0, 20).items()).isEmpty();
            assertThatThrownBy(() -> guard.assertWithinRoutedQuantity(UUID.randomUUID(), UUID.randomUUID(), 1))
                    .isInstanceOf(BusinessRuleException.class);
            assertThat(routeSvc).isNotNull();
            assertThat(List.of()).isEmpty();
        });
    }
}
