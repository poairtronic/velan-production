package com.velan.production.vendor.internal.domain;

import com.velan.production.shared.error.ValidationException;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VendorDcValidatorTests {

    @Test
    void reasonMustExceedTenTrimmedCharacters() {
        assertThrows(ValidationException.class, () -> VendorDcValidator.requireValidReason(null));
        assertThrows(ValidationException.class, () -> VendorDcValidator.requireValidReason("1234567890"));
        assertEquals("12345678901", VendorDcValidator.requireValidReason("  12345678901  "));
    }

    @Test
    void validateCreateChecksRequiredFieldsAndQuantitySent() {
        UUID id = UUID.randomUUID();
        assertDoesNotThrow(() -> VendorDcValidator.validateCreate(
                new CreateDcCommand(id, id, id, id, "DC-2026-001", 5)));
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateCreate(
                new CreateDcCommand(id, id, id, id, " ", 5)));
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateCreate(
                new CreateDcCommand(id, id, id, id, "DC-1", 0)));
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateCreate(
                new CreateDcCommand(null, id, id, id, "DC-1", 1)));
    }

    @Test
    void validateInwardChecksQuantitiesDuplicatesAndMaxPieces() {
        UUID dcId = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();

        assertDoesNotThrow(() -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 2, List.of(p1, p2))));
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 0, List.of())));
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 1, List.of(p1, p2))));
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 3, List.of(p1, p2))));
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 2, List.of(p1, p1))));

        List<UUID> tooMany = IntStream.range(0, 151).mapToObj(i -> UUID.randomUUID()).toList();
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 200, tooMany)));
    }

    @Test
    void validateShortCloseChecksDcIdAndReason() {
        UUID dcId = UUID.randomUUID();
        assertDoesNotThrow(() -> VendorDcValidator.validateShortClose(
                new ShortCloseCommand(dcId, "Vendor unable to process remaining pieces")));
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateShortClose(
                new ShortCloseCommand(null, "Vendor unable to process remaining pieces")));
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateShortClose(
                new ShortCloseCommand(dcId, "short")));
    }
}
