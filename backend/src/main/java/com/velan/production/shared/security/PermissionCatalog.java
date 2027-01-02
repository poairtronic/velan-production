package com.velan.production.shared.security;

import com.velan.production.shared.security.domain.AppModule;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Canonical code-first catalog of all 41 seeded permissions grouped into 14 modules.
 * Each permission belongs to exactly one module.
 */
public final class PermissionCatalog {

    public record PermissionDefinition(String code, AppModule module, String description) {
    }

    public static final List<PermissionDefinition> ALL = List.of(
            new PermissionDefinition("VIEW_APP_DATA", AppModule.APP_CORE, "View application workspace data"),

            new PermissionDefinition("SC_MANUAL_EXCEL_INTAKE", AppModule.SIZE_CARDS, "Create SCs manually or via Excel import"),
            new PermissionDefinition("SC_EDIT", AppModule.SIZE_CARDS, "Edit POs, Size Cards, and Size Card products before production starts"),
            new PermissionDefinition("SC_START", AppModule.SIZE_CARDS, "Start production on a Size Card (DRAFT_INTAKE to ACTIVE)"),
            new PermissionDefinition("SC_RM_IMPORT", AppModule.SIZE_CARDS, "Import in-progress SCs from RM"),
            new PermissionDefinition("SC_STATUS_VIEW", AppModule.SIZE_CARDS, "View SC intake and status"),

            new PermissionDefinition("TEMPLATE_VIEW", AppModule.ENGINEERING_MASTER, "View reusable process templates"),
            new PermissionDefinition("TEMPLATE_MANAGE", AppModule.ENGINEERING_MASTER, "Create, edit, clone, activate, and apply process templates"),
            new PermissionDefinition("TEMPLATE_DEACTIVATE", AppModule.ENGINEERING_MASTER, "Deactivate and reactivate process templates"),
            new PermissionDefinition("FLOW_SELECT", AppModule.ENGINEERING_MASTER, "Select process flow per product"),
            new PermissionDefinition("MASTER_DATA_VIEW", AppModule.ENGINEERING_MASTER, "Read master data (units, parameters, checklists, operations, machines, vendors)"),
            new PermissionDefinition("MASTER_DATA_MANAGE", AppModule.ENGINEERING_MASTER, "Create, update, and deactivate master data"),

            new PermissionDefinition("DRAWING_UPLOAD", AppModule.DRAWINGS_TOLERANCE, "Upload drawings and tolerance sheets"),
            new PermissionDefinition("DRAWING_REVIEW", AppModule.DRAWINGS_TOLERANCE, "Review uploaded drawings"),
            new PermissionDefinition("DRAWING_VIEW", AppModule.DRAWINGS_TOLERANCE, "View active drawings"),
            new PermissionDefinition("TOLERANCE_VERIFY", AppModule.DRAWINGS_TOLERANCE, "Verify extracted tolerance values"),
            new PermissionDefinition("TOLERANCE_REVIEW", AppModule.DRAWINGS_TOLERANCE, "Review tolerance submissions"),
            new PermissionDefinition("TOLERANCE_APPROVE", AppModule.DRAWINGS_TOLERANCE, "Approve tolerance revisions"),

            new PermissionDefinition("PLANNING_MANAGE", AppModule.PLANNING, "Manage process planning and daily priority lists"),
            new PermissionDefinition("PLANNING_VIEW", AppModule.PLANNING, "View assigned priority queues"),
            new PermissionDefinition("WORK_ASSIGN", AppModule.PLANNING, "Assign and reassign work to operators"),
            new PermissionDefinition("WORK_RELEASE", AppModule.PLANNING, "Release assigned in-house work to operators and pull back unreleased/untouched jobs"),
            new PermissionDefinition("OPERATION_CONTROL", AppModule.PLANNING, "Add, bypass, resequence, and reopen piece operations with mandatory reason"),
            new PermissionDefinition("OPERATION_CONTROL_MANAGE", AppModule.PLANNING, "Manage piece operation routing and waiting queue controls"),

            new PermissionDefinition("OPERATOR_MEASUREMENTS_WRITE", AppModule.EXECUTION, "Enter operator measurements in bulk grid"),

            new PermissionDefinition("QC_MEASUREMENTS_WRITE", AppModule.QUALITY, "Enter independent blind QC measurements"),
            new PermissionDefinition("QC_FLAG_RAISE", AppModule.QUALITY, "Flag out-of-tolerance QC findings"),
            new PermissionDefinition("QC_DISPOSITION_DECIDE", AppModule.QUALITY, "Decide QC failure dispositions"),
            new PermissionDefinition("REPLACEMENT_PIECE_RELEASE", AppModule.QUALITY, "Manually release replacement pieces"),

            new PermissionDefinition("VENDOR_TRACKING_VIEW", AppModule.VENDOR, "View RM vendor DC tracking details"),
            new PermissionDefinition("VENDOR_DC_MANAGE", AppModule.VENDOR, "Create and short-close manual vendor DCs"),
            new PermissionDefinition("VENDOR_RETURN_TAG", AppModule.VENDOR, "Tag pieces returned from vendor"),
            new PermissionDefinition("VENDOR_RETURN_INSPECT", AppModule.VENDOR, "Inspect pieces returned from vendor"),

            new PermissionDefinition("MATERIAL_ISSUED_SET_MANUAL", AppModule.MATERIAL, "Manually set material-issued flag"),
            new PermissionDefinition("RM_MATERIAL_STATUS_VIEW", AppModule.MATERIAL, "View RM material readiness status"),

            new PermissionDefinition("INTEGRATION_STATUS_VIEW", AppModule.INTEGRATION, "View RM and ECR integration status"),
            new PermissionDefinition("INTEGRATION_SYNC_MANAGE", AppModule.INTEGRATION, "Trigger manual RM sync and manage integration state"),
            new PermissionDefinition("RECONCILIATION_VIEW", AppModule.INTEGRATION, "View reconciliation runs and mismatch items"),
            new PermissionDefinition("RECONCILIATION_MANAGE", AppModule.INTEGRATION, "Trigger reconciliation runs and acknowledge mismatch items"),

            new PermissionDefinition("REPORTS_VIEW", AppModule.REPORTS_DASHBOARD, "View dashboards and reports"),
            new PermissionDefinition("DASHBOARD_VIEW", AppModule.REPORTS_DASHBOARD, "View role-scoped production dashboard"),
            new PermissionDefinition("DASHBOARD_APP_VIEW", AppModule.REPORTS_DASHBOARD, "View application-wide dashboard"),

            new PermissionDefinition("AUDIT_LOGS_VIEW", AppModule.AUDIT, "View security and administrative audit logs"),

            new PermissionDefinition("NOTIFICATION_SETTINGS_MANAGE", AppModule.NOTIFICATIONS, "Manage user notification preferences"),

            new PermissionDefinition("USER_LIFECYCLE_MANAGE", AppModule.ADMIN_GOVERNANCE, "Manage users, departments, and sections"),
            new PermissionDefinition("ROLE_PERMISSION_MANAGE", AppModule.ADMIN_GOVERNANCE, "Manage per-user module and permission overrides"),
            new PermissionDefinition("RECORD_CANCEL_DELETE", AppModule.ADMIN_GOVERNANCE, "Cancel or delete production records")
    );

    private static final Map<String, PermissionDefinition> BY_CODE;
    private static final Map<AppModule, List<PermissionDefinition>> BY_MODULE;

    static {
        Map<String, PermissionDefinition> codeMap = new LinkedHashMap<>();
        for (PermissionDefinition def : ALL) {
            if (codeMap.put(def.code(), def) != null) {
                throw new IllegalStateException("Duplicate permission code in PermissionCatalog: " + def.code());
            }
        }
        BY_CODE = Map.copyOf(codeMap);
        BY_MODULE = ALL.stream().collect(Collectors.groupingBy(
                d -> d.module(),
                LinkedHashMap::new,
                Collectors.toUnmodifiableList()));
    }

    private PermissionCatalog() {
    }

    public static Optional<PermissionDefinition> findPermission(String code) {
        if (code == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_CODE.get(code.trim()));
    }

    public static Optional<AppModule> findModule(String moduleCode) {
        if (moduleCode == null || moduleCode.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(AppModule.valueOf(moduleCode.trim()));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    public static List<PermissionDefinition> permissionsForModule(AppModule module) {
        return BY_MODULE.getOrDefault(module, List.of());
    }

    public static Set<String> allCodes() {
        return BY_CODE.keySet();
    }
}
