package com.velan.production.shared.security;

import com.velan.production.shared.security.domain.PageAccessLevel;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Canonical catalog of all navigable application pages grouped by sidebar section.
 * Default role lists mirror frontend/src/routes/navigation.ts.
 */
public final class PageAccessCatalog {

    public record PageDefinition(
            String key,
            String label,
            String description,
            String group,
            String routePath,
            Set<String> defaultRoles,
            boolean alwaysFullAccess) {

        public PageAccessLevel defaultLevelForRole(String role) {
            if (alwaysFullAccess || "ADMIN".equalsIgnoreCase(role)) {
                return PageAccessLevel.FULL_ACCESS;
            }
            if (role != null && defaultRoles.contains(role.trim().toUpperCase())) {
                return PageAccessLevel.FULL_ACCESS;
            }
            return PageAccessLevel.DENY;
        }
    }

    private static final String G1 = "1. Overview";
    private static final String G2 = "2. Intake & Orders";
    private static final String G3 = "3. Engineering & Design";
    private static final String G4 = "4. Shop Floor & Planning";
    private static final String G5 = "5. Quality & Vendor";
    private static final String G6 = "6. System & Admin";

    public static final List<PageDefinition> ALL = List.of(
            // 1. Overview
            page("DASHBOARD", "Dashboard", "Main production workspace overview and KPIs", G1, "/", Set.of("ADMIN", "PM", "DESIGNER", "MANAGEMENT")),
            page("PERSONAL_DASHBOARD", "Personal Dashboard", "Personalized tasks, alerts, and summary", G1, "/personal-dashboard", Set.of("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT")),
            page("REPORTS", "Reports & 9AM Export", "Operational reports and scheduled morning exports", G1, "/reports", Set.of("ADMIN", "PM", "MANAGEMENT")),
            page("ANALYTICS", "Management Analytics", "Throughput, yield, and trend analytics", G1, "/analytics", Set.of("ADMIN", "PM", "MANAGEMENT")),

            // 2. Intake & Orders
            page("PURCHASE_ORDERS", "Purchase Orders", "Create, edit, and track purchase orders", G2, "/orders/purchase-orders", Set.of("ADMIN", "PM", "DESIGNER")),
            page("SIZE_CARDS", "Size Cards", "Manage size cards, product lines, and material gates", G2, "/orders/size-cards", Set.of("ADMIN", "PM", "DESIGNER", "MANAGEMENT")),
            page("SC_STAGE", "SC Stage", "Track size card stage progression and bottlenecks", G2, "/orders/sc-stage", Set.of("ADMIN", "PM", "DESIGNER", "MANAGEMENT")),
            page("PIECE_TRACEABILITY", "Piece Traceability", "Full piece-level operations, parameters, and exports", G2, "/orders/traceability", Set.of("ADMIN", "PM", "MANAGEMENT", "QC", "DESIGNER")),
            page("RM_INTAKE", "RM Intake & Attention", "Raw material intake synchronization and attention items", G2, "/orders/rm-intake", Set.of("ADMIN", "PM")),

            // 3. Engineering & Design
            page("DESIGN_INPUTS", "Design Inputs & Tolerance", "CAD drawings, tolerance sheets, and approvals", G3, "/engineering/design-inputs", Set.of("ADMIN", "DESIGNER", "PM")),
            page("PROCESS_TEMPLATES", "Process Templates", "Reusable manufacturing process flow templates", G3, "/engineering/templates", Set.of("ADMIN", "PM")),
            page("OPERATIONS", "Operations", "Shop-floor operation master catalog", G3, "/engineering/operations", Set.of("ADMIN", "PM")),
            page("CHECKLISTS", "Checklists", "Static inspection and setup checklists", G3, "/engineering/checklists", Set.of("ADMIN", "PM")),
            page("PARAMETERS", "Parameters", "Measurement parameters and specifications", G3, "/engineering/parameters", Set.of("ADMIN", "PM")),
            page("OPERATION_FAMILIES", "Operation Families", "Groupings and families of operations", G3, "/engineering/operation-families", Set.of("ADMIN", "PM")),
            page("UNITS", "Units", "Units of measurement master data", G3, "/engineering/units", Set.of("ADMIN", "PM")),
            page("MACHINES", "Machines", "Machine catalog and availability", G3, "/engineering/machines", Set.of("ADMIN", "PM")),
            page("VENDORS", "Vendors", "External vendor directory and capabilities", G3, "/engineering/vendors", Set.of("ADMIN", "PM")),
            page("SECTIONS", "Sections", "Production sections and floor zones", G3, "/engineering/sections", Set.of("ADMIN", "PM")),

            // 4. Shop Floor & Planning
            page("WAITING_QUEUE", "Waiting Queue & Scheduling", "Route decisions and piece scheduling queue", G4, "/execution/waiting-queue", Set.of("ADMIN", "PM")),
            page("DAILY_PRIORITIES", "Daily Priorities", "Daily shift priorities and allocations", G4, "/planning/priorities", Set.of("ADMIN", "PM")),
            page("PM_BOARD", "PM Section Board", "Section-level progress board and ad-hoc controls", G4, "/execution/pm-board", Set.of("ADMIN", "PM")),
            page("SCHEDULE_FORECAST", "Schedule & Forecast", "Production schedule and delivery forecast", G4, "/planning/schedule", Set.of("ADMIN", "PM", "MANAGEMENT")),
            page("JOB_BOARD", "Job Board", "Live shop-floor job board", G4, "/execution/job-board", Set.of("ADMIN", "PM", "OPERATOR", "QC")),
            page("MY_WORK", "My Work", "Assigned operator tasks and bulk entry grid", G4, "/execution/my-work", Set.of("ADMIN", "PM", "OPERATOR", "QC")),

            // 5. Quality & Vendor
            page("QC_QUEUE", "QC Queue", "Blind QC inspection queue and bulk QC grid", G5, "/quality/qc-queue", Set.of("ADMIN", "PM", "QC")),
            page("ATTENTION", "Attention", "Quality flags and disposition queue", G5, "/quality/attention", Set.of("ADMIN", "PM")),
            page("RM_FOR_REJECTION", "RM for Rejection", "Rejected raw material tracking and handling", G5, "/quality/rm-for-rejection", Set.of("ADMIN", "PM")),
            page("RM_VENDOR_DCS", "RM Vendor DCs", "Raw material vendor delivery challans", G5, "/vendor/rm-dcs", Set.of("ADMIN", "PM", "QC")),
            page("VENDOR_DC_TRACKING", "Vendor DCs & Attention", "Outward vendor DC tracking and follow-ups", G5, "/vendor/dc-tracking", Set.of("ADMIN", "PM")),
            page("VENDOR_RETURNS", "Vendor Returns", "Inward vendor return receipts and QC", G5, "/vendor/returns", Set.of("ADMIN", "PM", "QC")),
            page("EXCEPTIONS_NCR", "Exceptions & NCR", "Non-conformance reports and quality exceptions", G5, "/quality/exceptions", Set.of("ADMIN", "PM", "QC")),
            page("RECONCILIATION", "Reconciliation", "System reconciliation runs and mismatch review", G5, "/reconciliation", Set.of("ADMIN", "PM", "MANAGEMENT")),

            // 6. System & Admin
            page("ARCHIVE_PURGE", "Archive & Purge", "Data archival and cleanup operations", G6, "/admin/archive", Set.of("ADMIN")),
            page("INTEGRATIONS_CLEANUP", "Integrations & Cleanup", "RM/ECR integration status and sync tools", G6, "/admin/integrations", Set.of("ADMIN")),
            page("USERS", "Users", "User accounts, roles, status, and page access", G6, "/admin/users", Set.of("ADMIN")),
            page("DEPARTMENTS", "Departments", "Organization departments master", G6, "/admin/departments", Set.of("ADMIN")),
            page("ROLES_MATRIX", "Roles & Access Matrix", "Base role permission matrix", G6, "/admin/roles", Set.of("ADMIN")),
            page("AUDIT_LOGS", "Audit Logs", "Security and administrative audit trail", G6, "/admin/audit-logs", Set.of("ADMIN", "MANAGEMENT")),
            page("NOTIFICATION_POLICY", "Notification Policy", "Role notification rules and email outbox", G6, "/admin/notifications", Set.of("ADMIN")),
            new PageDefinition("PROFILE", "Profile & My Alerts", "Personal profile, password, and alert settings", G6, "/profile", Set.of("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT"), true)
    );

    private static final Map<String, PageDefinition> BY_KEY;
    private static final Map<String, List<PageDefinition>> BY_GROUP;

    static {
        Map<String, PageDefinition> keyMap = new LinkedHashMap<>();
        for (PageDefinition def : ALL) {
            if (keyMap.put(def.key(), def) != null) {
                throw new IllegalStateException("Duplicate page key in PageAccessCatalog: " + def.key());
            }
        }
        BY_KEY = Map.copyOf(keyMap);
        BY_GROUP = ALL.stream().collect(Collectors.groupingBy(
                d -> d.group(),
                LinkedHashMap::new,
                Collectors.toUnmodifiableList()));
    }

    private PageAccessCatalog() {
    }

    private static PageDefinition page(
            String key,
            String label,
            String description,
            String group,
            String routePath,
            Set<String> defaultRoles) {
        return new PageDefinition(key, label, description, group, routePath, defaultRoles, false);
    }

    public static Optional<PageDefinition> findByKey(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_KEY.get(key.trim().toUpperCase()));
    }

    public static Map<String, List<PageDefinition>> grouped() {
        return BY_GROUP;
    }

    public static Set<String> allKeys() {
        return BY_KEY.keySet();
    }
}
