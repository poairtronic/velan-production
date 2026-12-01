package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.SizeCardIntakeSource;
import com.velan.production.integration.internal.domain.RmMappedItem;
import java.time.Instant;
import java.util.List;

/**
 * LIVE implementation of {@link SizeCardIntakeSource} backed by {@link RmHttpClient}.
 */
class LiveSizeCardIntakeSource implements SizeCardIntakeSource {

    private final RmHttpClient client;

    LiveSizeCardIntakeSource(RmHttpClient client) {
        this.client = client;
    }

    @Override
    public IntegrationResult<List<SizeCardIntakeNotice>> fetchSince(Instant since) {
        IntegrationResult<List<RmMappedItem<SizeCardIntakeNotice>>> res = client.fetchSizeCards();
        if (!res.isAvailable()) {
            return IntegrationResult.failed(res.message());
        }
        return IntegrationResult.available(res.data().stream().map(item -> item.dto()).toList());
    }
}
