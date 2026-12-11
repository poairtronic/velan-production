package com.velan.production.execution.internal.domain.operationcontrol;

import com.velan.production.shared.error.ValidationException;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OperationControlValidatorTests {

    private static final String VALID_REASON = "Valid PM reason over 10 chars";

    @Test
    void reasonMustExceedTenTrimmedCharacters() {
        assertThrows(ValidationException.class, () -> OperationControlValidator.requireValidReason(null));
        assertThrows(ValidationException.class, () -> OperationControlValidator.requireValidReason("   "));
        assertThrows(ValidationException.class, () -> OperationControlValidator.requireValidReason("1234567890"));
        assertThrows(ValidationException.class, () -> OperationControlValidator.requireValidReason("  1234567890  "));
        assertEquals("12345678901", OperationControlValidator.requireValidReason("  12345678901  "));
    }

    @Test
    void bypassAndReopenRequireExactlyOneScopeAndValidSize() {
        UUID op1 = UUID.randomUUID();
        UUID op2 = UUID.randomUUID();
        UUID prod = UUID.randomUUID();
        UUID step = UUID.randomUUID();

        // Valid piece scope and valid product-line scope
        assertDoesNotThrow(() -> OperationControlValidator.validateBypass(
                new BypassCommand(List.of(op1, op2), null, null, VALID_REASON)));
        assertDoesNotThrow(() -> OperationControlValidator.validateBypass(
                new BypassCommand(null, prod, step, VALID_REASON)));
        assertDoesNotThrow(() -> OperationControlValidator.validateReopen(
                new ReopenCommand(List.of(op1), null, null, VALID_REASON)));
        assertDoesNotThrow(() -> OperationControlValidator.validateReopen(
                new ReopenCommand(null, prod, step, VALID_REASON)));

        // Neither scope or both scopes
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateBypass(
                new BypassCommand(null, null, null, VALID_REASON)));
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateBypass(
                new BypassCommand(List.of(op1), prod, step, VALID_REASON)));
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateReopen(
                new ReopenCommand(List.of(op1), prod, null, VALID_REASON)));

        // Incomplete product-line scope
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateBypass(
                new BypassCommand(null, prod, null, VALID_REASON)));

        // Duplicate IDs
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateBypass(
                new BypassCommand(List.of(op1, op1), null, null, VALID_REASON)));

        // Exceeds 150 items
        List<UUID> tooMany = IntStream.range(0, 151).mapToObj(i -> UUID.randomUUID()).toList();
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateReopen(
                new ReopenCommand(tooMany, null, null, VALID_REASON)));
    }

    @Test
    void addRequiresExactlyOneScopeValidOrderAndDistinctPieces() {
        UUID p1 = UUID.randomUUID();
        UUID prod = UUID.randomUUID();
        UUID masterOp = UUID.randomUUID();

        assertDoesNotThrow(() -> OperationControlValidator.validateAdd(
                new AddOperationCommand(List.of(p1), null, 1, masterOp, List.of(), VALID_REASON)));
        assertDoesNotThrow(() -> OperationControlValidator.validateAdd(
                new AddOperationCommand(null, prod, 2, masterOp, List.of(), VALID_REASON)));

        assertThrows(ValidationException.class, () -> OperationControlValidator.validateAdd(
                new AddOperationCommand(null, null, 1, masterOp, List.of(), VALID_REASON)));
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateAdd(
                new AddOperationCommand(List.of(p1), prod, 1, masterOp, List.of(), VALID_REASON)));
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateAdd(
                new AddOperationCommand(List.of(p1, p1), null, 1, masterOp, List.of(), VALID_REASON)));
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateAdd(
                new AddOperationCommand(null, prod, 0, masterOp, List.of(), VALID_REASON)));
    }

    @Test
    void resequenceRequiresProductAndDistinctOrderedStepIds() {
        UUID prod = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();

        assertDoesNotThrow(() -> OperationControlValidator.validateResequence(
                new ResequenceCommand(prod, List.of(s1, s2), VALID_REASON)));
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateResequence(
                new ResequenceCommand(null, List.of(s1, s2), VALID_REASON)));
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateResequence(
                new ResequenceCommand(prod, List.of(), VALID_REASON)));
        assertThrows(ValidationException.class, () -> OperationControlValidator.validateResequence(
                new ResequenceCommand(prod, List.of(s1, s1), VALID_REASON)));
    }
}
