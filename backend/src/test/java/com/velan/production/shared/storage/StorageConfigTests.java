package com.velan.production.shared.storage;

import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StorageConfigTests {

    @Test
    void selectsAdapterForEachStorageTypeAndFailsFastOnMissingR2Config(@TempDir Path tempDir) throws Exception {
        StorageConfig config = new StorageConfig();

        assertInstanceOf(DisabledFileStorage.class, config.fileStoragePort(
                new StorageProperties("disabled", new StorageProperties.LocalConfig(tempDir.toString()))));

        assertInstanceOf(InMemoryFileStorage.class, config.fileStoragePort(
                new StorageProperties("memory", new StorageProperties.LocalConfig(tempDir.toString()))));

        assertInstanceOf(LocalDiskFileStorage.class, config.fileStoragePort(
                new StorageProperties("local", new StorageProperties.LocalConfig(tempDir.toString()))));

        StorageProperties validR2 = new StorageProperties(
                "r2",
                StorageProperties.DEFAULT_MAX_FILE_SIZE_BYTES,
                Duration.ofMinutes(5),
                20,
                new StorageProperties.LocalConfig(tempDir.toString()),
                new StorageProperties.R2Config(
                        "https://example-account.r2.cloudflarestorage.com",
                        "velan-drawings-test",
                        "auto",
                        "test-access-key",
                        "test-secret-key"));
        FileStoragePort r2Port = config.fileStoragePort(validR2);
        try {
            assertInstanceOf(R2FileStoragePort.class, r2Port);
        } finally {
            if (r2Port instanceof AutoCloseable closeable) {
                closeable.close();
            }
        }

        StorageProperties missingR2 = new StorageProperties(
                "r2",
                StorageProperties.DEFAULT_MAX_FILE_SIZE_BYTES,
                Duration.ofMinutes(5),
                20,
                new StorageProperties.LocalConfig(tempDir.toString()),
                new StorageProperties.R2Config("", "bucket", "auto", "ak", "sk"));
        assertThrows(IllegalStateException.class, () -> config.fileStoragePort(missingR2));
    }
}
