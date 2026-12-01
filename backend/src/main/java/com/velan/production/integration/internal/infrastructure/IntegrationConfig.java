package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrGateway;
import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.SizeCardIntakeSource;
import com.velan.production.integration.api.VendorReturnSource;
import com.velan.production.integration.api.domain.RmConnectorMode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Wires integration port beans according to {@code app.integration.rm.mode} and {@code app.integration.ecr.enabled}.
 * Refuses {@code FAKE} mode in the {@code prod} profile and fails fast on {@code LIVE} until 13.4 provides the client.
 */
@Configuration
public class IntegrationConfig {

    private static final String RM_NOT_IMPLEMENTED =
            "RM integration enabled but connector is not implemented yet (phases 13–14)";
    private static final String RM_FAKE_FORBIDDEN_IN_PROD =
            "RM integration FAKE mode is forbidden in the prod profile";
    private static final String ECR_NOT_IMPLEMENTED =
            "ECR integration enabled but connector is not implemented yet (phases 13–14)";

    @Bean
    @ConditionalOnMissingBean(SizeCardIntakeSource.class)
    public SizeCardIntakeSource sizeCardIntakeSource(IntegrationProperties properties, Environment environment) {
        return switch (resolveRmMode(properties, environment)) {
            case DISABLED -> new DisabledSizeCardIntakeSource();
            case FAKE -> new FakeSizeCardIntakeSource();
            case LIVE -> throw new IllegalStateException(RM_NOT_IMPLEMENTED);
        };
    }

    @Bean
    @ConditionalOnMissingBean(MaterialIssueGate.class)
    public MaterialIssueGate materialIssueGate(IntegrationProperties properties, Environment environment) {
        return switch (resolveRmMode(properties, environment)) {
            case DISABLED -> new DisabledMaterialIssueGate();
            case FAKE -> new FakeMaterialIssueGate();
            case LIVE -> throw new IllegalStateException(RM_NOT_IMPLEMENTED);
        };
    }

    @Bean
    @ConditionalOnMissingBean(VendorReturnSource.class)
    public VendorReturnSource vendorReturnSource(IntegrationProperties properties, Environment environment) {
        return switch (resolveRmMode(properties, environment)) {
            case DISABLED -> new DisabledVendorReturnSource();
            case FAKE -> new FakeVendorReturnSource();
            case LIVE -> throw new IllegalStateException(RM_NOT_IMPLEMENTED);
        };
    }

    @Bean
    @ConditionalOnMissingBean(EcrGateway.class)
    public EcrGateway ecrGateway(IntegrationProperties properties) {
        if (properties.ecr().enabled()) {
            throw new IllegalStateException(ECR_NOT_IMPLEMENTED);
        }
        return new DisabledEcrGateway();
    }

    private static RmConnectorMode resolveRmMode(IntegrationProperties properties, Environment environment) {
        RmConnectorMode effective = properties.rm().effectiveMode();
        if (effective == RmConnectorMode.FAKE && environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException(RM_FAKE_FORBIDDEN_IN_PROD);
        }
        return effective;
    }
}
