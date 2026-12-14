package com.velan.production.dashboard;

import com.velan.production.dashboard.QualityDashboardDtos.QualityDashboardResponse;
import com.velan.production.dashboard.domain.DashboardSection;
import com.velan.production.shared.security.AuthenticatedUser;
import java.util.List;
import java.util.Set;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Service for Phase 39.5 Quality Dashboard (Q39-17, Q39-20).
 */
@Service
public class QualityDashboardService {

    private final DashboardScopeResolver scopeResolver;
    private final DashboardQualityRepository repository;

    public QualityDashboardService(DashboardScopeResolver scopeResolver, DashboardQualityRepository repository) {
        this.scopeResolver = scopeResolver;
        this.repository = repository;
    }

    public QualityDashboardResponse getQualityStatus(AuthenticatedUser user, DashboardFilter filter, int limit, int offset) {
        Set<DashboardSection> allowed = scopeResolver.resolveSections(user);
        if (!allowed.contains(DashboardSection.QUALITY)) {
            throw new AccessDeniedException("Caller does not have access to quality dashboard");
        }

        var outOfTolerance = repository.findOutOfToleranceItems(filter, limit, offset);
        var decisionsWaiting = repository.findDecisionsWaiting(filter, limit, offset);
        var rejections = repository.findDispositions(filter, List.of("REJECT_AND_RESTART"), limit, offset);
        var reworkAndExtras = repository.findDispositions(filter, List.of("RETURN", "EXTRA_PROCESS"), limit, offset);

        return new QualityDashboardResponse(
                outOfTolerance.size(),
                decisionsWaiting.size(),
                rejections.size(),
                reworkAndExtras.size(),
                outOfTolerance,
                decisionsWaiting,
                rejections,
                reworkAndExtras);
    }
}
