package com.velan.production.dashboard;

import com.velan.production.dashboard.domain.DashboardSection;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Resolves the caller's allowed dashboard sections from their role(s) and
 * per-user permission/module overrides (Q39-1, Q39-6).
 */
@Component
public class DashboardScopeResolver {

    public static final String DASHBOARD_VIEW = "DASHBOARD_VIEW";
    private static final UUID SYSTEM_DAILY_REPORT_USER_ID =
            UUID.nameUUIDFromBytes("system-daily-report".getBytes(StandardCharsets.UTF_8));

    private static final Set<DashboardSection> FULL_PLANT_SECTIONS = EnumSet.of(
            DashboardSection.SHOP_FLOOR,
            DashboardSection.VENDOR,
            DashboardSection.QUALITY,
            DashboardSection.SC_PROGRESS);

    private static final Set<DashboardSection> QC_SECTIONS = EnumSet.of(
            DashboardSection.QUALITY,
            DashboardSection.SHOP_FLOOR,
            DashboardSection.VENDOR);

    private static final Set<DashboardSection> OPERATOR_SECTIONS = EnumSet.of(
            DashboardSection.OPERATOR_WORK);

    private static final Set<DashboardSection> DESIGNER_SECTIONS = EnumSet.of(
            DashboardSection.SC_PROGRESS,
            DashboardSection.DESIGNER_READINESS);

    private final PermissionService permissionService;

    public DashboardScopeResolver(PermissionService permissionService) {
        this.permissionService = permissionService;
    }

    public Set<DashboardSection> resolveSections(AuthenticatedUser user) {
        if (user == null || user.userId() == null) {
            return Set.of();
        }
        boolean isSystemDailyReport = SYSTEM_DAILY_REPORT_USER_ID.equals(user.userId())
                && "system-daily-report".equals(user.employeeCode());
        if (!isSystemDailyReport && !permissionService.hasPermission(user.userId(), DASHBOARD_VIEW)) {
            return Set.of();
        }
        List<String> roles = user.roles() == null ? List.of() : user.roles();
        EnumSet<DashboardSection> sections = EnumSet.noneOf(DashboardSection.class);
        for (String role : roles) {
            switch (role) {
                case "ADMIN", "PM", "MANAGEMENT" -> sections.addAll(FULL_PLANT_SECTIONS);
                case "QC" -> sections.addAll(QC_SECTIONS);
                case "OPERATOR" -> sections.addAll(OPERATOR_SECTIONS);
                case "DESIGNER" -> sections.addAll(DESIGNER_SECTIONS);
                default -> { /* unknown role yields no sections */ }
            }
        }
        return Set.copyOf(sections);
    }
}
