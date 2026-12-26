package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.order.api.ScStageDtos.ScProductStageHistoryResponse;
import com.velan.production.order.api.ScStageDtos.ScStagePageResponse;
import com.velan.production.order.api.ScStageDtos.ScStageSummaryResponse;
import com.velan.production.shared.error.NotFoundException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ScStageServiceTests {

    @Test
    void formatQcLabel_appendsQcForInHouseAndVendorOnly() {
        assertEquals("Turning QC", ScStageService.formatQcLabel("Turning", "IN_HOUSE"));
        assertEquals("Grinding QC", ScStageService.formatQcLabel("Grinding", "VENDOR"));
        assertEquals("Final Inspection", ScStageService.formatQcLabel("Final Inspection", "QC"));
        assertEquals("Turning QC", ScStageService.formatQcLabel("Turning QC", "IN_HOUSE"));
        assertEquals("Boring qc", ScStageService.formatQcLabel("Boring qc", "IN_HOUSE"));
        assertEquals("QC", ScStageService.formatQcLabel("   ", "IN_HOUSE"));
        assertEquals("QC", ScStageService.formatQcLabel(null, "IN_HOUSE"));
    }

    @Test
    void listStages_normalizesFiltersAndClampsPagination() {
        ScStageRepository repo = mock(ScStageRepository.class);
        ScStagePageResponse empty = new ScStagePageResponse(
                List.of(),
                new ScStageSummaryResponse(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
                0,
                100,
                0,
                0);
        when(repo.findStages(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
                .thenReturn(empty);

        ScStageService service = new ScStageService(repo);
        service.listStages("  2677  ", "waiting_hall", "ALL", "  Turning QC ", -5, 500);

        ArgumentCaptor<String> qCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> statusCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> scStatusCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> stageCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Integer> pageCap = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> sizeCap = ArgumentCaptor.forClass(Integer.class);

        verify(repo).findStages(
                qCap.capture(),
                statusCap.capture(),
                scStatusCap.capture(),
                stageCap.capture(),
                pageCap.capture(),
                sizeCap.capture());

        assertEquals("2677", qCap.getValue());
        assertEquals("WAITING_HALL", statusCap.getValue());
        assertNull(scStatusCap.getValue());
        assertEquals("Turning QC", stageCap.getValue());
        assertEquals(0, pageCap.getValue());
        assertEquals(ScStageService.MAX_PAGE_SIZE, sizeCap.getValue());
    }

    @Test
    void listStages_ignoresInvalidStatusFiltersAndUsesDefaultSize() {
        ScStageRepository repo = mock(ScStageRepository.class);
        ScStageService service = new ScStageService(repo);

        service.listStages("   ", "INVALID_STATUS", "BOGUS", "", null, null);

        verify(repo).findStages(null, null, null, null, 0, ScStageService.DEFAULT_PAGE_SIZE);
    }

    @Test
    void getProductStageHistory_throwsWhenMissing() {
        ScStageRepository repo = mock(ScStageRepository.class);
        UUID id = UUID.randomUUID();
        when(repo.findProductStageHistory(id)).thenReturn(null);

        ScStageService service = new ScStageService(repo);
        assertThrows(NotFoundException.class, () -> service.getProductStageHistory(id));
    }

    @Test
    void getProductStageHistory_returnsRepositoryResult() {
        ScStageRepository repo = mock(ScStageRepository.class);
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        ScProductStageHistoryResponse expected = new ScProductStageHistoryResponse(
                scId, "2677", scProductId, "Shaft", 10, List.of());
        when(repo.findProductStageHistory(scProductId)).thenReturn(expected);

        ScStageService service = new ScStageService(repo);
        assertEquals(expected, service.getProductStageHistory(scProductId));
    }
}
