package com.velan.production.shared.storage;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageKeyBuilderTests {

    @Test
    void buildsUuidKeysWithScAndProductPrefixAndNoUserInput() {
        UUID scId = UUID.randomUUID();
        String key1 = StorageKeyBuilder.forSizeCardDrawing(scId, "PDF");
        String key2 = StorageKeyBuilder.forSizeCardDrawing(scId, "pdf");
        assertTrue(key1.startsWith("sc/" + scId + "/drawings/"));
        assertTrue(key1.endsWith(".pdf"));
        assertNotEquals(key1, key2);
        assertFalse(key1.contains(".."));

        UUID scProductId = UUID.randomUUID();
        String prodKey = StorageKeyBuilder.forProductDrawing(scId, scProductId, ".png");
        assertTrue(prodKey.startsWith("sc/" + scId + "/products/" + scProductId + "/drawings/"));
        assertTrue(prodKey.endsWith(".png"));
        assertFalse(prodKey.contains(".."));

        assertThrows(IllegalArgumentException.class, () -> StorageKeyBuilder.forSizeCardDrawing(null, "pdf"));
        assertThrows(IllegalArgumentException.class, () -> StorageKeyBuilder.forProductDrawing(null, scProductId, "png"));
        assertThrows(IllegalArgumentException.class, () -> StorageKeyBuilder.forProductDrawing(scId, null, "png"));
        assertThrows(IllegalArgumentException.class, () -> StorageKeyBuilder.forSizeCardDrawing(scId, "../pdf"));
    }
}
