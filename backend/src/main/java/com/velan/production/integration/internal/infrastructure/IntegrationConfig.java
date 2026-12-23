package com.velan.production.integration.internal.infrastructure;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.velan.production.integration.api.EcrGateway;
import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.SizeCardIntakeSource;
import com.velan.production.integration.api.VendorReturnSource;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.api.domain.RmContractVersion;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.client.RestClient;

/**
 * Wires integration port beans according to {@code app.integration.rm.mode} and {@code app.integration.ecr.enabled}.
 * Refuses {@code FAKE} mode in the {@code prod} profile and requires RM credentials/URL in {@code LIVE} mode.
 */
@Configuration
public class IntegrationConfig {

    private static final String RM_LIVE_MISSING_CONFIG =
            "RM LIVE mode requires RM_API_BASE_URL, RM_SERVICE_USERNAME, and RM_SERVICE_PASSWORD";
    private static final String RM_FAKE_FORBIDDEN_IN_PROD =
            "RM integration FAKE mode is forbidden in the prod profile";
    private static final String ECR_FAKE_FORBIDDEN_IN_PROD =
            "ECR integration FAKE mode is forbidden in the prod profile";
    private static final String ECR_LIVE_MISSING_CONFIG =
            "ECR LIVE mode requires ECR_API_BASE_URL and ECR_INTERNAL_SECRET";

    @Bean
    @ConditionalOnMissingBean(RmHttpClient.class)
    public RmHttpClient rmHttpClient(
            IntegrationProperties properties,
            Environment environment,
            ObjectProvider<RestClient.Builder> restClientBuilderProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        if (resolveRmMode(properties, environment) != RmConnectorMode.LIVE) {
            return null;
        }
        validateLiveConfig(properties.rm());
        RestClient.Builder builder = restClientBuilderProvider.getIfAvailable(RestClient::builder);
        ObjectMapper mapper = objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build());
        return new RmHttpClient(builder, properties.rm(), mapper);
    }

    @Bean
    @ConditionalOnMissingBean(SizeCardIntakeSource.class)
    public SizeCardIntakeSource sizeCardIntakeSource(
            IntegrationProperties properties,
            Environment environment,
            ObjectProvider<RmHttpClient> rmHttpClientProvider) {
        return switch (resolveRmMode(properties, environment)) {
            case DISABLED -> new DisabledSizeCardIntakeSource();
            case FAKE -> new FakeSizeCardIntakeSource();
            case LIVE -> new LiveSizeCardIntakeSource(requireClient(rmHttpClientProvider));
        };
    }

    @Bean
    @ConditionalOnMissingBean(MaterialIssueGate.class)
    public MaterialIssueGate materialIssueGate(
            IntegrationProperties properties,
            Environment environment,
            ObjectProvider<RmHttpClient> rmHttpClientProvider) {
        return switch (resolveRmMode(properties, environment)) {
            case DISABLED -> new DisabledMaterialIssueGate();
            case FAKE -> new FakeMaterialIssueGate();
            case LIVE -> new LiveMaterialIssueGate(requireClient(rmHttpClientProvider));
        };
    }

    @Bean
    @ConditionalOnMissingBean(VendorReturnSource.class)
    public VendorReturnSource vendorReturnSource(
            IntegrationProperties properties,
            Environment environment,
            ObjectProvider<RmHttpClient> rmHttpClientProvider) {
        return switch (resolveRmMode(properties, environment)) {
            case DISABLED -> new DisabledVendorReturnSource();
            case FAKE -> new FakeVendorReturnSource();
            case LIVE -> new LiveVendorReturnSource(requireClient(rmHttpClientProvider));
        };
    }

    @Bean
    @ConditionalOnMissingBean(EcrGateway.class)
    public EcrGateway ecrGateway(
            IntegrationProperties properties,
            Environment environment,
            ObjectProvider<RestClient.Builder> restClientBuilderProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        return switch (resolveEcrMode(properties, environment)) {
            case DISABLED -> new DisabledEcrGateway();
            case FAKE -> new FakeEcrGateway();
            case LIVE -> {
                validateEcrLiveConfig(properties.ecr());
                RestClient.Builder builder = restClientBuilderProvider.getIfAvailable(RestClient::builder);
                ObjectMapper mapper = objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build());
                yield new EcrHttpClient(builder, properties.ecr(), mapper);
            }
        };
    }

    private static void validateEcrLiveConfig(IntegrationProperties.EcrProperties ecr) {
        if (isBlank(ecr.baseUrl()) || isBlank(ecr.internalSecret())) {
            throw new IllegalStateException(ECR_LIVE_MISSING_CONFIG);
        }
        if (!ecr.isBaseUrlValidWhenPresent()) {
            throw new IllegalStateException("ECR_API_BASE_URL must be a valid http(s) URL");
        }
    }

    private static EcrConnectorMode resolveEcrMode(IntegrationProperties properties, Environment environment) {
        EcrConnectorMode effective = properties.ecr().effectiveMode();
        if (effective == EcrConnectorMode.FAKE && environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException(ECR_FAKE_FORBIDDEN_IN_PROD);
        }
        return effective;
    }

    private static RmConnectorMode resolveRmMode(IntegrationProperties properties, Environment environment) {
        RmConnectorMode effective = properties.rm().effectiveMode();
        if (effective == RmConnectorMode.FAKE && environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException(RM_FAKE_FORBIDDEN_IN_PROD);
        }
        return effective;
    }

    private static void validateLiveConfig(IntegrationProperties.RmProperties rm) {
        if (rm.contract() == RmContractVersion.V1) {
            if (isBlank(rm.baseUrl()) || isBlank(rm.integrationKey())) {
                throw new IllegalStateException("RM LIVE V1 mode requires RM_API_BASE_URL and RM_INTEGRATION_KEY");
            }
            return;
        }
        if (isBlank(rm.baseUrl()) || isBlank(rm.serviceAccountUsername()) || isBlank(rm.serviceAccountPassword())) {
            throw new IllegalStateException(RM_LIVE_MISSING_CONFIG);
        }
    }

    private static RmHttpClient requireClient(ObjectProvider<RmHttpClient> provider) {
        RmHttpClient client = provider.getIfAvailable();
        if (client == null) {
            throw new IllegalStateException(RM_LIVE_MISSING_CONFIG);
        }
        return client;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
