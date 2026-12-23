package com.velan.production.integration.api;

import java.time.Instant;
import java.util.List;

/**
 * Port for querying material issue readiness and ECR replacement material issuance from RM.
 * {@code ecrReportNumber} (formerly {@code productionRef}) is matched against ECR's returned report number.
 */
public interface MaterialIssueGate {

    IntegrationResult<Boolean> isIssued(String sizeCardNo, String productName);

    /**
     * Checks whether material has been issued in RM using stable {@code rmScId} + {@code rmItemId} keys
     * (never matching by product name).
     */
    default IntegrationResult<Boolean> isIssuedByRmId(String rmScId, String rmItemId) {
        return IntegrationResult.disabled();
    }

    /**
     * Checks whether replacement raw material has been issued in RM for the given ECR {@code reportNumber}.
     */
    IntegrationResult<Boolean> isReplacementMaterialIssued(String ecrReportNumber);

    default IntegrationResult<List<MaterialIssueNotice>> fetchMaterialIssuesSince(Instant since) {
        return IntegrationResult.disabled();
    }

    default IntegrationResult<List<EcrReplacementIssueNotice>> fetchReplacementIssuesSince(Instant since) {
        return IntegrationResult.disabled();
    }
}
