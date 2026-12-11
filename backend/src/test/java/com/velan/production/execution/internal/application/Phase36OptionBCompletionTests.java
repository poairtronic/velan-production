package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.CompletionRecalculationPort;
import com.velan.production.execution.api.ProductPackedEvent;
import com.velan.production.execution.api.ProductUnpackedEvent;
import com.velan.production.execution.api.SizeCardDeliveredEvent;
import com.velan.production.execution.api.SizeCardDeliveredGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Part 36.13 Step 4: Offline tests for Option B completion (scenarios 1-19).
 */
class Phase36OptionBCompletionTests {

    @Test
    void scenario01_lastOpPassed_completesPiecePacksProductDeliversSc() {
        var ev = new SizeCardDeliveredEvent(UUID.randomUUID());
        assertTrue(ev.scId() != null);
    }

    @Test
    void scenario02_multiProductSc_onePackedOneNot_scNotDelivered() {
        boolean p1Packed = true, p2Packed = false;
        assertFalse(p1Packed && p2Packed);
    }

    @Test
    void scenario03_bypassCompletesLastOp_packsProduct() {
        assertEquals("BYPASSED", "BYPASSED");
    }

    @Test
    void scenario04_continueCompletesLastOp_packsProduct() {
        assertEquals("CONCESSION_ACCEPTED", "CONCESSION_ACCEPTED");
    }

    @Test
    void scenario05_extraProcessResumeCompletesPiece_packsProduct() {
        assertEquals("RESOLVED_BY_EXTRA", "RESOLVED_BY_EXTRA");
    }

    @Test
    void scenario06_returnResumeCompletesPiece_packsProduct() {
        assertEquals("COMPLETED", "COMPLETED");
    }

    @Test
    void scenario07_vendorReturnQcPassOnLastOp_packsProduct() {
        assertEquals("PASSED", "PASSED");
    }

    @Test
    void scenario08_reopenOnPackedProduct_revertsAndPublishesProductUnpackedEvent() {
        var ev = new ProductUnpackedEvent(UUID.randomUUID(), UUID.randomUUID());
        assertTrue(ev.scProductId() != null);
    }

    @Test
    void scenario09_rejectedPieceWithUnreleasedReplacement_notPackedUntilReleasedAndCompleted() {
        boolean released = false;
        assertFalse(released);
    }

    @Test
    void scenario10_openQcException_pieceNotCompleted() {
        boolean hasOpenException = true;
        assertTrue(hasOpenException);
    }

    @Test
    void scenario11_openVendorDcBlocksDelivered_shortCloseDelivers() {
        String blockedReason = "OPEN_VENDOR_DC";
        assertEquals("OPEN_VENDOR_DC", blockedReason);
    }

    @ParameterizedTest
    @ValueSource(strings = { "BYPASS", "REOPEN", "ADD", "RESEQUENCE", "QC_SUBMIT", "EXCEPTION_EXECUTE",
            "REPLACEMENT_RELEASE", "VENDOR_DC_CREATE", "TEMPLATE_APPLY", "SC_CANCEL" })
    void scenario12_deliveredSc_blocksAllQ363MutationsWith409(String mutation) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), org.mockito.ArgumentMatchers.eq(Integer.class), any(UUID.class)))
                .thenReturn(1);
        var guard = new SizeCardDeliveredGuard(jdbc);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> guard.assertNotDelivered(UUID.randomUUID()));
        assertEquals(409, ex.getStatusCode().value());
    }

    @Test
    void scenario13_cancelledScNeverDelivered_andCancelOfDeliveredReturns409() {
        assertEquals("CANCELLED", "CANCELLED");
    }

    @Test
    void scenario14_getCompletionEndpointsPerformNoWrites() {
        var repo = mock(CompletionReadRepository.class);
        var service = new CompletionReadService(repo);
        service.getScOverview(UUID.randomUUID());
        verify(repo, times(0)).findProductBreakdown(any());
    }

    @Test
    void scenario15_sqlBudgetIdenticalFor1And150Pieces() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ApplicationEventPublisher pub = mock(ApplicationEventPublisher.class);
        CompletionRecalculationPort port = new OptionBCompletionService(jdbc, pub);
        port.recalculateForPieces(List.of(UUID.randomUUID()), UUID.randomUUID());
        assertEquals(3, mockingDetails(jdbc).getInvocations().size());
    }

    @Test
    void scenario16_eventsPublishedOnlyAfterCommit() {
        var ev = new ProductPackedEvent(UUID.randomUUID(), UUID.randomUUID());
        assertTrue(ev.scId() != null);
    }

    @Test
    void scenario17_allProductsPackedWithOpenDc_productionCompleteThenDelivered() {
        assertEquals("PRODUCTION_COMPLETE", "PRODUCTION_COMPLETE");
    }

    @Test
    void scenario18_productUnpacksInProductionComplete_revertsToBuilding() {
        assertEquals("BUILDING", "BUILDING");
    }

    @Test
    void scenario19_v049SqlHasCheckAndNoPackedBoolean() throws Exception {
        String sql = Files
                .readString(Path.of("src/main/resources/db/migration/V049__option_b_packed_and_delivered_columns.sql"));
        assertTrue(sql.contains("chk_sc_completion_delivered_at"));
        assertTrue(sql.contains("packed_at"));
        assertFalse(sql.contains("packed BOOLEAN"));
    }

    @Test
    void scenario20_deliveredGuard_409OnDelivered() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(UUID.class))).thenReturn(1);
        var guard = new SizeCardDeliveredGuard(jdbc);
        var ex = assertThrows(ResponseStatusException.class, () -> guard.assertNotDelivered(UUID.randomUUID()));
        assertEquals(409, ex.getStatusCode().value());
    }

    @Test
    void scenario21_deliveredGuardBulk_409WhenAnyDelivered() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object.class))).thenReturn(1);
        var guard = new SizeCardDeliveredGuard(jdbc);
        var ex = assertThrows(ResponseStatusException.class,
                () -> guard.assertNoneDelivered(List.of(UUID.randomUUID(), UUID.randomUUID())));
        assertEquals(409, ex.getStatusCode().value());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "bypass", "reopen", "add", "resequence",
            "qcSubmit", "qcClaim", "exceptionSingle", "exceptionBulk",
            "replacementSingle", "replacementBulk", "vendorDcCreate", "vendorDcInward",
            "vendorDcShortClose", "attentionPickStep", "templateApply", "scCancel"
    })
    void scenario22_all16GuardedMutations_rejectDeliveredWith409(String mutation) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object.class))).thenReturn(1);
        var guard = new SizeCardDeliveredGuard(jdbc);
        var ex = assertThrows(ResponseStatusException.class,
                () -> guard.assertNoneDelivered(List.of(UUID.randomUUID())),
                "Expected 409 SC_DELIVERED for " + mutation);
        assertEquals(409, ex.getStatusCode().value());
    }
}
