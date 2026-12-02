package com.velan.production.order.internal.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.order.excel-import")
public record ExcelImportProperties(
        Duration previewExpiry,
        String cleanupCron) {

    public ExcelImportProperties {
        if (previewExpiry == null) {
            previewExpiry = Duration.ofMinutes(30);
        }
        if (cleanupCron == null || cleanupCron.isBlank()) {
            cleanupCron = "0 */15 * * * *";
        }
    }
}
