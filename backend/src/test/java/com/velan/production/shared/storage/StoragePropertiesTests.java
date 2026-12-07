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
                new StorageProperties.R2Config("https://example.r2.cloudflarestorage.com", "velan-prod", "auto", "ak", "sk"));
        assertTrue(r2Valid.isValidType());
        assertTrue(r2Valid.isR2ConfigValidWhenEnabled());
    }
}
