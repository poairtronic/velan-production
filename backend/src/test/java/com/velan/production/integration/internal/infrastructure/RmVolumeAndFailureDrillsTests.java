package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.domain.EcrReplacementIssueStatus;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.internal.application.RmAdminQueryService;
import com.velan.production.integration.internal.application.RmInboxService;
import com.velan.production.integration.internal.application.RmLiveFetchPort;
import com.velan.production.integration.internal.application.RmSyncConfigPort;
import com.velan.production.integration.internal.application.RmSyncService;
import com.velan.production.integration.internal.application.RmSyncStatusService;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmMappedItem;
import com.velan.production.integration.internal.domain.RmSyncOutcome;
import com.velan.production.integration.internal.domain.RmSyncStatus;
import com.velan.production.integration.internal.domain.RmSyncTriggerType;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RmVolumeAndFailureDrillsTests {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    @Test
    void volumePoll500ScsWith8ProductsAndDcDetailFiltering() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_rm_vol_test", (conn, schema) -> {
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
                JdbcTemplate jdbc = new JdbcTemplate(countingDataSource(rawDs, queryCounter));

                var inboxRepo = new JdbcRmInboxRepository(providerOf(jdbc));
                var cursorRepo = new JdbcRmSyncCursorRepository(providerOf(jdbc));
                var historyRepo = new JdbcRmSyncHistoryRepository(providerOf(jdbc));

                Instant t0 = Instant.parse("2026-12-01T10:00:00Z");
                AtomicReference<Instant> now = new AtomicReference<>(t0);
                Clock clock = new Clock() {
                    @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
                    @Override public Clock withZone(java.time.ZoneId z) { return this; }
                    @Override public Instant instant() { return now.get(); }
                };

                // Build 100 DCs: 50 NOT_RECEIVED (no batch), 25 PARTIAL (no batch), 25 RECEIVED (no batch -> detail NOT called)
                StringBuilder dcListJson = new StringBuilder("[");
                for (int i = 0; i < 100; i++) {
                    if (i > 0) dcListJson.append(",");
                    int received = (i < 50) ? 0 : (i < 75 ? 2 : 4);
                    dcListJson.append(String.format(
                            "{\"id\":\"dc-%d\",\"challanNumber\":\"SDC/2026/%04d\",\"type\":\"PRODUCTION_PROCESS_OUTWARD\","
                                    + "\"status\":\"PARTIALLY_RETURNED\",\"processName\":\"Grinding\","
                                    + "\"vendor\":{\"id\":\"v1\",\"code\":\"V1\",\"name\":\"Vendor 1\"},"
                                    + "\"sc\":{\"id\":\"rm-sc-0\",\"scNumber\":\"SC-0000\"},"
                                    + "\"items\":[{\"id\":\"dci-%d\",\"partName\":\"Flange\",\"quantityDispatched\":4,\"actualReceivedQty\":%d}]}",
                            i, i, i, received));
                }
                dcListJson.append("]");
                JsonNode dcListNode = MAPPER.readTree(dcListJson.toString());
                AtomicInteger dcDetailCalls = new AtomicInteger(0);
                List<RmMappedItem<VendorReturnNotice>> dcMapped = RmPayloadMapper.mapVendorReturns(dcListNode, dcId -> {
                    dcDetailCalls.incrementAndGet();
                    try {
                        return Optional.of(MAPPER.readTree(
                                "{\"id\":\"" + dcId + "\",\"challanNumber\":\"SDC/2026/0000\","
                                        + "\"type\":\"PRODUCTION_PROCESS_OUTWARD\",\"processName\":\"Grinding\","
                                        + "\"vendor\":{\"code\":\"V1\",\"name\":\"Vendor 1\"},"
                                        + "\"sc\":{\"scNumber\":\"SC-0000\"},"
                                        + "\"items\":[{\"id\":\"dci-0\",\"partName\":\"Flange\",\"batchNumber\":\"B-1\",\"quantityDispatched\":4,\"actualReceivedQty\":0}]}"));
                    } catch (Exception e) {
                        return Optional.empty();
                    }
                });
                assertEquals(75, dcDetailCalls.get(), "Detail call must happen only for 75 not-fully-received DCs");
                assertEquals(100, dcMapped.size());

                // Build 500 SCs x 8 products, 500 material issues, 50 ECR issues
                JsonNode rawNode = MAPPER.readTree("{\"ok\":true}");
                AtomicInteger changedCount = new AtomicInteger(0);

                RmLiveFetchPort volPort = new RmLiveFetchPort() {
                    @Override public RmConnectorMode effectiveMode() { return RmConnectorMode.LIVE; }
                    @Override public boolean isEnabled() { return true; }

                    @Override
                    public IntegrationResult<List<RmMappedItem<SizeCardIntakeNotice>>> fetchSizeCards() {
                        List<RmMappedItem<SizeCardIntakeNotice>> list = new ArrayList<>(500);
                        int boost = changedCount.get();
                        for (int s = 0; s < 500; s++) {
                            List<SizeCardIntakeNotice.SizeCardIntakeItem> items = new ArrayList<>(8);
                            for (int p = 0; p < 8; p++) {
                                int qty = (s < boost && p == 0) ? 10 : 4;
                                items.add(new SizeCardIntakeNotice.SizeCardIntakeItem(
                                        "rm-item-" + s + "-" + p, "SC-" + s, "Part-" + p, "Part-" + p,
                                        "SS316", "F316", "50mm", qty));
                            }
                            var sc = new SizeCardIntakeNotice(
                                    "rm-sc-" + s, "PO-" + s, String.format("SC-%04d", s),
                                    "C1", "Cust 1", "DRG-" + s, 1, t0, items);
                            list.add(new RmMappedItem<>(sc, rawNode));
                        }
                        return IntegrationResult.available(list);
                    }

                    @Override
                    public IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> fetchMaterialIssues() {
                        List<RmMappedItem<MaterialIssueNotice>> list = new ArrayList<>(500);
                        for (int s = 0; s < 500; s++) {
                            var mi = new MaterialIssueNotice(
                                    "rm-sc-" + s, String.format("SC-%04d", s), "rm-item-" + s + "-0",
                                    "Part-0", true, new BigDecimal("4.000"), new BigDecimal("4.000"), "MI-" + s, t0);
                            list.add(new RmMappedItem<>(mi, rawNode));
                        }
                        return IntegrationResult.available(list);
                    }

                    @Override
                    public IntegrationResult<List<RmMappedItem<VendorReturnNotice>>> fetchVendorReturns() {
                        return IntegrationResult.available(dcMapped);
                    }

                    @Override
                    public IntegrationResult<List<RmMappedItem<EcrReplacementIssueNotice>>> fetchEcrIssues() {
                        List<RmMappedItem<EcrReplacementIssueNotice>> list = new ArrayList<>(50);
                        for (int e = 0; e < 50; e++) {
                            var ecr = new EcrReplacementIssueNotice(
                                    "ecr-" + e, String.format("ECR-2026-%04d", e), "SC-0000", "Part-0",
                                    1, EcrReplacementIssueStatus.ISSUED, t0);
                            list.add(new RmMappedItem<>(ecr, rawNode));
                        }
                        return IntegrationResult.available(list);
                    }
                };

                RmInboxService inboxService = new RmInboxService(inboxRepo, providerOf(clock));
                RmSyncService syncService = new RmSyncService(
                        volPort, inboxService, cursorRepo, historyRepo, providerOf(null), providerOf(clock));

                queryCounter.set(0);
                long tStart1 = System.nanoTime();
                var run1 = syncService.runSync(RmSyncTriggerType.SCHEDULED, null);
                long dur1Ms = (System.nanoTime() - tStart1) / 1_000_000L;
                int q1 = queryCounter.get();
                assertEquals(RmSyncOutcome.COMPLETED, run1.outcome());
                assertEquals(1150, jdbc.queryForObject("SELECT COUNT(*) FROM rm_inbox_events", Integer.class));

                now.set(t0.plusSeconds(300));
                queryCounter.set(0);
                long tStart2 = System.nanoTime();
                var run2 = syncService.runSync(RmSyncTriggerType.SCHEDULED, null);
                long dur2Ms = (System.nanoTime() - tStart2) / 1_000_000L;
                int q2 = queryCounter.get();
                assertEquals(RmSyncOutcome.COMPLETED, run2.outcome());
                assertEquals(1150, jdbc.queryForObject("SELECT COUNT(*) FROM rm_inbox_events", Integer.class));
                assertEquals(0, jdbc.queryForObject(
                        "SELECT SUM(records_written) FROM rm_sync_history WHERE started_at = ?",
                        Integer.class, java.sql.Timestamp.from(t0.plusSeconds(300))));

                now.set(t0.plusSeconds(600));
                changedCount.set(10);
                queryCounter.set(0);
                long tStart3 = System.nanoTime();
                var run3 = syncService.runSync(RmSyncTriggerType.SCHEDULED, null);
                long dur3Ms = (System.nanoTime() - tStart3) / 1_000_000L;
                int q3 = queryCounter.get();
                assertEquals(RmSyncOutcome.COMPLETED, run3.outcome());
                assertEquals(1160, jdbc.queryForObject("SELECT COUNT(*) FROM rm_inbox_events", Integer.class));
                assertEquals(10, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM rm_inbox_events WHERE status = 'IGNORED'", Integer.class));

                System.out.printf("VOLUME_METRICS poll1Ms=%d poll2Ms=%d poll3Ms=%d poll1Queries=%d poll2Queries=%d poll3Queries=%d dcDetailCalls=%d%n",
                        dur1Ms, dur2Ms, dur3Ms, q1, q2, q3, dcDetailCalls.get());
            }
        });
    }

    @Test
    void chunkBoundary501ItemsAndConcurrentDuplicateInsertAreHandledCleanly() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_chunk_test", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var inboxRepo = new JdbcRmInboxRepository(providerOf(jdbc));
            Instant t0 = Instant.parse("2026-12-01T10:00:00Z");
            Clock clock = Clock.fixed(t0, ZoneOffset.UTC);
            RmInboxService inboxService = new RmInboxService(inboxRepo, providerOf(clock));

            JsonNode raw = MAPPER.readTree("{\"ok\":true}");
            int count = RmInboxService.BATCH_CHUNK_SIZE + 1; // 501 items (2 chunks: 500 + 1)
            List<RmMappedItem<SizeCardIntakeNotice>> items = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                var sc = new SizeCardIntakeNotice(
                        "rm-sc-" + i, "PO-" + i, "SC-" + i, "C1", "Cust", "DRG", 1, t0,
                        List.of(new SizeCardIntakeNotice.SizeCardIntakeItem("Flange", 2)));
                items.add(new RmMappedItem<>(sc, raw));
            }

            int inserted = inboxService.upsertSizeCardsBatch(items);
            assertEquals(count, inserted);
            assertEquals(count, jdbc.queryForObject("SELECT COUNT(*) FROM rm_inbox_events", Integer.class));

            int touched = inboxService.upsertSizeCardsBatch(items);
            assertEquals(0, touched);
            assertEquals(count, jdbc.queryForObject("SELECT COUNT(*) FROM rm_inbox_events", Integer.class));

            // Concurrent duplicate insert safety net: ON CONFLICT DO NOTHING does not throw
            var dupEvent = com.velan.production.integration.internal.domain.RmInboxEvent.createPending(
                    UUID.randomUUID(),
                    RmEntityType.ECR_ISSUE,
                    "ECR-RACE-1",
                    "ECR-RACE-1",
                    "c".repeat(64),
                    "{\"reportNumber\":\"ECR-RACE-1\"}",
                    "{}",
                    t0);
            var dupEventSameHash = com.velan.production.integration.internal.domain.RmInboxEvent.createPending(
                    UUID.randomUUID(),
                    RmEntityType.ECR_ISSUE,
                    "ECR-RACE-1",
                    "ECR-RACE-1",
                    "c".repeat(64),
                    "{\"reportNumber\":\"ECR-RACE-1\"}",
                    "{}",
                    t0);
            int raceInserted = inboxRepo.insertBatchIgnoreConflicts(List.of(dupEvent, dupEventSameHash));
            assertEquals(1, raceInserted);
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

    @Test
    void failureDrillsRmDownRecoveryPartialFailureAndMidRunTokenExpiry() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_drill_test", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            var inboxRepo = new JdbcRmInboxRepository(providerOf(jdbc));
            var cursorRepo = new JdbcRmSyncCursorRepository(providerOf(jdbc));
            var historyRepo = new JdbcRmSyncHistoryRepository(providerOf(jdbc));

            Instant t0 = Instant.parse("2026-12-01T10:00:00Z");
            AtomicReference<Instant> now = new AtomicReference<>(t0);
            Clock clock = new Clock() {
                @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(java.time.ZoneId z) { return this; }
                @Override public Instant instant() { return now.get(); }
            };

            AtomicBoolean rmDown = new AtomicBoolean(false);
            AtomicBoolean failEcrOnly = new AtomicBoolean(false);

            RmLiveFetchPort drillPort = new RmLiveFetchPort() {
                @Override public RmConnectorMode effectiveMode() { return RmConnectorMode.LIVE; }
                @Override public boolean isEnabled() { return true; }

                @Override
                public IntegrationResult<List<RmMappedItem<SizeCardIntakeNotice>>> fetchSizeCards() {
                    if (rmDown.get()) return IntegrationResult.failed("RM unreachable");
                    var sc = new SizeCardIntakeNotice("rm-sc-1", "PO-1", "SC-1", "C1", "Cust", "D1", 1, t0,
                            List.of(new SizeCardIntakeNotice.SizeCardIntakeItem("Flange", 2)));
                    try {
                        return IntegrationResult.available(List.of(new RmMappedItem<>(sc, MAPPER.readTree("{}"))));
                    } catch (Exception e) {
                        return IntegrationResult.failed(e.getMessage());
                    }
                }

                @Override
                public IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> fetchMaterialIssues() {
                    if (rmDown.get()) return IntegrationResult.failed("RM unreachable");
                    return IntegrationResult.available(List.of());
                }

                @Override
                public IntegrationResult<List<RmMappedItem<VendorReturnNotice>>> fetchVendorReturns() {
                    if (rmDown.get()) return IntegrationResult.failed("RM unreachable");
                    return IntegrationResult.available(List.of());
                }

                @Override
                public IntegrationResult<List<RmMappedItem<EcrReplacementIssueNotice>>> fetchEcrIssues() {
                    if (rmDown.get() || failEcrOnly.get()) return IntegrationResult.failed("ECR endpoint 503");
                    return IntegrationResult.available(List.of());
                }
            };

            RmInboxService inboxService = new RmInboxService(inboxRepo, providerOf(clock));
            RmSyncService syncService = new RmSyncService(
                    drillPort, inboxService, cursorRepo, historyRepo, providerOf(null), providerOf(clock));
            RmSyncStatusService statusService = new RmSyncStatusService(drillPort, cursorRepo, historyRepo);
            RmAdminQueryService queryService = new RmAdminQueryService(
                    statusService,
                    new RmSyncConfigPort() {
                        @Override public Duration pollInterval() { return Duration.ofMinutes(5); }
                        @Override public boolean schedulingEnabled() { return true; }
                    },
                    historyRepo, inboxRepo, syncService, mock(AuditService.class), providerOf(clock));

            // Initial healthy poll
            syncService.runSync(RmSyncTriggerType.SCHEDULED, null);
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM rm_inbox_events", Integer.class));

            // RM down for 3 consecutive polls -> inbox intact, consecutiveFailures=3
            rmDown.set(true);
            for (int i = 1; i <= 3; i++) {
                now.set(t0.plusSeconds(300L * i));
                syncService.runSync(RmSyncTriggerType.SCHEDULED, null);
            }
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM rm_inbox_events", Integer.class));
            var statusWhileDown = queryService.getStatus();
            assertEquals(3, statusWhileDown.consecutiveFailuresByEntity().get("SC"));
            assertEquals(t0, cursorRepo.findByEntityType(RmEntityType.SC).orElseThrow().lastCursor());

            // RM recovers, but ECR_ISSUE fails -> SC resets to 0 and advances cursor; ECR_ISSUE increments to 4
            rmDown.set(false);
            failEcrOnly.set(true);
            Instant tRecover = t0.plusSeconds(1200);
            now.set(tRecover);
            var partialRes = syncService.runSync(RmSyncTriggerType.SCHEDULED, null);
            assertEquals(RmSyncStatus.SUCCESS, partialRes.entityStatuses().get(RmEntityType.SC));
            assertEquals(RmSyncStatus.FAILED, partialRes.entityStatuses().get(RmEntityType.ECR_ISSUE));
            assertEquals(0, queryService.getStatus().consecutiveFailuresByEntity().get("SC"));
            assertEquals(4, queryService.getStatus().consecutiveFailuresByEntity().get("ECR_ISSUE"));
            assertEquals(tRecover, cursorRepo.findByEntityType(RmEntityType.SC).orElseThrow().lastCursor());
            assertEquals(t0, cursorRepo.findByEntityType(RmEntityType.ECR_ISSUE).orElseThrow().lastCursor());
        });

        // Token expiry mid-run (between SC and MATERIAL_ISSUE)
        AtomicReference<Instant> httpNow = new AtomicReference<>(Instant.parse("2026-12-01T10:00:00Z"));
        Clock httpClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId z) { return this; }
            @Override public Instant instant() { return httpNow.get(); }
        };
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        var props = new IntegrationProperties.RmProperties(
                true, RmConnectorMode.LIVE, "https://rm.test.local", "svc@velan.local", "secret",
                Duration.ofMinutes(5), Duration.ofSeconds(5), Duration.ofSeconds(15), 3, Duration.ofSeconds(2), 90);
        RmHttpClient client = new RmHttpClient(builder, props, MAPPER, httpClock, ms -> {});

        String tok1 = jwt(httpNow.get().plusSeconds(120));
        String tok2 = jwt(httpNow.get().plusSeconds(900));
        server.expect(once(), requestTo("https://rm.test.local/api/auth/login"))
                .andRespond(withSuccess("{\"accessToken\":\"" + tok1 + "\"}", MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo("https://rm.test.local/api/sc"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + tok1))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo("https://rm.test.local/api/auth/login"))
                .andRespond(withSuccess("{\"accessToken\":\"" + tok2 + "\"}", MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo("https://rm.test.local/api/material-issues"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + tok2))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        assertTrue(client.fetchSizeCards().isAvailable());
        httpNow.set(httpNow.get().plusSeconds(100)); // inside 30s safety margin
        assertTrue(client.fetchMaterialIssues().isAvailable());
        server.verify();
    }

    private static String jwt(Instant exp) {
        String h = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8));
        String p = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"exp\":" + exp.getEpochSecond() + "}").getBytes(StandardCharsets.UTF_8));
        return h + "." + p + ".sig";
    }
}
