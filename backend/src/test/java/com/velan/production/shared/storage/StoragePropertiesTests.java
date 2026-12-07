package com.velan.production.shared.storage;

import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StoragePropertiesTests {

    @Test
    void validatesModesAndFailFastR2Config() {
        StorageProperties disabled = new StorageProperties("disabled", null);
        assertTrue(disabled.isValidType());
        assertTrue(disabled.isPositivePresignTtl());
        assertTrue(disabled.isR2ConfigValidWhenEnabled());

        StorageProperties badType = new StorageProperties("ftp", null);
        assertFalse(badType.isValidType());

        StorageProperties r2Missing = new StorageProperties(
                "r2", 20L * 1024 * 1024, Duration.ofMinutes(5), 20,
                new StorageProperties.LocalConfig("./.data/files"),
                new StorageProperties.R2Config("", "bucket", "auto", "ak", "sk"));
        assertFalse(r2Missing.isR2ConfigValidWhenEnabled());

        StorageProperties r2Valid = new StorageProperties(
                "r2", 20L * 1024 * 1024, Duration.ofMinutes(5), 20,
                new StorageProperties.LocalConfig("./.data/files"),
                new StorageProperties.R2Config("https://example.r2.cloudflarestorage.com", "velan-prod", "auto", "ak-secret-123", "sk-secret-456"));
        assertTrue(r2Valid.isValidType());
        assertTrue(r2Valid.isR2ConfigValidWhenEnabled());

        String text = r2Valid.toString();
        assertFalse(text.contains("ak-secret-123"));
        assertFalse(text.contains("sk-secret-456"));
        assertTrue(text.contains("****"));
        assertTrue(text.contains("velan-prod"));
    }
}
