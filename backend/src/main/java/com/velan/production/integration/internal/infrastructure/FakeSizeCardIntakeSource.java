package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.SizeCardIntakeSource;
import java.time.Instant;
import java.util.List;

/**
 * Deterministic in-memory fake Size Card intake source for {@code app.integration.rm.mode=FAKE}.
 */
class FakeSizeCardIntakeSource implements SizeCardIntakeSource {

    @Override
    public IntegrationResult<List<SizeCardIntakeNotice>> fetchSince(Instant since) {
        return IntegrationResult.available(FakeRmFixtures.SIZE_CARDS);
    }
}
