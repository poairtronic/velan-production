package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.internal.domain.RmMappedItem;
import java.util.List;

/**
 * Application port for fetching raw+normalized RM records when {@link RmConnectorMode#LIVE} is active.
 */
public interface RmLiveFetchPort {

    record RmSizeCardSnapshot(
            List<RmMappedItem<SizeCardIntakeNotice>> items,
            List<String> seenRmScIds,
            boolean fullSnapshot,
            List<com.velan.production.integration.api.RmScPollCompletedEvent.AutoImportFailure> skippedItems) {
        public RmSizeCardSnapshot {
            skippedItems = skippedItems == null ? List.of() : List.copyOf(skippedItems);
        }

        public RmSizeCardSnapshot(
                List<RmMappedItem<SizeCardIntakeNotice>> items,
                List<String> seenRmScIds,
                boolean fullSnapshot) {
            this(items, seenRmScIds, fullSnapshot, List.of());
        }
    }

    RmConnectorMode effectiveMode();

    boolean isEnabled();

    IntegrationResult<List<RmMappedItem<SizeCardIntakeNotice>>> fetchSizeCards();

    default IntegrationResult<RmSizeCardSnapshot> fetchSizeCardsSnapshot() {
        IntegrationResult<List<RmMappedItem<SizeCardIntakeNotice>>> res = fetchSizeCards();
        if (!res.isAvailable()) {
            return IntegrationResult.failed(res.message());
        }
        List<String> seenIds = res.data().stream()
                .map(item -> item.dto().rmScId())
                .filter(id -> id != null && !id.isBlank())
                .map(id -> id.trim())
                .distinct()
                .toList();
        return IntegrationResult.available(new RmSizeCardSnapshot(res.data(), seenIds, true));
    }

    IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> fetchMaterialIssues();

    IntegrationResult<List<RmMappedItem<VendorReturnNotice>>> fetchVendorReturns();

    IntegrationResult<List<RmMappedItem<EcrReplacementIssueNotice>>> fetchEcrIssues();
}
