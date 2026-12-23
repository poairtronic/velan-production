package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.domain.EcrReplacementIssueStatus;
import com.velan.production.integration.internal.domain.RmMappedItem;
import java.time.Instant;
import java.util.List;

/**
 * LIVE implementation of {@link MaterialIssueGate} backed by {@link RmHttpClient}.
 */
class LiveMaterialIssueGate implements MaterialIssueGate {

    private final RmHttpClient client;

    LiveMaterialIssueGate(RmHttpClient client) {
        this.client = client;
    }

    @Override
    public IntegrationResult<Boolean> isIssued(String sizeCardNo, String productName) {
        IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> res = client.fetchMaterialIssues();
        if (!res.isAvailable()) {
            return IntegrationResult.failed(res.message());
        }
        boolean issued = res.data().stream()
                .map(item -> item.dto())
                .anyMatch(m -> m.scNumber().equalsIgnoreCase(sizeCardNo)
                        && m.productName().equalsIgnoreCase(productName)
                        && m.issued());
        return IntegrationResult.available(issued);
    }

    @Override
    public IntegrationResult<Boolean> isIssuedByRmId(String rmScId, String rmItemId) {
        if (rmScId == null || rmScId.isBlank() || rmItemId == null || rmItemId.isBlank()) {
            return IntegrationResult.available(false);
        }
        IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> res = client.fetchMaterialIssues();
        if (!res.isAvailable()) {
            return IntegrationResult.failed(res.message());
        }
        boolean issued = res.data().stream()
                .map(item -> item.dto())
                .anyMatch(m -> rmScId.equals(m.rmScId())
                        && rmItemId.equals(m.rmItemId())
                        && m.issued());
        return IntegrationResult.available(issued);
    }

    @Override
    public IntegrationResult<Boolean> isReplacementMaterialIssued(String ecrReportNumber) {
        IntegrationResult<List<RmMappedItem<EcrReplacementIssueNotice>>> res = client.fetchEcrIssues();
        if (!res.isAvailable()) {
            return IntegrationResult.failed(res.message());
        }
        boolean issued = res.data().stream()
                .map(item -> item.dto())
                .anyMatch(e -> e.reportNumber().equalsIgnoreCase(ecrReportNumber)
                        && e.status() == EcrReplacementIssueStatus.ISSUED);
        return IntegrationResult.available(issued);
    }

    @Override
    public IntegrationResult<List<MaterialIssueNotice>> fetchMaterialIssuesSince(Instant since) {
        IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> res = client.fetchMaterialIssues();
        if (!res.isAvailable()) {
            return IntegrationResult.failed(res.message());
        }
        return IntegrationResult.available(res.data().stream().map(item -> item.dto()).toList());
    }

    @Override
    public IntegrationResult<List<EcrReplacementIssueNotice>> fetchReplacementIssuesSince(Instant since) {
        IntegrationResult<List<RmMappedItem<EcrReplacementIssueNotice>>> res = client.fetchEcrIssues();
        if (!res.isAvailable()) {
            return IntegrationResult.failed(res.message());
        }
        return IntegrationResult.available(res.data().stream().map(item -> item.dto()).toList());
    }
}
