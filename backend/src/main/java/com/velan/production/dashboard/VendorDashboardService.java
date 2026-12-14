package com.velan.production.dashboard;

import com.velan.production.dashboard.VendorDashboardDtos.VendorDashboardResponse;
import com.velan.production.dashboard.domain.DashboardSection;
import com.velan.production.shared.security.AuthenticatedUser;
import java.util.List;
import java.util.Set;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Service for Phase 39.4 Vendor Status Dashboard (Q39-16, Q39-20).
 */
@Service
public class VendorDashboardService {

    private final DashboardScopeResolver scopeResolver;
    private final DashboardVendorRepository repository;

    public VendorDashboardService(DashboardScopeResolver scopeResolver, DashboardVendorRepository repository) {
        this.scopeResolver = scopeResolver;
        this.repository = repository;
    }

    public VendorDashboardResponse getVendorStatus(AuthenticatedUser user, DashboardFilter filter, int limit, int offset) {
        Set<DashboardSection> allowed = scopeResolver.resolveSections(user);
        if (!allowed.contains(DashboardSection.VENDOR)) {
            throw new AccessDeniedException("Caller does not have access to vendor dashboard");
        }

        boolean qcOnly = user.roles().contains("QC")
                && !user.roles().contains("ADMIN")
                && !user.roles().contains("PM")
                && !user.roles().contains("MANAGEMENT");

        var returnsAwaitingQc = repository.findReturnsAwaitingQc(filter, limit, offset);
        if (qcOnly) {
            return new VendorDashboardResponse(
                    0, 0, returnsAwaitingQc.size(), 0,
                    List.of(), List.of(), returnsAwaitingQc, List.of());
        }

        var openDcs = repository.findOpenDcItems(filter, limit, offset);
        var partialReturns = openDcs.stream().filter(d -> "PARTIAL".equals(d.dcStatus())).toList();
        var attentionItems = repository.findOpenAttentionItems(filter, limit, offset);
        long totalAtVendor = openDcs.stream().mapToLong(d -> d.untaggedAtVendor()).sum();

        return new VendorDashboardResponse(
                totalAtVendor,
                partialReturns.size(),
                returnsAwaitingQc.size(),
                attentionItems.size(),
                openDcs,
                partialReturns,
                returnsAwaitingQc,
                attentionItems);
    }
}
