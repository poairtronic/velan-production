package com.velan.production.integration.api;

import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.internal.application.RmAdminQueryService;
import com.velan.production.integration.internal.application.RmInboxService;
import com.velan.production.integration.internal.application.RmLiveFetchPort;
import com.velan.production.integration.internal.application.RmSyncConfigPort;
import com.velan.production.integration.internal.application.RmSyncService;
import com.velan.production.integration.internal.application.RmSyncStatusService;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxEvent;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.integration.internal.domain.RmSyncHistoryRepository;
import com.velan.production.integration.internal.domain.RmSyncOutcome;
import com.velan.production.integration.internal.domain.RmSyncRun;
import com.velan.production.integration.internal.domain.RmSyncStatus;
import com.velan.production.integration.internal.domain.RmSyncTriggerType;
import com.velan.production.integration.internal.infrastructure.RmIntegrationTestSupport;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RmSyncAdminIntegrationTests {

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    @Test
    void queryServiceFiltersPaginationRetentionQueryCountAndRefreshAudit() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_rm_admin_api", (conn, schema) -> {
            DatabaseTestSupport.migrateSchema(cfg, schema);

            HikariConfig hc = new HikariConfig();
            hc.setJdbcUrl(cfg.jdbcUrl());
            if (cfg.username() != null && !cfg.username().isBlank()) {
                hc.setUsername(cfg.username());
                hc.setPassword(cfg.password());
            }
            hc.setSchema(schema);
            hc.setConnectionInitSql("SET search_path TO " + schema);
            hc.setMaximumPoolSize(4);

            try (HikariDataSource rawDs = new HikariDataSource(hc)) {
                AtomicInteger queryCounter = new AtomicInteger();
                DataSource countingDs = countingDataSource(rawDs, queryCounter);
                JdbcTemplate jdbc = new JdbcTemplate(countingDs);

                RmInboxRepository inboxRepo = RmIntegrationTestSupport.inboxRepository(jdbc);
                RmSyncHistoryRepository historyRepo = RmIntegrationTestSupport.historyRepository(jdbc);
                var cursorRepo = RmIntegrationTestSupport.cursorRepository(jdbc);

                Instant now = Instant.parse("2026-12-01T10:00:00Z");
                Clock clock = Clock.fixed(now, ZoneOffset.UTC);

                UUID inbox1 = UUID.randomUUID();
                UUID inbox2 = UUID.randomUUID();
                inboxRepo.insert(RmInboxEvent.createPending(
                        inbox1, RmEntityType.SC, "rm-sc-1", "SC-101", "a".repeat(64),
                        "{\"sc\":\"SC-101\"}", "{\"raw\":1}", now.minusSeconds(120)));
                inboxRepo.insert(RmInboxEvent.createPending(
                        inbox2, RmEntityType.VENDOR_DC, "rm-dc-1", "DC-202", "b".repeat(64),
                        "{\"dc\":\"DC-202\"}", "{\"raw\":2}", now.minusSeconds(60)));

                UUID run1 = UUID.randomUUID();
                UUID run2 = UUID.randomUUID();
                historyRepo.insertStarted(RmSyncRun.start(
                        run1, "RM_POLL_SC", now.minusSeconds(300), null, RmSyncTriggerType.SCHEDULED, null, null));
                historyRepo.updateFinished(RmSyncRun.start(
                        run1, "RM_POLL_SC", now.minusSeconds(300), null, RmSyncTriggerType.SCHEDULED, null, null)
                        .completeSuccess(now.minusSeconds(295), 5, 1, now.minusSeconds(300), 5000L));
                historyRepo.insertStarted(RmSyncRun.start(
                        run2, "RM_POLL_VENDOR_DC", now.minusSeconds(100), null, RmSyncTriggerType.MANUAL, null, null));
                historyRepo.updateFinished(RmSyncRun.start(
                        run2, "RM_POLL_VENDOR_DC", now.minusSeconds(100), null, RmSyncTriggerType.MANUAL, null, null)
                        .completeFailed(now.minusSeconds(98), 0, 0, "RM 503", 2000L));

                RmLiveFetchPort disabledPort = RmIntegrationTestSupport.disabledFetchPort();
                RmInboxService inboxService = new RmInboxService(inboxRepo, providerOf(clock));
                RmSyncService syncService = new RmSyncService(
                        disabledPort, inboxService, cursorRepo, historyRepo, providerOf(null), providerOf(clock));
                RmSyncStatusService statusService = new RmSyncStatusService(disabledPort, cursorRepo, historyRepo);
                AuditService auditService = mock(AuditService.class);
                RmSyncConfigPort configPort = new RmSyncConfigPort() {
                    @Override public Duration pollInterval() { return Duration.ofMinutes(5); }
                    @Override public boolean schedulingEnabled() { return true; }
                };

                RmAdminQueryService queryService = new RmAdminQueryService(
                        statusService, configPort, historyRepo, inboxRepo, syncService, auditService, providerOf(clock));

                // 1. Status (no secrets)
                RmStatusResponse statusResp = queryService.getStatus();
                assertEquals(RmConnectorMode.DISABLED, statusResp.mode());
                assertEquals("PT5M", statusResp.pollInterval());
                assertNull(statusResp.nextScheduledRun());
                assertEquals(1, statusResp.consecutiveFailuresByEntity().get("VENDOR_DC"));

                // 2. Fixed query count on listRuns (<= 2 queries)
                queryCounter.set(0);
                var runsPage = queryService.listRuns(0, 10, "VENDOR_DC", "FAILED", "MANUAL", null, null);
                assertTrue(queryCounter.get() <= 2, "listRuns executed " + queryCounter.get() + " queries");
                assertEquals(1, runsPage.totalElements());
                assertEquals(run2, runsPage.items().getFirst().id());

                // 3. Fixed query count on inbox summary (<= 2 queries)
                queryCounter.set(0);
                var summary = queryService.getInboxSummary();
                assertTrue(queryCounter.get() <= 2, "getInboxSummary executed " + queryCounter.get() + " queries");
                assertEquals(1L, summary.countsByEntityAndStatus().get("SC").get("PENDING"));
                assertEquals(120L, summary.oldestPendingAgeSeconds());

                // 4. Fixed query count on listInbox (<= 2 queries) + externalRef search + no rawPayload
                queryCounter.set(0);
                var inboxPage = queryService.listInbox(0, 10, null, "PENDING", "SC-10");
                assertTrue(queryCounter.get() <= 2, "listInbox executed " + queryCounter.get() + " queries");
                assertEquals(1, inboxPage.totalElements());
                assertEquals("SC-101", inboxPage.items().getFirst().externalRef());

                // 5. Detail shows rawPayload before retention, null after retention, 404 for unknown id
                assertNotNull(queryService.getInboxDetail(inbox1).rawPayload());
                inboxService.purgeExpiredRawPayloads(now.minusSeconds(90));
                assertNull(queryService.getInboxDetail(inbox1).rawPayload());
                assertThrows(NotFoundException.class, () -> queryService.getInboxDetail(UUID.randomUUID()));

                // 6. Manual refresh in DISABLED mode returns SKIPPED_NOT_LIVE and writes audit row
                UUID adminId = UUID.randomUUID();
                var refreshRes = queryService.triggerManualRefresh(adminId, new RmRefreshRequest(List.of("SC")));
                assertEquals("SKIPPED_NOT_LIVE", refreshRes.response().outcome());
                ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
                verify(auditService).recordIndependent(auditCaptor.capture());
                assertEquals("rm_sync_history", auditCaptor.getValue().entityType());
                assertEquals("SKIPPED_NOT_LIVE", auditCaptor.getValue().newValue().get("outcome"));
            }
        });
    }

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    if ("getConnection".equals(method.getName())) {
                        Connection conn = (Connection) method.invoke(delegate, args);
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    String name = cMethod.getName();
                                    if ("prepareStatement".equals(name) || "createStatement".equals(name)) {
                                        counter.incrementAndGet();
                                    }
                                    return cMethod.invoke(conn, cArgs);
                                });
                    }
                    return method.invoke(delegate, args);
                });
    }
}
