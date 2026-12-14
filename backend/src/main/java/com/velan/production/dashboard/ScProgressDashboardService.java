package com.velan.production.dashboard;

import com.velan.production.dashboard.ScProgressDashboardDtos.ReadinessSummary;
import com.velan.production.dashboard.ScProgressDashboardDtos.ScProgressDashboardResponse;
import com.velan.production.dashboard.domain.DashboardSection;
import com.velan.production.shared.security.AuthenticatedUser;
import java.util.Set;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Service for Phase 39.6 SC Progress & Designer Readiness Dashboard (Q39-18, Q39-19, Q39-20).
 */
@Service
public class ScProgressDashboardService {

    private final DashboardScopeResolver scopeResolver;
    private final DashboardScProgressRepository repository;

    public ScProgressDashboardService(DashboardScopeResolver scopeResolver, DashboardScProgressRepository repository) {
        this.scopeResolver = scopeResolver;
        this.repository = repository;
    }

    public ScProgressDashboardResponse getScProgress(AuthenticatedUser user, DashboardFilter filter, int limit, int offset) {
        Set<DashboardSection> allowed = scopeResolver.resolveSections(user);
        if (!allowed.contains(DashboardSection.SC_PROGRESS)) {
            throw new AccessDeniedException("Caller does not have access to SC progress dashboard");
        }

        var scItems = repository.findScProgress(filter, limit, offset);
        var productItems = repository.findProductProgress(filter, limit, offset);
        var nearComplete = scItems.stream().filter(s -> s.nearComplete()).toList();
        long packedCount = productItems.stream().filter(p -> p.packedAt() != null).count();
        long deliveredCount = scItems.stream().filter(s -> s.deliveredAt() != null).count();

        var missingTemplate = repository.findMissingTemplate(filter, limit, offset);
        var missingDrawing = repository.findMissingDrawing(filter, limit, offset);
        var missingTolerance = repository.findMissingTolerance(filter, limit, offset);

        return new ScProgressDashboardResponse(
                scItems.size(),
                nearComplete.size(),
                packedCount,
                deliveredCount,
                scItems,
                productItems,
                nearComplete,
                new ReadinessSummary(
                        missingTemplate.size(),
                        missingDrawing.size(),
                        missingTolerance.size(),
                        missingTemplate,
                        missingDrawing,
                        missingTolerance));
    }
}
