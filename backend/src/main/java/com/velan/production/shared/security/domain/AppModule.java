package com.velan.production.shared.security.domain;

public enum AppModule {
    APP_CORE("Application Core", "Base workspace access and navigation"),
    SIZE_CARDS("Size Cards & Intake", "Manual/Excel SC intake, RM SC import, and SC status view"),
    ENGINEERING_MASTER("Templates & Master Data", "Process templates and product flow selection"),
    DRAWINGS_TOLERANCE("Drawings & Tolerance", "CAD drawing upload/review/view and tolerance verification/approval"),
    PLANNING("Planning & Priorities", "Daily priority planning and work assignment"),
    EXECUTION("Shop-Floor Execution", "Operator bulk measurement entry"),
    QUALITY("Quality & QC", "Blind QC measurements, flagging, PM dispositions, and replacement release"),
    VENDOR("Vendor Tracking", "RM vendor DC tracking, return tagging, and return QC inspection"),
    MATERIAL("Material Status", "RM material readiness view and manual material-issued flag"),
    INTEGRATION("Integrations & Sync", "RM/ECR integration status view"),
    REPORTS_DASHBOARD("Reports & Dashboard", "Production dashboards and reports view"),
    AUDIT("Audit Logs", "Security and administrative audit log inspection"),
    NOTIFICATIONS("Notifications", "Admin-managed user notification settings"),
    ADMIN_GOVERNANCE("Users, Access & Deletion", "User/department/section lifecycle, overrides, and record cancellation");

    private final String displayName;
    private final String description;

    AppModule(String displayName, String description) {
        this.displayName = displayName;
        this.description = description;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }
}
