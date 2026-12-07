package com.velan.production.order.internal.application;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.order.api.MaterialOverrideResponse;
import com.velan.production.order.api.MaterialReasonRequest;
import com.velan.production.order.api.MaterialStatusResponse;
import com.velan.production.order.internal.domain.MaterialSource;
import com.velan.production.order.internal.domain.MaterialStatus;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ServiceUnavailableException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MaterialStatusServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    @Mock
    private MaterialGateRepository repository;
    @Mock
    private MaterialUnblockService unblockService;
    @Mock
    private MaterialIssueGate materialIssueGate;
    @Mock
    private IdempotencyService idempotencyService;
    @Mock
    private AuditService auditService;

    private MaterialStatusService service() {
        return new MaterialStatusService(
                repository,
                unblockService,
                materialIssueGate,
                idempotencyService,
                auditService,
                JsonMapper.builder().build(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void applyRmSnapshotUpdatesSetHalvesUnblocksAndCreatesAttentionWhenRmShowsLess() {
        UUID scId = UUID.randomUUID();
        UUID spHm = UUID.randomUUID();
        UUID spLm = UUID.randomUUID();

        when(repository.lockScProductsByIdOrder(scId)).thenReturn(List.of(
                new MaterialGateRepository.LockedProductRow(spHm, scId, UUID.randomUUID(), "SRG hm", 50, "RM-1", "HM"),
                new MaterialGateRepository.LockedProductRow(spLm, scId, UUID.randomUUID(), "SRG lm", 50, "RM-1", "LM")));
        when(repository.lockSizeCardHeader(scId))
                .thenReturn(Optional.of(new MaterialGateRepository.LockedSizeCardRow(scId, "SC-1", ScStatus.ACTIVE, "rm-sc-1")));
        when(repository.lockMaterialRowsByProductIds(List.of(spHm, spLm))).thenReturn(Map.of(
                spHm, new MaterialGateRepository.MaterialStateRow(
                        UUID.randomUUID(), spHm, scId, MaterialStatus.ISSUED, MaterialSource.MANUAL,
                        null, null, null, NOW, NOW, UUID.randomUUID(), "Manual urgent release", null, null, null, 0L)));

        // RM reports only 40 issued out of 100 -> spHm stays MANUAL ISSUED + MATERIAL_REDUCED, spLm becomes PARTIALLY_ISSUED
        MaterialIssueNotice notice = new MaterialIssueNotice(
                "rm-sc-1", "SC-1", "RM-1", "SRG", true,
                new BigDecimal("40"), new BigDecimal("100"), "ISS-1", NOW);

        when(unblockService.unblockForIssuedProducts(eq(scId), eq(List.of(spHm)), any(), eq(NOW), anyString()))
                .thenReturn(50);

        var res = service().applyRmSnapshot(scId, List.of(notice));
        assertEquals(2, res.updatedProducts());
        assertEquals(50, res.unblockedPieces());
        verify(repository).insertAttentionIfAbsent(
                eq(RmAttentionReasonCode.MATERIAL_REDUCED), eq("rm-sc-1"), eq(scId), eq("RM-1"), eq("SC-1"), anyString(), anyString(), eq(NOW));
        verify(repository).insertAttentionIfAbsent(
                eq(RmAttentionReasonCode.MATERIAL_READY), eq("rm-sc-1"), eq(scId), eq("RM-1"), eq("SC-1"), anyString(), anyString(), eq(NOW));
    }

    @Test
    void manualOverrideValidatesReasonIdempotencyAndAppliesToBothSetHalves() {
        UUID scId = UUID.randomUUID();
        UUID spHm = UUID.randomUUID();
        UUID spLm = UUID.randomUUID();
        MaterialStatusService svc = service();

        assertThrows(ValidationException.class,
                () -> svc.manualOverride(scId, spHm, new MaterialReasonRequest("valid reason 123"), " "));
        assertThrows(ValidationException.class,
                () -> svc.manualOverride(scId, spHm, new MaterialReasonRequest("too short"), "key-1"));

        when(idempotencyService.begin(anyString(), anyString())).thenReturn(Optional.empty());
        when(repository.lockScProductsByIdOrder(scId)).thenReturn(List.of(
                new MaterialGateRepository.LockedProductRow(spHm, scId, UUID.randomUUID(), "SRG hm", 50, "RM-1", "HM"),
                new MaterialGateRepository.LockedProductRow(spLm, scId, UUID.randomUUID(), "SRG lm", 50, "RM-1", "LM")));
        when(repository.lockSizeCardHeader(scId))
                .thenReturn(Optional.of(new MaterialGateRepository.LockedSizeCardRow(scId, "SC-1", ScStatus.ACTIVE, "rm-sc-1")));
        when(repository.lockMaterialRowsByProductIds(List.of(spHm, spLm))).thenReturn(Map.of());
        when(unblockService.unblockForIssuedProducts(eq(scId), eq(List.of(spHm, spLm)), any(), eq(NOW), anyString()))
                .thenReturn(100);

        MaterialOverrideResponse resp = svc.manualOverride(
                scId, spHm, new MaterialReasonRequest("Stores confirmed physical bar receipt"), "key-2");
        assertEquals("ISSUED", resp.status());
        assertEquals("MANUAL", resp.source());
        assertEquals(100, resp.unblockedPieces());
        assertEquals(2, resp.affectedProducts().size());
        verify(idempotencyService).complete(anyString(), anyString());
    }

    @Test
    void revokeRejectsRmSourcedAndStartedOperationsAndRevertsManualWhenUnstarted() {
        UUID scId = UUID.randomUUID();
        UUID spId = UUID.randomUUID();
        MaterialStatusService svc = service();

        when(idempotencyService.begin(anyString(), anyString())).thenReturn(Optional.empty());
        when(repository.lockScProductsByIdOrder(scId)).thenReturn(List.of(
                new MaterialGateRepository.LockedProductRow(spId, scId, UUID.randomUUID(), "Body", 10, "RM-2", null)));
        when(repository.lockSizeCardHeader(scId))
                .thenReturn(Optional.of(new MaterialGateRepository.LockedSizeCardRow(scId, "SC-2", ScStatus.ACTIVE, null)));

        // RM-sourced cannot be revoked -> 422
        when(repository.lockMaterialRowsByProductIds(List.of(spId))).thenReturn(Map.of(
                spId, new MaterialGateRepository.MaterialStateRow(
                        UUID.randomUUID(), spId, scId, MaterialStatus.ISSUED, MaterialSource.RM,
                        "ISS-1", BigDecimal.TEN, BigDecimal.TEN, NOW, NOW, null, null, null, null, null, 0L)));
        assertThrows(BusinessRuleException.class,
                () -> svc.revokeManualOverride(scId, spId, new MaterialReasonRequest("Wrong RM item selected"), "rk-1"));

        // MANUAL but operation already started -> 422
        when(repository.lockMaterialRowsByProductIds(List.of(spId))).thenReturn(Map.of(
                spId, new MaterialGateRepository.MaterialStateRow(
                        UUID.randomUUID(), spId, scId, MaterialStatus.ISSUED, MaterialSource.MANUAL,
                        null, null, null, NOW, NOW, UUID.randomUUID(), "Manual release", null, null, null, 0L)));
        when(repository.existsStartedOperationForProducts(scId, List.of(spId))).thenReturn(true);
        assertThrows(BusinessRuleException.class,
                () -> svc.revokeManualOverride(scId, spId, new MaterialReasonRequest("Wrong RM item selected"), "rk-2"));

        // MANUAL and unstarted -> T03R reverts pieces and first op
        when(repository.existsStartedOperationForProducts(scId, List.of(spId))).thenReturn(false);
        UUID p1 = UUID.randomUUID();
        when(repository.revertInProductionPieces(scId, List.of(spId), NOW)).thenReturn(List.of(p1));

        MaterialOverrideResponse resp = svc.revokeManualOverride(
                scId, spId, new MaterialReasonRequest("Entered on wrong Size Card"), "rk-3");
        assertEquals("NOT_ISSUED", resp.status());
        assertEquals(1, resp.revertedPieces());
        verify(repository).insertPieceMaterialEventsBatch(
                eq(scId), eq(List.of(p1)), eq("MATERIAL_GATE_REVOKED"), eq("IN_PRODUCTION"), eq("AWAITING_MATERIAL"), any(), eq(NOW), anyString());
        verify(repository).unreadyFirstOperations(scId, List.of(p1));
    }

    @Test
    void refreshThrowsServiceUnavailableWhenRmDownAndReadHandles404AndRmShowsLess() {
        UUID scId = UUID.randomUUID();
        UUID spId = UUID.randomUUID();
        MaterialStatusService svc = service();

        when(repository.findSizeCardHeaderReadOnly(scId))
                .thenReturn(Optional.of(new MaterialGateRepository.LockedSizeCardRow(scId, "SC-3", ScStatus.ACTIVE, null)));
        when(materialIssueGate.fetchMaterialIssuesSince(Instant.EPOCH))
                .thenReturn(IntegrationResult.failed("timeout"));
        assertThrows(ServiceUnavailableException.class, () -> svc.refreshFromRm(scId));
        verify(repository, never()).upsertMaterialRows(any());

        UUID missingSc = UUID.randomUUID();
        when(repository.findSizeCardHeaderReadOnly(missingSc)).thenReturn(Optional.empty());
        assertThrows(NotFoundException.class, () -> svc.getMaterialStatus(missingSc));

        lenient().when(repository.findMaterialReadRows(scId)).thenReturn(List.of(
                new MaterialGateRepository.MaterialReadRow(
                        spId, "Body", 10, "RM-3", null,
                        MaterialStatus.ISSUED, MaterialSource.MANUAL,
                        new BigDecimal("4"), new BigDecimal("10"), null,
                        NOW, NOW, UUID.randomUUID(), "PM", "Urgent", null, null, null, null)));
        lenient().when(repository.countPiecesByGateStatus(scId))
                .thenReturn(Map.of(spId, new MaterialGateRepository.PieceGateCounts(0, 10)));

        MaterialStatusResponse status = svc.getMaterialStatus(scId);
        assertEquals(1, status.products().size());
        assertTrue(status.products().getFirst().rmShowsLess());
        assertEquals(10, status.products().getFirst().piecesInProduction());
    }
}
