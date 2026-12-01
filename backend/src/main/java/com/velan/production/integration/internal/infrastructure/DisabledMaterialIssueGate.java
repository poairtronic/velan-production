package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.MaterialIssueNotice;
import java.time.Instant;
import java.util.List;

/**
 * Disabled stub for RM material issue gate. Never returns issued=true.
 */
class DisabledMaterialIssueGate implements MaterialIssueGate {

    @Override
    public IntegrationResult<Boolean> isIssued(String sizeCardNo, String productName) {
        return IntegrationResult.disabled();
    }

    @Override
    public IntegrationResult<Boolean> isReplacementMaterialIssued(String ecrReportNumber) {
        return IntegrationResult.disabled();
    }

    @Override
    public IntegrationResult<List<MaterialIssueNotice>> fetchMaterialIssuesSince(Instant since) {
        return IntegrationResult.disabled();
    }

    @Override
    public IntegrationResult<List<EcrReplacementIssueNotice>> fetchReplacementIssuesSince(Instant since) {
        return IntegrationResult.disabled();
    }
}
