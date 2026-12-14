package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.NotificationPriority;

import java.util.List;

public final class NotificationPriorityResolver {

    private NotificationPriorityResolver() {
    }

    public static NotificationPriority resolveHighest(
            List<NotificationPriority> enabledRulePriorities,
            NotificationPriority fallback) {
        if (enabledRulePriorities == null || enabledRulePriorities.isEmpty()) {
            return fallback;
        }
        NotificationPriority best = null;
        for (NotificationPriority p : enabledRulePriorities) {
            if (p != null && (best == null || rank(p) < rank(best))) {
                best = p;
            }
        }
        return best != null ? best : fallback;
    }

    private static int rank(NotificationPriority p) {
        return switch (p) {
            case CRITICAL -> 0;
            case HIGH -> 1;
            case NORMAL -> 2;
            case LOW -> 3;
        };
    }
}
