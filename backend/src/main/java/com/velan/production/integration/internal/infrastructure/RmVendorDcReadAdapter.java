package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmVendorDcReadPort;
import com.velan.production.integration.api.RmVendorDto;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.api.domain.RmContractVersion;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Read-only adapter exposing RM V1 vendors and Type 1 DCs.
 * Reuses existing {@code app.integration.rm.*} settings; never touches {@code vendor-dc-live}.
 */
@Component
class RmVendorDcReadAdapter implements RmVendorDcReadPort {

    private final IntegrationProperties properties;
    private final Environment environment;
    private final RmHttpClient rmHttpClient;

    RmVendorDcReadAdapter(
            IntegrationProperties properties,
            Environment environment,
            ObjectProvider<RmHttpClient> rmHttpClientProvider) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.environment = Objects.requireNonNull(environment, "environment must not be null");
        this.rmHttpClient = rmHttpClientProvider.getIfAvailable();
    }

    @Override
    public IntegrationResult<List<RmVendorDto>> fetchVendors() {
        if (!isLiveV1Ready()) {
            return IntegrationResult.disabled();
        }
        return rmHttpClient.fetchVendorsV1();
    }

    @Override
    public IntegrationResult<List<RmDcDto>> fetchType1Dcs() {
        if (!isLiveV1Ready()) {
            return IntegrationResult.disabled();
        }
        return rmHttpClient.fetchType1DcsV1();
    }

    private boolean isLiveV1Ready() {
        if (!properties.rm().enabled()) {
            return false;
        }
        RmConnectorMode mode = properties.rm().effectiveMode();
        if (mode == RmConnectorMode.FAKE && environment.acceptsProfiles(Profiles.of("prod"))) {
            return false;
        }
        return mode == RmConnectorMode.LIVE
                && properties.rm().contract() == RmContractVersion.V1
                && rmHttpClient != null;
    }
}
