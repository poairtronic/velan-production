package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.domain.EcrReplacementIssueStatus;
import java.time.Instant;
import java.util.List;

/**
 * Deterministic in-memory fake material issue gate for {@code app.integration.rm.mode=FAKE}.
 */
class FakeMaterialIssueGate implements MaterialIssueGate {

    @Override
    public IntegrationResult<Boolean> isIssued(String sizeCardNo, String productName) {
        boolean issued = FakeRmFixtures.MATERIAL_ISSUES.stream()
                .anyMatch(m -> m.scNumber().equalsIgnoreCase(sizeCardNo)
                        && m.productName().equalsIgnoreCase(productName)
                        && m.issued());
        return IntegrationResult.available(issued);
    }

    @Override
    public IntegrationResult<Boolean> isReplacementMaterialIssued(String ecrReportNumber) {
        boolean issued = FakeRmFixtures.ECR_ISSUES.stream()
                .anyMatch(e -> e.reportNumber().equalsIgnoreCase(ecrReportNumber)
                        && e.status() == EcrReplacementIssueStatus.ISSUED);
        return IntegrationResult.available(issued);
    }

    @Override
    public IntegrationResult<List<MaterialIssueNotice>> fetchMaterialIssuesSince(Instant since) {
        return IntegrationResult.available(FakeRmFixtures.MATERIAL_ISSUES);
    }

    @Override
    public IntegrationResult<List<EcrReplacementIssueNotice>> fetchReplacementIssuesSince(Instant since) {
        return IntegrationResult.available(FakeRmFixtures.ECR_ISSUES);
    }
}
