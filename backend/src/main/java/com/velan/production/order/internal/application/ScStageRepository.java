package com.velan.production.order.internal.application;

import com.velan.production.order.api.ScStageDtos.ScProductStageHistoryResponse;
import com.velan.production.order.api.ScStageDtos.ScStagePageResponse;
import java.util.UUID;

public interface ScStageRepository {

    ScStagePageResponse findStages(
            String query,
            String stageStatus,
            String scStatus,
            String stageName,
            int page,
            int size);

    ScProductStageHistoryResponse findProductStageHistory(UUID scProductId);
}
