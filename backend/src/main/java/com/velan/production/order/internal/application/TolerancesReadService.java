package com.velan.production.order.internal.application;

import com.velan.production.order.api.PieceOperationTolerancesResponse;
import com.velan.production.order.api.ProductTolerancesResponse;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.shared.error.MasterDataErrors;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TolerancesReadService implements StepTolerancesReadPort {

    private final OrderRepository repository;

    public TolerancesReadService(OrderRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public ProductTolerancesResponse getProductTolerances(UUID scId, UUID scProductId) {
        OrderRepository.ToleranceProductHeaderRow header = repository.findToleranceProductHeader(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        List<OrderRepository.ToleranceStepRow> steps = repository.findToleranceStepsForProduct(scId, scProductId);
        List<OrderRepository.ToleranceParameterRow> params =
                repository.findToleranceParametersForProduct(scId, scProductId);
        return TolerancesReadMapper.toProductTolerancesResponse(header, steps, params);
    }

    @Transactional(readOnly = true)
    public PieceOperationTolerancesResponse getPieceOperationTolerances(UUID pieceOperationId) {
        OrderRepository.PieceOperationToleranceHeaderRow header =
                repository.findPieceOperationToleranceHeader(pieceOperationId)
                        .orElseThrow(() -> MasterDataErrors.notFound("PieceOperation", pieceOperationId));
        List<OrderRepository.ToleranceParameterRow> params =
                repository.findToleranceParametersForStep(header.snapshotStepId());
        List<ToleranceParameterResponse> mapped = TolerancesReadMapper.toParameterResponses(params);
        return new PieceOperationTolerancesResponse(
                header.pieceOperationId(),
                header.pieceId(),
                header.serialNumber(),
                header.scProductId(),
                header.stepOrder(),
                header.operationCode(),
                header.operationName(),
                mapped);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ToleranceParameterResponse> getStepTolerances(UUID snapshotStepId) {
        return TolerancesReadMapper.toParameterResponses(
                repository.findToleranceParametersForStep(snapshotStepId));
    }
}
