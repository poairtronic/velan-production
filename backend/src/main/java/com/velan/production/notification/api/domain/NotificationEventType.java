package com.velan.production.notification.api.domain;

public enum NotificationEventType {
    QC_PENDING_DISPOSITION,
    MATERIAL_READY,
    MATERIAL_REDUCED,
    VENDOR_DC_ATTENTION,
    ECR_DELIVERY_FAILED,
    REPLACEMENT_AWAITING_RELEASE,
    SC_DELIVERED,
    DAILY_PRIORITY_ASSIGNED
}
