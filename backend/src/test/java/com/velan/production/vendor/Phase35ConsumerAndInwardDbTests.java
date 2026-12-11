package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.RmVendorDcInboxPort;
import com.velan.production.integration.api.RmVendorDcInboxPort.PendingVendorDcEvent;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.api.RmVendorDcConsumerPort.ConsumeBatchReport;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.application.RmVendorDcConsumerService;
import com.velan.production.vendor.internal.application.RmVendorDcResolveService;
import com.velan.production.vendor.internal.domain.RmDcLineResolver;
import com.velan.production.vendor.internal.infrastructure.JdbcRmVendorDcConsumerRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase35ConsumerAndInwardDbTests {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

    @Test
    void consumesMultiLineDcWithAutoCreatedVendor() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p35_c1", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "p35c1");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "p35c1");
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-P35-C1", "ACTIVE");
            jdbc.update("UPDATE sc_headers SET rm_sc_ref = 'rm-sc-c1' WHERE id = ?", sc);
            UUID p1 = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Flange", 4);
            UUID p2 = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Spindle", 8);
            UUID opVendor = Phase34DbTestFixtures.seedOperation(jdbc, sec, "HT-P35", "VENDOR");
            jdbc.update("UPDATE operations SET name = 'Heat Treatment' WHERE id = ?", opVendor);
            Phase34DbTestFixtures.seedStep(jdbc, sc, p1, 1, opVendor, null);
            Phase34DbTestFixtures.seedStep(jdbc, sc, p2, 1, opVendor, null);

            List<PendingVendorDcEvent> events = List.of(
                    pendingEvent("rm-dc-c1:l1", "SDC/C1", new VendorReturnNotice(
                            "rm-dc-c1", "SDC/C1", "rm-sc-c1", "SC-P35-C1", "l1", "Flange",
                            "V-AUTO-1", "Auto Vendor", "Heat Treatment", "B1", 4, 2,
                            VendorDcStatus.PARTIAL, NOW)),
                    pendingEvent("rm-dc-c1:l2", "SDC/C1", new VendorReturnNotice(
                            "rm-dc-c1", "SDC/C1", "rm-sc-c1", "SC-P35-C1", "l2", "Spindle",
                            "V-AUTO-1", "Auto Vendor", "Heat Treatment", "B2", 8, 0,
                            VendorDcStatus.NOT_RECEIVED, NOW)));

            RmVendorDcConsumerService service = new RmVendorDcConsumerService(
                    stubInboxPort(true, Instant.parse("2026-12-01T00:00:00Z"), events),
                    new JdbcRmVendorDcConsumerRepository(jdbc),
                    new RmDcLineResolver(),
                    null,
                    null,
                    Clock.fixed(NOW, ZoneOffset.UTC));

            ConsumeBatchReport report = service.consumePendingBatch(50);
            assertEquals(2, report.consumed());
            Integer trackerCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM vendor_dc_trackers WHERE source = 'RM' AND rm_dc_id = 'rm-dc-c1'",
                    Integer.class);
            assertEquals(2, trackerCount);
        });
    }

    @Test
    void preCutoverAttentionCanBeImportedByPm() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p35_c2", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "p35c2");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "p35c2");
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-P35-C2", "ACTIVE");
            jdbc.update("UPDATE sc_headers SET rm_sc_ref = 'rm-sc-c2' WHERE id = ?", sc);
            UUID p1 = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Flange", 4);
            UUID opVendor = Phase34DbTestFixtures.seedOperation(jdbc, sec, "HT-C2", "VENDOR");
            jdbc.update("UPDATE operations SET name = 'Heat Treatment' WHERE id = ?", opVendor);
            Phase34DbTestFixtures.seedStep(jdbc, sc, p1, 1, opVendor, null);

            Instant preCutover = Instant.parse("2026-11-10T00:00:00Z");
            List<PendingVendorDcEvent> events = List.of(
                    pendingEvent("rm-dc-c2:l1", "SDC/C2", new VendorReturnNotice(
                            "rm-dc-c2", "SDC/C2", "rm-sc-c2", "SC-P35-C2", "l1", "Flange",
                            "V-C2", "Vendor C2", "Heat Treatment", "B1", 4, 1,
                            VendorDcStatus.PARTIAL, preCutover)));

            JdbcRmVendorDcConsumerRepository repo = new JdbcRmVendorDcConsumerRepository(jdbc);
            RmVendorDcConsumerService consumer = new RmVendorDcConsumerService(
                    stubInboxPort(true, Instant.parse("2026-12-01T00:00:00Z"), events),
                    repo, new RmDcLineResolver(), null, null, Clock.fixed(NOW, ZoneOffset.UTC));

            ConsumeBatchReport report = consumer.consumePendingBatch(50);
            assertEquals(1, report.attentionRaised());

            UUID attId = jdbc.queryForObject(
                    "SELECT id FROM rm_intake_attention WHERE reason_code = 'RM_DC_PRE_CUTOVER' AND status = 'OPEN'",
                    UUID.class);
            RmVendorDcResolveService resolveService = new RmVendorDcResolveService(
                    repo, consumer, new RmDcLineResolver(), null, null, Clock.fixed(NOW, ZoneOffset.UTC));
            List<UUID> created = resolveService.importPreCutover(attId, pm);
            assertEquals(1, created.size());
        });
    }

    @Test
    void reEvaluateScUnknownResolvesAfterScArrives() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p35_c3", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "p35c3");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "p35c3");

            List<PendingVendorDcEvent> events = List.of(
                    pendingEvent("rm-dc-c3:l1", "SDC/C3", new VendorReturnNotice(
                            "rm-dc-c3", "SDC/C3", "rm-sc-c3", "SC-P35-C3", "l1", "Flange",
                            "V-C3", "Vendor C3", "Heat Treatment", "B1", 4, 0,
                            VendorDcStatus.NOT_RECEIVED, NOW)));

            JdbcRmVendorDcConsumerRepository repo = new JdbcRmVendorDcConsumerRepository(jdbc);
            RmVendorDcConsumerService consumer = new RmVendorDcConsumerService(
                    stubInboxPort(true, Instant.parse("2026-12-01T00:00:00Z"), events),
                    repo, new RmDcLineResolver(), null, null, Clock.fixed(NOW, ZoneOffset.UTC));
            assertEquals(1, consumer.consumePendingBatch(50).attentionRaised());

            // Now SC arrives
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-P35-C3", "ACTIVE");
            jdbc.update("UPDATE sc_headers SET rm_sc_ref = 'rm-sc-c3' WHERE id = ?", sc);
            UUID p1 = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Flange", 4);
            UUID opVendor = Phase34DbTestFixtures.seedOperation(jdbc, sec, "HT-C3", "VENDOR");
            jdbc.update("UPDATE operations SET name = 'Heat Treatment' WHERE id = ?", opVendor);
            Phase34DbTestFixtures.seedStep(jdbc, sc, p1, 1, opVendor, null);

            UUID attId = jdbc.queryForObject(
                    "SELECT id FROM rm_intake_attention WHERE reason_code = 'RM_DC_SC_UNKNOWN' AND status = 'OPEN'",
                    UUID.class);
            assertTrue(consumer.reEvaluateAttentionItem(attId, pm));
        });
    }

    private static PendingVendorDcEvent pendingEvent(String extId, String dcNumber, VendorReturnNotice notice) {
        return new PendingVendorDcEvent(
                UUID.randomUUID(), extId, dcNumber, "hash-" + extId,
                JSON.writeValueAsString(notice), 0, NOW);
    }

    private static RmVendorDcInboxPort stubInboxPort(
            boolean live, Instant cutoverAt, List<PendingVendorDcEvent> events) {
        return new RmVendorDcInboxPort() {
            @Override public boolean isVendorDcLive() { return live; }
            @Override public CutoverState getOrInitVendorDcCutoverAt(Instant now) { return new CutoverState(cutoverAt, false); }
            @Override public List<PendingVendorDcEvent> loadPendingVendorDcEvents(int limit) { return events; }
            @Override public Optional<VendorReturnNotice> parseVendorReturnNotice(String json) {
                try {
                    return Optional.of(JSON.readValue(json, VendorReturnNotice.class));
                } catch (Exception ex) {
                    return Optional.empty();
                }
            }
            @Override public void markConsumedBatch(List<UUID> eventIds, Instant consumedAt) {}
            @Override public void markIgnored(UUID eventId, String reason, Instant ignoredAt) {}
            @Override public void markFailedOrRetry(UUID eventId, int currentRetryCount, String errorMessage, int maxRetries, Instant failedAt) {}
        };
    }
}
