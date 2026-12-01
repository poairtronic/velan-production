package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.domain.EcrReplacementIssueStatus;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.internal.application.RmInboxService;
import com.velan.production.integration.internal.application.RmLiveFetchPort;
import com.velan.production.integration.internal.application.RmSyncService;
import com.velan.production.integration.internal.application.RmSyncStatusService;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmMappedItem;
import com.velan.production.integration.internal.domain.RmSyncOutcome;
import com.velan.production.integration.internal.domain.RmSyncStatus;
import com.velan.production.integration.internal.domain.RmSyncTriggerType;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RmPollingAndInboxIntegrationTests {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() { return instance; }
            @Override
            public T getObject(Object... args) { return instance; }
            @Override
            public T getIfAvailable() { return instance; }
            @Override
            public T getIfUnique() { return instance; }
        };
    }

    @Test
    void pollingInboxIdempotencySupersedingFailureIsolationRetentionAndLocking() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_poll_test", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            var inboxRepo = new JdbcRmInboxRepository(providerOf(jdbc));
            var cursorRepo = new JdbcRmSyncCursorRepository(providerOf(jdbc));
            var historyRepo = new JdbcRmSyncHistoryRepository(providerOf(jdbc));

            AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-01T10:00:00Z"));
            Clock clock = new Clock() {
                @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(java.time.ZoneId z) { return this; }
                @Override public Instant instant() { return now.get(); }
            };

            RmInboxService inboxService = new RmInboxService(inboxRepo, providerOf(clock));

            AtomicReference<RmConnectorMode> modeRef = new AtomicReference<>(RmConnectorMode.DISABLED);
            AtomicInteger scQty = new AtomicInteger(4);
            AtomicReference<Boolean> failVendorDc = new AtomicReference<>(false);
            AtomicInteger fetchCalls = new AtomicInteger(0);

            Instant fixtureTs = Instant.parse("2026-12-01T09:00:00Z");

            RmLiveFetchPort port = new RmLiveFetchPort() {
                @Override public RmConnectorMode effectiveMode() { return modeRef.get(); }
                @Override public boolean isEnabled() { return modeRef.get() == RmConnectorMode.LIVE; }

                @Override
                public IntegrationResult<List<RmMappedItem<SizeCardIntakeNotice>>> fetchSizeCards() {
                    fetchCalls.incrementAndGet();
                    int q = scQty.get();
                    var dto = new SizeCardIntakeNotice(
                            "rm-sc-1", "PO-1", "SC-2579", "C1", "Cust", "DRG-1", 1, fixtureTs,
                            List.of(new SizeCardIntakeNotice.SizeCardIntakeItem(
                                    "rm-item-1", "SC-2579", "Flange", "Flange", "SS316", "F316", "100mm", q)));
                    return IntegrationResult.available(List.of(new RmMappedItem<>(dto, MAPPER.readTree("{\"qty\":" + q + "}"))));
                }

                @Override
                public IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> fetchMaterialIssues() {
                    fetchCalls.incrementAndGet();
                    var dto = new MaterialIssueNotice("rm-sc-1", "SC-2579", "rm-item-1", "Flange",
                            true, new BigDecimal("4.000"), new BigDecimal("4.000"), "MI-1", fixtureTs);
                    return IntegrationResult.available(List.of(new RmMappedItem<>(dto, MAPPER.readTree("{\"mi\":\"MI-1\"}"))));
                }

                @Override
                public IntegrationResult<List<RmMappedItem<VendorReturnNotice>>> fetchVendorReturns() {
                    fetchCalls.incrementAndGet();
                    if (failVendorDc.get()) {
                        return IntegrationResult.failed("RM 503 Unavailable");
                    }
                    var dto = new VendorReturnNotice("rm-dc-1", "SDC/2026/001", "SC-2579", "rm-item-1",
                            "Flange", "V-01", "Heat Co", "Heat Treat", "H-1", 4, 2, VendorDcStatus.PARTIAL);
                    return IntegrationResult.available(List.of(new RmMappedItem<>(dto, MAPPER.readTree("{\"dc\":\"SDC/2026/001\"}"))));
                }

                @Override
                public IntegrationResult<List<RmMappedItem<EcrReplacementIssueNotice>>> fetchEcrIssues() {
                    fetchCalls.incrementAndGet();
                    var dto = new EcrReplacementIssueNotice("e1", "ECR-2026-01", "SC-2579", "Flange",
                            1, EcrReplacementIssueStatus.ISSUED, fixtureTs);
                    return IntegrationResult.available(List.of(new RmMappedItem<>(dto, MAPPER.readTree("{\"ecr\":\"ECR-2026-01\"}"))));
                }
            };

            RmSyncService syncService = new RmSyncService(
                    port, inboxService, cursorRepo, historyRepo, providerOf(null), providerOf(clock));
            RmSyncStatusService statusService = new RmSyncStatusService(port, cursorRepo, historyRepo);

            // 1. DISABLED mode makes zero RM calls
            var disabledRes = syncService.runSync(RmSyncTriggerType.SCHEDULED, null);
            assertEquals(RmSyncOutcome.SKIPPED_NOT_LIVE, disabledRes.outcome());
            assertEquals(0, fetchCalls.get());

            // 2. LIVE first poll -> 4 inbox rows (1 per entity type), 4 cursors set
            modeRef.set(RmConnectorMode.LIVE);
            var firstRun = syncService.runSync(RmSyncTriggerType.SCHEDULED, null);
            assertEquals(RmSyncOutcome.COMPLETED, firstRun.outcome());
            assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM rm_inbox_events", Integer.class));
            assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM rm_sync_cursors", Integer.class));

            // 3. Idempotent re-poll at t+5m -> still 4 rows, last_seen_at updated
            Instant t2 = now.get().plusSeconds(300);
            now.set(t2);
            var secondRun = syncService.runSync(RmSyncTriggerType.SCHEDULED, null);
            assertEquals(RmSyncOutcome.COMPLETED, secondRun.outcome());
            assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM rm_inbox_events", Integer.class));
            Instant seenAt = jdbc.queryForObject(
                    "SELECT last_seen_at FROM rm_inbox_events WHERE entity_type = 'SC'", Instant.class);
            assertEquals(t2, seenAt);

            // 4. Changed SC payload -> new PENDING row inserted, older PENDING marked IGNORED ('Superseded...')
            Instant t3 = t2.plusSeconds(300);
            now.set(t3);
            scQty.set(6);
            syncService.runSync(RmSyncTriggerType.SCHEDULED, null);
            assertEquals(5, jdbc.queryForObject("SELECT COUNT(*) FROM rm_inbox_events", Integer.class));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rm_inbox_events WHERE entity_type = 'SC' AND status = 'IGNORED' "
                            + "AND error_message = 'Superseded by newer payload'", Integer.class));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rm_inbox_events WHERE entity_type = 'SC' AND status = 'PENDING'", Integer.class));

            // 5. VENDOR_DC fails while others succeed -> cursor for VENDOR_DC stays at t3, others advance to t4
            Instant t4 = t3.plusSeconds(300);
            now.set(t4);
            failVendorDc.set(true);
            var partialFailRun = syncService.runSync(RmSyncTriggerType.SCHEDULED, null);
            assertEquals(RmSyncStatus.SUCCESS, partialFailRun.entityStatuses().get(RmEntityType.SC));
            assertEquals(RmSyncStatus.FAILED, partialFailRun.entityStatuses().get(RmEntityType.VENDOR_DC));
            assertEquals(t3, cursorRepo.findByEntityType(RmEntityType.VENDOR_DC).orElseThrow().lastCursor());
            assertEquals(t4, cursorRepo.findByEntityType(RmEntityType.SC).orElseThrow().lastCursor());
            assertEquals(1, statusService.getStatus().consecutiveFailuresByEntity().get(RmEntityType.VENDOR_DC));
            assertEquals(0, statusService.getStatus().consecutiveFailuresByEntity().get(RmEntityType.SC));

            // 6. Retention nulls raw_payload older than 90 days, keeps rows and normalized_payload
            Instant tFuture = t4.plusSeconds(91L * 86400L);
            int nulled = inboxService.purgeExpiredRawPayloads(tFuture.minusSeconds(90L * 86400L));
            assertEquals(5, nulled);
            assertEquals(5, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rm_inbox_events WHERE raw_payload IS NULL AND normalized_payload IS NOT NULL",
                    Integer.class));

            // 7. No Phase 1-12 business tables were written
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM purchase_orders", Integer.class));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sc_headers", Integer.class));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM pieces", Integer.class));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM vendor_dc_trackers", Integer.class));

            // 8. Concurrent MANUAL call while sync is in flight returns ALREADY_RUNNING
            CountDownLatch enteredFetch = new CountDownLatch(1);
            CountDownLatch releaseFetch = new CountDownLatch(1);
            RmLiveFetchPort blockingPort = new RmLiveFetchPort() {
                @Override public RmConnectorMode effectiveMode() { return RmConnectorMode.LIVE; }
                @Override public boolean isEnabled() { return true; }
                @Override public IntegrationResult<List<RmMappedItem<SizeCardIntakeNotice>>> fetchSizeCards() {
                    enteredFetch.countDown();
                    try { releaseFetch.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                    return IntegrationResult.available(List.of());
                }
                @Override public IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> fetchMaterialIssues() {
                    return IntegrationResult.available(List.of());
                }
                @Override public IntegrationResult<List<RmMappedItem<VendorReturnNotice>>> fetchVendorReturns() {
                    return IntegrationResult.available(List.of());
                }
                @Override public IntegrationResult<List<RmMappedItem<EcrReplacementIssueNotice>>> fetchEcrIssues() {
                    return IntegrationResult.available(List.of());
                }
            };
            RmSyncService lockingSync = new RmSyncService(
                    blockingPort, inboxService, cursorRepo, historyRepo, providerOf(null), providerOf(clock));

            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<RmSyncService.RmSyncExecutionResult> bg = pool.submit(
                        () -> lockingSync.runSync(RmSyncTriggerType.SCHEDULED, null));
                assertTrue(enteredFetch.await(5, TimeUnit.SECONDS));
                var concurrentManual = lockingSync.runSync(RmSyncTriggerType.MANUAL, null);
                assertEquals(RmSyncOutcome.ALREADY_RUNNING, concurrentManual.outcome());
                releaseFetch.countDown();
                assertEquals(RmSyncOutcome.COMPLETED, bg.get(5, TimeUnit.SECONDS).outcome());
            } finally {
                pool.shutdownNow();
            }

            // 9. ShedLock already held by another instance -> ALREADY_RUNNING
            RmSyncService shedLockedSync = new RmSyncService(
                    port, inboxService, cursorRepo, historyRepo, providerOf(lockCfg -> Optional.empty()), providerOf(clock));
            var shedRes = shedLockedSync.runSync(RmSyncTriggerType.MANUAL, null);
            assertEquals(RmSyncOutcome.ALREADY_RUNNING, shedRes.outcome());
            assertNotNull(statusService.getStatus().snapshot());
        });
    }
}
