package com.velan.production.shared.storage;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageKeyBuilderTests {

    @Test
    void buildsUuidKeysWithPrefixAndNoUserInput() {
        UUID scId = UUID.randomUUID();
        String key1 = StorageKeyBuilder.forSizeCardDrawing(scId, "PDF");
        String key2 = StorageKeyBuilder.forSizeCardDrawing(scId, "pdf");
        assertTrue(key1.startsWith("sc/" + scId + "/drawings/"));
        assertTrue(key1.endsWith(".pdf"));
        assertNotEquals(key1, key2);
        assertFalse(key1.contains(".."));

        UUID productId = UUID.randomUUID();
        String prodKey = StorageKeyBuilder.forProductDrawing(productId, ".png");
        assertTrue(prodKey.startsWith("products/" + productId + "/drawings/"));
        assertTrue(prodKey.endsWith(".png"));

        assertThrows(IllegalArgumentException.class, () -> StorageKeyBuilder.forSizeCardDrawing(null, "pdf"));
        assertThrows(IllegalArgumentException.class, () -> StorageKeyBuilder.forSizeCardDrawing(scId, "../pdf"));
    }
}
