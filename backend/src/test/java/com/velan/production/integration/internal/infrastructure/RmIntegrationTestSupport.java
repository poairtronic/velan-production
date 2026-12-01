package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.internal.application.RmLiveFetchPort;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.integration.internal.domain.RmMappedItem;
import com.velan.production.integration.internal.domain.RmSyncCursorRepository;
import com.velan.production.integration.internal.domain.RmSyncHistoryRepository;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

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
