package com.velan.production.vendor.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.RmVendorDcInboxPort;
import com.velan.production.integration.api.RmVendorDcInboxPort.CutoverState;
import com.velan.production.integration.api.RmVendorDcInboxPort.PendingVendorDcEvent;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.vendor.api.RmVendorDcConsumerPort.ConsumeBatchReport;
import com.velan.production.vendor.api.domain.RmDcAttentionCode;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.application.RmVendorDcIntakeWorker.WorkerOutcome;
import com.velan.production.vendor.internal.application.RmVendorDcIntakeWorker.WorkerRunResult;
import com.velan.production.vendor.internal.domain.RmDcLineKey;
import com.velan.production.vendor.internal.domain.RmDcLineResolver;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ExistingTrackerState;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ProductCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ResolutionContext;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ScCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.StepCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.VendorCandidate;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.AttentionItemPayload;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.AutoCreatedVendor;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.DcAttentionInsert;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.ExistingRmTrackerGroup;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.RmTrackerInsert;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.RmTrackerRevisionUpdate;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class RmVendorDcConsumerServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final Instant CUTOVER = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant PRE_CUTOVER = Instant.parse("2026-11-15T00:00:00Z");
    private static final Instant POST_CUTOVER = Instant.parse("2026-12-05T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final UUID SC_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID PROD_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID STEP_ID = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID VEND_ID = UUID.fromString("40000000-0000-0000-0000-000000000001");

    @Test
    void skipsWhenVendorDcLiveFlagIsFalse() {
        RmVendorDcInboxPort inboxPort = mock(RmVendorDcInboxPort.class);
        RmVendorDcConsumerRepository repo = mock(RmVendorDcConsumerRepository.class);
        AuditService audit = mock(AuditService.class);
        when(inboxPort.isVendorDcLive()).thenReturn(false);

        RmVendorDcConsumerService service = new RmVendorDcConsumerService(
                inboxPort, repo, new RmDcLineResolver(), audit, null, CLOCK);
        ConsumeBatchReport report = service.consumePendingBatch(50);

        assertEquals(0, report.scanned());
        verify(inboxPort, never()).loadPendingVendorDcEvents(anyInt());

        RmVendorDcIntakeWorker worker = new RmVendorDcIntakeWorker(inboxPort, service, null, null);
        WorkerRunResult run = worker.runOnce();
        assertEquals(WorkerOutcome.SKIPPED_DISABLED, run.outcome());
    }

    @Test
    void initializesCutoverRoutesPreCutoverToAttentionAndImportsPostCutoverWithVendorAutoCreate() {
        RmVendorDcInboxPort inboxPort = mock(RmVendorDcInboxPort.class);
        RmVendorDcConsumerRepository repo = mock(RmVendorDcConsumerRepository.class);
        AuditService audit = mock(AuditService.class);

        when(inboxPort.isVendorDcLive()).thenReturn(true);
        when(inboxPort.getOrInitVendorDcCutoverAt(NOW)).thenReturn(new CutoverState(CUTOVER, true));

        UUID preEventId = UUID.randomUUID();
        UUID postEventId = UUID.randomUUID();
        when(inboxPort.loadPendingVendorDcEvents(50)).thenReturn(List.of(
                new PendingVendorDcEvent(preEventId, "rm-dc-old:line-1", "SDC/OLD", "h-old", "json-old", 0, PRE_CUTOVER),
                new PendingVendorDcEvent(postEventId, "rm-dc-new:line-1", "SDC/NEW", "h-new", "json-new", 0, POST_CUTOVER)));

        when(inboxPort.parseVendorReturnNotice("json-old")).thenReturn(Optional.of(new VendorReturnNotice(
                "rm-dc-old", "SDC/OLD", "rm-sc-1", "SC-1", "line-1", "Flange",
                "V-HT", "Heat Co", "Heat Treatment", "B1", 4, 0, VendorDcStatus.NOT_RECEIVED, PRE_CUTOVER)));
        when(inboxPort.parseVendorReturnNotice("json-new")).thenReturn(Optional.of(new VendorReturnNotice(
                "rm-dc-new", "SDC/NEW", "rm-sc-1", "SC-1", "line-1", "Flange",
                "V-NEW", "New Vendor", "Heat Treatment", "B2", 5, 2, VendorDcStatus.PARTIAL, POST_CUTOVER)));

        when(repo.loadExistingRmTrackers(any())).thenReturn(Map.of());
        when(repo.loadBatchResolutionContext(any(), any())).thenReturn(new ResolutionContext(
                List.of(new ScCandidate(SC_ID, "rm-sc-1", "SC-1", false)),
                List.of(new ProductCandidate(PROD_ID, SC_ID, "Flange", 10)),
                List.of(new StepCandidate(STEP_ID, PROD_ID, "Heat Treatment", true, 0)),
                List.of(new VendorCandidate(VEND_ID, "V-HT", "Heat Co")),
                List.of()));
        UUID autoVendId = UUID.randomUUID();
        when(repo.getOrCreateVendor("V-NEW", "New Vendor", NOW))
                .thenReturn(new AutoCreatedVendor(autoVendId, "V-NEW", "New Vendor", true));

        RmVendorDcConsumerService service = new RmVendorDcConsumerService(
                inboxPort, repo, new RmDcLineResolver(), audit, null, CLOCK);
        ConsumeBatchReport report = service.consumePendingBatch(50);

        assertEquals(2, report.scanned());
        assertEquals(1, report.consumed());
        assertEquals(1, report.attentionRaised());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RmTrackerInsert>> trackerCap = ArgumentCaptor.forClass(List.class);
        verify(repo).insertRmTrackersBatch(trackerCap.capture());
        assertEquals(1, trackerCap.getValue().size());
        assertEquals(autoVendId, trackerCap.getValue().getFirst().vendorId());
        assertEquals(VendorDcStatus.NOT_RECEIVED, trackerCap.getValue().getFirst().status());
        assertEquals(2, trackerCap.getValue().getFirst().rmReceivedQty());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DcAttentionInsert>> attCap = ArgumentCaptor.forClass(List.class);
        verify(repo).insertAttentionsBatch(attCap.capture());
        assertEquals(1, attCap.getValue().size());
        assertEquals(RmDcAttentionCode.RM_DC_PRE_CUTOVER, attCap.getValue().getFirst().reasonCode());
        assertTrue(attCap.getValue().getFirst().detailJson().contains("SC SC-1 Flange returned via DC SDC/OLD from vendor Heat Co"));

        verify(audit, org.mockito.Mockito.times(2)).record(any());
        verify(inboxPort).markConsumedBatch(List.of(preEventId, postEventId), NOW);
    }

    @Test
    void handlesRevisionsAndIgnoresIdenticalHash() {
        RmVendorDcInboxPort inboxPort = mock(RmVendorDcInboxPort.class);
        RmVendorDcConsumerRepository repo = mock(RmVendorDcConsumerRepository.class);

        when(inboxPort.isVendorDcLive()).thenReturn(true);
        when(inboxPort.getOrInitVendorDcCutoverAt(NOW)).thenReturn(new CutoverState(CUTOVER, false));

        UUID eSame = UUID.randomUUID();
        UUID eValidRev = UUID.randomUUID();
        UUID eBelowTagged = UUID.randomUUID();

        when(inboxPort.loadPendingVendorDcEvents(50)).thenReturn(List.of(
                new PendingVendorDcEvent(eSame, "dc-1:l1", "DC-1", "h-same", "j1", 0, POST_CUTOVER),
                new PendingVendorDcEvent(eValidRev, "dc-2:l1", "DC-2", "h-new", "j2", 0, POST_CUTOVER),
                new PendingVendorDcEvent(eBelowTagged, "dc-3:l1", "DC-3", "h-bad", "j3", 0, POST_CUTOVER)));

        when(inboxPort.parseVendorReturnNotice("j1")).thenReturn(Optional.of(new VendorReturnNotice(
                "dc-1", "DC-1", "rm-sc-1", "SC-1", "l1", "Flange", "V-HT", "Heat Co", "HT", null,
                4, 0, VendorDcStatus.NOT_RECEIVED, POST_CUTOVER)));
        when(inboxPort.parseVendorReturnNotice("j2")).thenReturn(Optional.of(new VendorReturnNotice(
                "dc-2", "DC-2", "rm-sc-1", "SC-1", "l1", "Flange", "V-HT", "Heat Co", "HT", null,
                4, 3, VendorDcStatus.PARTIAL, POST_CUTOVER)));
        when(inboxPort.parseVendorReturnNotice("j3")).thenReturn(Optional.of(new VendorReturnNotice(
                "dc-3", "DC-3", "rm-sc-1", "SC-1", "l1", "Flange", "V-HT", "Heat Co", "HT", null,
                2, 2, VendorDcStatus.RECEIVED, POST_CUTOVER)));

        RmDcLineKey k1 = new RmDcLineKey("dc-1", "l1");
        RmDcLineKey k2 = new RmDcLineKey("dc-2", "l1");
        RmDcLineKey k3 = new RmDcLineKey("dc-3", "l1");

        when(repo.loadExistingRmTrackers(any())).thenReturn(Map.of(
                k1, new ExistingRmTrackerGroup(k1, List.of(UUID.randomUUID()), "h-same",
                        new ExistingTrackerState(4, 0, 0, VendorDcStatus.NOT_RECEIVED), false),
                k2, new ExistingRmTrackerGroup(k2, List.of(UUID.randomUUID()), "h-old",
                        new ExistingTrackerState(4, 1, 1, VendorDcStatus.PARTIAL), false),
                k3, new ExistingRmTrackerGroup(k3, List.of(UUID.randomUUID()), "h-old",
                        new ExistingTrackerState(4, 3, 3, VendorDcStatus.PARTIAL), false)));
        when(repo.loadBatchResolutionContext(any(), any())).thenReturn(new ResolutionContext(List.of(), List.of(), List.of(), List.of(), List.of()));

        RmVendorDcConsumerService service = new RmVendorDcConsumerService(
                inboxPort, repo, new RmDcLineResolver(), null, null, CLOCK);
        ConsumeBatchReport report = service.consumePendingBatch(50);

        assertEquals(3, report.scanned());
        assertEquals(1, report.consumed());
        assertEquals(1, report.ignored());
        assertEquals(1, report.attentionRaised());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RmTrackerRevisionUpdate>> updCap = ArgumentCaptor.forClass(List.class);
        verify(repo).applyRevisionUpdatesBatch(updCap.capture());
        assertEquals(1, updCap.getValue().size());
        assertEquals(k2, updCap.getValue().getFirst().lineKey());
        assertEquals(3, updCap.getValue().getFirst().rmReceivedQty());
    }

    @Test
    void reEvaluatesScUnknownAttentionItemAndRejectsNonReEvaluatable() {
        RmVendorDcInboxPort inboxPort = mock(RmVendorDcInboxPort.class);
        RmVendorDcConsumerRepository repo = mock(RmVendorDcConsumerRepository.class);
        RmVendorDcConsumerService service = new RmVendorDcConsumerService(
                inboxPort, repo, new RmDcLineResolver(), null, null, CLOCK);

        UUID attId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        String detailJson = """
                {
                  "rmDcId": "rm-dc-204",
                  "rmDcLineKey": "line-1",
                  "dcNumber": "SDC/2026/0204",
                  "rmScId": "rm-sc-1",
                  "sizeCardNo": "SC-1",
                  "productName": "Flange",
                  "vendorCode": "V-HT",
                  "vendorName": "Heat Co",
                  "processName": "Heat Treatment",
                  "dispatchedQuantity": 4,
                  "receivedQuantity": 0,
                  "returnStatus": "NOT_RECEIVED"
                }
                """;
        when(repo.findAttentionById(attId)).thenReturn(Optional.of(new AttentionItemPayload(
                attId, "RM_DC_SC_UNKNOWN", "OPEN", "rm-sc-1", "SC-1", detailJson)));
        when(repo.loadBatchResolutionContext(any(), any())).thenReturn(new ResolutionContext(
                List.of(new ScCandidate(SC_ID, "rm-sc-1", "SC-1", false)),
                List.of(new ProductCandidate(PROD_ID, SC_ID, "Flange", 4)),
                List.of(new StepCandidate(STEP_ID, PROD_ID, "Heat Treatment", true, 0)),
                List.of(new VendorCandidate(VEND_ID, "V-HT", "Heat Co")),
                List.of()));

        assertTrue(service.reEvaluateAttentionItem(attId, actorId));
        verify(repo).insertRmTrackersBatch(any());
        verify(repo).markAttentionResolved(attId, actorId, "Re-evaluated and imported", NOW);

        UUID splitAttId = UUID.randomUUID();
        when(repo.findAttentionById(splitAttId)).thenReturn(Optional.of(new AttentionItemPayload(
                splitAttId, "RM_DC_SET_SPLIT_REQUIRED", "OPEN", "rm-sc-1", "SC-1", detailJson)));
        assertThrows(BusinessRuleException.class, () -> service.reEvaluateAttentionItem(splitAttId, actorId));
    }

    @Test
    void workerReturnsSkippedWhenShedLockBusy() {
        RmVendorDcInboxPort inboxPort = mock(RmVendorDcInboxPort.class);
        RmVendorDcConsumerService service = mock(RmVendorDcConsumerService.class);
        when(inboxPort.isVendorDcLive()).thenReturn(true);
        LockProvider busyLock = cfg -> Optional.empty();

        RmVendorDcIntakeWorker worker = new RmVendorDcIntakeWorker(
                inboxPort, service,
                new org.springframework.beans.factory.ObjectProvider<>() {
                    @Override public LockProvider getObject(Object... args) { return busyLock; }
                    @Override public LockProvider getIfAvailable() { return busyLock; }
                    @Override public LockProvider getIfUnique() { return busyLock; }
                    @Override public LockProvider getObject() { return busyLock; }
                },
                null);

        WorkerRunResult result = worker.runOnce();
        assertEquals(WorkerOutcome.SKIPPED_ALREADY_RUNNING, result.outcome());
        verify(service, never()).consumePendingBatch(anyInt());
    }
}
