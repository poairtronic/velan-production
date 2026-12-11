package com.velan.production.quality.internal.application;

import com.velan.production.execution.api.ScLifecyclePort;
import com.velan.production.shared.audit.AuditService;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FinalQcServiceTests {

    private final FinalQcRepository repository = mock(FinalQcRepository.class);
    private final ScLifecyclePort scLifecyclePort = mock(ScLifecyclePort.class);
    private final AuditService auditService = mock(AuditService.class);
    private final FinalQcService service = new FinalQcService(repository, scLifecyclePort, auditService);

    private final UUID scId = UUID.randomUUID();
    private final UUID inspectorId = UUID.randomUUID();
    private final UUID inspectionId = UUID.randomUUID();

    @Test
    void rejectsFinalQcBeforeProductionComplete() {
        when(scLifecyclePort.findLifecycleStage(scId)).thenReturn(Optional.of("BUILDING"));

        assertThrows(IllegalStateException.class, () ->
                service.submitFinalQc(scId, inspectorId, "PASSED", "Looks good"));
        verify(scLifecyclePort, never()).advanceToFinalQcPassed(any(), any());
    }

    @Test
    void approvesFinalQcAndAdvancesLifecycleToFinalQcPassed() {
        when(scLifecyclePort.findLifecycleStage(scId)).thenReturn(Optional.of("PRODUCTION_COMPLETE"));
        when(repository.hasPassedFinalQc(scId)).thenReturn(false);
        when(repository.insertInspection(eq(scId), eq(inspectorId), eq("PASSED"), eq("OK"), any()))
                .thenReturn(inspectionId);

        var result = service.submitFinalQc(scId, inspectorId, "PASSED", "OK");

        assertEquals("PASSED", result.decision());
        assertEquals("FINAL_QC_PASSED", result.lifecycleStage());
        verify(scLifecyclePort).advanceToFinalQcPassed(scId, inspectorId);
        verify(auditService).record(any(), eq(inspectorId), eq(null));
    }

    @Test
    void recordsFailedFinalQcWithoutAdvancingLifecycle() {
        when(scLifecyclePort.findLifecycleStage(scId)).thenReturn(Optional.of("PRODUCTION_COMPLETE"));
        when(repository.hasPassedFinalQc(scId)).thenReturn(false);
        when(repository.insertInspection(eq(scId), eq(inspectorId), eq("FAILED"), eq("Defect found"), any()))
                .thenReturn(inspectionId);

        var result = service.submitFinalQc(scId, inspectorId, "FAILED", "Defect found");

        assertEquals("FAILED", result.decision());
        assertEquals("PRODUCTION_COMPLETE", result.lifecycleStage());
        verify(scLifecyclePort, never()).advanceToFinalQcPassed(any(), any());
    }

    @Test
    void preventsDuplicateFinalQcApproval() {
        when(scLifecyclePort.findLifecycleStage(scId)).thenReturn(Optional.of("PRODUCTION_COMPLETE"));
        when(repository.hasPassedFinalQc(scId)).thenReturn(true);

        assertThrows(IllegalStateException.class, () ->
                service.submitFinalQc(scId, inspectorId, "PASSED", "Duplicate"));
        verify(scLifecyclePort, never()).advanceToFinalQcPassed(any(), any());
    }
}
