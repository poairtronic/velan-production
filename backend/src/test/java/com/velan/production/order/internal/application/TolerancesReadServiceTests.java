package com.velan.production.order.internal.application;

import com.velan.production.order.api.PieceOperationTolerancesResponse;
import com.velan.production.order.api.ProductTolerancesResponse;
import com.velan.production.shared.error.NotFoundException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TolerancesReadServiceTests {

    @Mock
    private OrderRepository repository;

    @InjectMocks
    private TolerancesReadService service;

    @Test
    void getProductTolerancesThrows404WhenMissing() {
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        when(repository.findToleranceProductHeader(scId, scProductId)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.getProductTolerances(scId, scProductId));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void getPieceOperationTolerancesThrows404WhenMissing() {
        UUID pieceOpId = UUID.randomUUID();
        when(repository.findPieceOperationToleranceHeader(pieceOpId)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.getPieceOperationTolerances(pieceOpId));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void getProductAndPieceOperationTolerancesReturnMappedDtos() {
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID pieceOpId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();

        when(repository.findToleranceProductHeader(scId, scProductId))
                .thenReturn(Optional.of(new OrderRepository.ToleranceProductHeaderRow(
                        scProductId, "Valve", 10, "COMPLETED")));
        when(repository.findToleranceStepsForProduct(scId, scProductId))
                .thenReturn(List.of(new OrderRepository.ToleranceStepRow(
                        stepId, 1, "OPERATION", "OP-1", "Mill")));
        when(repository.findToleranceParametersForProduct(scId, scProductId))
                .thenReturn(List.of(new OrderRepository.ToleranceParameterRow(
                        UUID.randomUUID(), stepId, "DIA", "Diameter", "DYNAMIC", "NUMERIC", "mm",
                        1, null, null, null, null, null,
                        new BigDecimal("19.9000"), new BigDecimal("20.0000"), new BigDecimal("20.1000"), true)));

        ProductTolerancesResponse prodResp = service.getProductTolerances(scId, scProductId);
        assertEquals("COMPLETED", prodResp.designStatus());
        assertEquals(0, prodResp.missingDynamicCount());
        assertEquals(1, prodResp.steps().size());

        when(repository.findPieceOperationToleranceHeader(pieceOpId))
                .thenReturn(Optional.of(new OrderRepository.PieceOperationToleranceHeaderRow(
                        pieceOpId, pieceId, "SC-1/Valve/001", scProductId, stepId, 1, "OP-1", "Mill")));
        when(repository.findToleranceParametersForStep(stepId))
                .thenReturn(List.of(new OrderRepository.ToleranceParameterRow(
                        UUID.randomUUID(), stepId, "DIA", "Diameter", "DYNAMIC", "NUMERIC", "mm",
                        1, null, null, null, null, null,
                        new BigDecimal("19.9000"), new BigDecimal("20.0000"), new BigDecimal("20.1000"), true)));

        PieceOperationTolerancesResponse poResp = service.getPieceOperationTolerances(pieceOpId);
        assertEquals(pieceOpId, poResp.pieceOperationId());
        assertEquals("SC-1/Valve/001", poResp.serialNumber());
        assertEquals(1, poResp.parameters().size());
    }
}
