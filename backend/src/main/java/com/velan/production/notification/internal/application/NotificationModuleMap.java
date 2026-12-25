package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.shared.security.domain.AppModule;

import java.util.EnumMap;
import java.util.Map;

public final class NotificationModuleMap {

    private static final Map<NotificationEventType, AppModule> MAP = new EnumMap<>(NotificationEventType.class);

    static {
        MAP.put(NotificationEventType.SC_DELIVERED, AppModule.SIZE_CARDS);
        MAP.put(NotificationEventType.QC_PENDING_DISPOSITION, AppModule.QUALITY);
        MAP.put(NotificationEventType.MATERIAL_READY, AppModule.MATERIAL);
        MAP.put(NotificationEventType.MATERIAL_REDUCED, AppModule.MATERIAL);
        MAP.put(NotificationEventType.VENDOR_DC_ATTENTION, AppModule.VENDOR);
        MAP.put(NotificationEventType.ECR_DELIVERY_FAILED, AppModule.INTEGRATION);
        MAP.put(NotificationEventType.REPLACEMENT_AWAITING_RELEASE, AppModule.QUALITY);
        MAP.put(NotificationEventType.DAILY_PRIORITY_ASSIGNED, AppModule.EXECUTION);
        MAP.put(NotificationEventType.DAILY_REPORT_READY, AppModule.REPORTS_DASHBOARD);
        MAP.put(NotificationEventType.QC_PASSED_OPERATOR_OOT, AppModule.QUALITY);
    }

    private NotificationModuleMap() {
    }

    public static AppModule moduleFor(NotificationEventType eventType) {
        AppModule module = MAP.get(eventType);
        if (module == null) {
            throw new IllegalArgumentException("No AppModule mapped for " + eventType);
        }
        return module;
    }
}
