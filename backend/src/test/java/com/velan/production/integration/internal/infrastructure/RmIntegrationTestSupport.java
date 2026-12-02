package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.RmScInboxPort;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.api.domain.RmContractVersion;
import com.velan.production.integration.internal.application.RmLiveFetchPort;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.integration.internal.domain.RmMappedItem;
import com.velan.production.integration.internal.domain.RmSyncCursorRepository;
import com.velan.production.integration.internal.domain.RmSyncHistoryRepository;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test factory exposing package-private JDBC repositories to {@code integration.api} tests.
 */
public final class RmIntegrationTestSupport {

    private RmIntegrationTestSupport() {
    }

    public static RmInboxRepository inboxRepository(JdbcTemplate jdbc) {
        return new JdbcRmInboxRepository(providerOf(jdbc));
    }

    public static RmSyncCursorRepository cursorRepository(JdbcTemplate jdbc) {
        return new JdbcRmSyncCursorRepository(providerOf(jdbc));
    }

    public static RmSyncHistoryRepository historyRepository(JdbcTemplate jdbc) {
        return new JdbcRmSyncHistoryRepository(providerOf(jdbc));
    }

    public static RmScInboxPort scInboxPort(
            JdbcTemplate jdbc,
            RmContractVersion contractVersion,
            int batchSize,
            Duration timeBudget,
            int maxRetries) {
        IntegrationProperties.RmIntakeProperties intake = new IntegrationProperties.RmIntakeProperties(
                true, Duration.ofSeconds(30), batchSize, timeBudget, maxRetries);
        IntegrationProperties.RmProperties rm = new IntegrationProperties.RmProperties(
                true, RmConnectorMode.FAKE, null, null, null,
                Duration.ofMinutes(5), Duration.ofSeconds(5), Duration.ofSeconds(15),
                3, Duration.ofSeconds(2), 90, contractVersion, intake);
        IntegrationProperties props = new IntegrationProperties(
                rm, IntegrationProperties.EcrProperties.disabledDefaults());
        ObjectMapper mapper = JsonMapper.builder().build();
        return new RmScInboxAdapter(
                props, inboxRepository(jdbc), cursorRepository(jdbc), providerOf(mapper));
    }

    public static RmLiveFetchPort disabledFetchPort() {
        return new RmLiveFetchPort() {
            @Override public RmConnectorMode effectiveMode() { return RmConnectorMode.DISABLED; }
            @Override public boolean isEnabled() { return false; }
            @Override public IntegrationResult<List<RmMappedItem<SizeCardIntakeNotice>>> fetchSizeCards() {
                return IntegrationResult.disabled();
            }
            @Override public IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> fetchMaterialIssues() {
                return IntegrationResult.disabled();
            }
            @Override public IntegrationResult<List<RmMappedItem<VendorReturnNotice>>> fetchVendorReturns() {
                return IntegrationResult.disabled();
            }
            @Override public IntegrationResult<List<RmMappedItem<EcrReplacementIssueNotice>>> fetchEcrIssues() {
                return IntegrationResult.disabled();
            }
        };
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }
}
