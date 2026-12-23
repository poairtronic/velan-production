package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.internal.application.RmLiveFetchPort;
import com.velan.production.integration.internal.domain.RmMappedItem;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Bridges {@link RmLiveFetchPort} in {@code application} to {@link RmHttpClient} in {@code infrastructure}.
 */
@Component
class RmLiveFetchAdapter implements RmLiveFetchPort {

    private final IntegrationProperties properties;
    private final Environment environment;
    private final RmHttpClient rmHttpClient;

    RmLiveFetchAdapter(
            IntegrationProperties properties,
            Environment environment,
            ObjectProvider<RmHttpClient> rmHttpClientProvider) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.environment = Objects.requireNonNull(environment, "environment must not be null");
        this.rmHttpClient = rmHttpClientProvider.getIfAvailable();
    }

    @Override
    public RmConnectorMode effectiveMode() {
        RmConnectorMode mode = properties.rm().effectiveMode();
        if (mode == RmConnectorMode.FAKE && environment.acceptsProfiles(Profiles.of("prod"))) {
            return RmConnectorMode.DISABLED;
        }
        return mode;
    }

    @Override
    public boolean isEnabled() {
        return properties.rm().enabled();
    }

    @Override
    public IntegrationResult<List<RmMappedItem<SizeCardIntakeNotice>>> fetchSizeCards() {
        if (rmHttpClient == null || effectiveMode() != RmConnectorMode.LIVE) {
            return IntegrationResult.disabled();
        }
        return rmHttpClient.fetchSizeCards();
    }

    @Override
    public IntegrationResult<RmSizeCardSnapshot> fetchSizeCardsSnapshot() {
        if (rmHttpClient == null || effectiveMode() != RmConnectorMode.LIVE) {
            return IntegrationResult.disabled();
        }
        return rmHttpClient.fetchSizeCardsSnapshot();
    }

    @Override
    public IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> fetchMaterialIssues() {
        if (rmHttpClient == null || effectiveMode() != RmConnectorMode.LIVE) {
            return IntegrationResult.disabled();
        }
        return rmHttpClient.fetchMaterialIssues();
    }

    @Override
    public IntegrationResult<List<RmMappedItem<VendorReturnNotice>>> fetchVendorReturns() {
        if (rmHttpClient == null || effectiveMode() != RmConnectorMode.LIVE) {
            return IntegrationResult.disabled();
        }
        return rmHttpClient.fetchVendorReturns();
    }

    @Override
    public IntegrationResult<List<RmMappedItem<EcrReplacementIssueNotice>>> fetchEcrIssues() {
        if (rmHttpClient == null || effectiveMode() != RmConnectorMode.LIVE) {
            return IntegrationResult.disabled();
        }
        return rmHttpClient.fetchEcrIssues();
    }
}
