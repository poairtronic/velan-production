package com.velan.production.reconciliation.internal.application;

import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.reconciliation.api.ReconciliationController;
import com.velan.production.reconciliation.internal.domain.ReconciliationTriggerType;
import com.velan.production.shared.error.ValidationException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReconciliationPhase425Tests {

    @Test
    void runServiceSendsOneSummaryNotificationToAdminAndPmOnNewHighItems() {
        ReconciliationRepository repo = mock(ReconciliationRepository.class);
        ScReconciliationQueryPort scPort = mock(ScReconciliationQueryPort.class);
        VendorDcAndEcrReconciliationQueryPort dcPort = mock(VendorDcAndEcrReconciliationQueryPort.class);
        NotificationProducerPort notifPort = mock(NotificationProducerPort.class);

        UUID runId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();

        when(repo.insertRun(any(), any(), any())).thenReturn(runId);
        when(scPort.loadSnapshot()).thenReturn(new ScReconciliationData(
                List.of(new ScReconciliationData.RmRegistryRow("rm-1", "SC-1", "STORES_PENDING", false, null)),
                List.of(), List.of(), List.of(), List.of(), Map.of(), false, Map.of()));
        when(dcPort.loadSnapshot(any(), any())).thenReturn(new VendorDcAndEcrReconciliationData(
                null, Instant.now(), List.of(), List.of(), List.of(), Set.of(), List.of(), List.of()));
        when(repo.findFingerprintsInEarlierCompletedRuns(runId)).thenReturn(Set.of());
        when(repo.findAcknowledgementsByFingerprints(any())).thenReturn(Map.of());

        ReconciliationRunService service = new ReconciliationRunService(repo, scPort, dcPort, notifPort);
        service.executeRun(ReconciliationTriggerType.MANUAL, adminId, null);

        verify(repo).markRunCompleted(eq(runId), any(), eq(1), eq(1), eq(0), eq(0));
        verify(notifPort).publish(any());
    }

    @Test
    void failedRunIsMarkedFailedAndSendsNoNotification() {
        ReconciliationRepository repo = mock(ReconciliationRepository.class);
        ScReconciliationQueryPort scPort = mock(ScReconciliationQueryPort.class);
        VendorDcAndEcrReconciliationQueryPort dcPort = mock(VendorDcAndEcrReconciliationQueryPort.class);
        NotificationProducerPort notifPort = mock(NotificationProducerPort.class);

        UUID runId = UUID.randomUUID();
        when(repo.insertRun(any(), any(), any())).thenReturn(runId);
        when(scPort.loadSnapshot()).thenThrow(new RuntimeException("db timeout"));

        ReconciliationRunService service = new ReconciliationRunService(repo, scPort, dcPort, notifPort);
        assertThrows(RuntimeException.class, () -> service.executeRun(ReconciliationTriggerType.SCHEDULED, null, null));

        verify(repo).markRunFailed(eq(runId), any(), eq("db timeout"));
        verify(notifPort, never()).publish(any());
    }

    @Test
    void acknowledgeRequiresAtLeast10Characters() {
        ReconciliationController controller = new ReconciliationController(
                mock(ReconciliationRunService.class),
                mock(ReconciliationRepository.class),
                mock(com.velan.production.shared.audit.AuditService.class));

        assertThrows(ValidationException.class, () ->
                controller.acknowledge("fp-1", new ReconciliationController.AcknowledgeRequest("short"), null));
    }

    @Test
    void controllerEndpointsEnforceReconciliationPermissions() throws NoSuchMethodException {
        Method startRun = ReconciliationController.class.getMethod("startRun", com.velan.production.shared.security.AuthenticatedUser.class);
        Method listRuns = ReconciliationController.class.getMethod("listRuns", int.class, int.class);
        Method dashboardCounts = ReconciliationController.class.getMethod("dashboardCounts");

        assertEquals("@permissions.has('RECONCILIATION_MANAGE')", startRun.getAnnotation(PreAuthorize.class).value());
        assertEquals("@permissions.has('RECONCILIATION_VIEW')", listRuns.getAnnotation(PreAuthorize.class).value());
        assertEquals("@permissions.has('RECONCILIATION_VIEW')", dashboardCounts.getAnnotation(PreAuthorize.class).value());
    }
}
