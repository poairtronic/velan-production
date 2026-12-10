package com.velan.production.integration.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.internal.application.EcrExceptionPayloadBuilder.BuildOutcome;
import com.velan.production.integration.internal.application.EcrExceptionPayloadBuilder.BuildStatus;
import com.velan.production.integration.internal.infrastructure.EcrRequestMapper;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery.ExceptionPayloadSourceRow;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery.FailedParameterRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EcrExceptionPayloadBuilderTests {

    private final EcrExceptionPayloadBuilder builder = new EcrExceptionPayloadBuilder();

    private static ExceptionPayloadSourceRow baseRow(
            UUID id,
            String status,
            String disposition,
            String poNumber,
            String targetOrExtraOp,
            List<FailedParameterRow> failedParams) {
        return new ExceptionPayloadSourceRow(
                id,
                status,
                disposition,
                "SC-2026-0042",
                poNumber,
                "Hydraulic Body",
                "SC-2026-0042-P001",
                "Boring",
                targetOrExtraOp,
                "Ravi QC",
                "QC_FAIL",
                "Bore oversize beyond upper tolerance",
                failedParams);
    }

    private static FailedParameterRow param(int index) {
        return new FailedParameterRow(
                "Param" + index,
                "12." + index,
                new BigDecimal("10.0"),
                new BigDecimal("11.0"),
                new BigDecimal("10.5"));
    }

    @Test
    void rejectPayloadMapsToRejectionWithDispositionReason() {
        UUID id = UUID.randomUUID();
        BuildOutcome outcome = builder.build(baseRow(id, "EXECUTED", "REJECT_AND_RESTART", "PO-1001", null, List.of(param(1))));
        assertEquals(BuildStatus.BUILT, outcome.status());
        EcrExceptionPayload payload = assertInstanceOf(BuildOutcome.Built.class, outcome).payload();

        assertEquals("Bore oversize beyond upper tolerance", payload.rejectionDescription());
        assertNull(payload.reworkDescription());
        assertEquals(1, payload.quantityAffected());
        assertEquals("Ravi QC", payload.raisedByName());
        assertEquals("QC_FAIL", payload.errorType());
        assertEquals("PO-1001", payload.poNumber());

        Map<String, Object> mapped = EcrRequestMapper.toRmIntakeBody(payload);
        assertEquals("REJECTION", mapped.get("type"));
        assertEquals("Bore oversize beyond upper tolerance", mapped.get("rejectionDescription"));
    }

    @Test
    void returnPayloadMapsToReworkWithReasonAndTargetOpName() {
        UUID id = UUID.randomUUID();
        BuildOutcome outcome = builder.build(
                baseRow(id, "EXECUTED", "RETURN_TO_EARLIER_OPERATION", "PO-1001", "Rough Turning", List.of(param(1))));
        EcrExceptionPayload payload = assertInstanceOf(BuildOutcome.Built.class, outcome).payload();

        assertEquals("Bore oversize beyond upper tolerance (Operation: Rough Turning)", payload.reworkDescription());
        assertNull(payload.rejectionDescription());

        Map<String, Object> mapped = EcrRequestMapper.toRmIntakeBody(payload);
        assertEquals("REWORK", mapped.get("type"));
        assertEquals("Bore oversize beyond upper tolerance (Operation: Rough Turning)", mapped.get("reworkDescription"));
    }

    @Test
    void extraPayloadMapsToReworkWithAdditionalProcessPrefix() {
        UUID id = UUID.randomUUID();
        BuildOutcome outcome = builder.build(
                baseRow(id, "EXECUTED", "EXTRA_PROCESS", "PO-1001", "Honing", List.of(param(1))));
        EcrExceptionPayload payload = assertInstanceOf(BuildOutcome.Built.class, outcome).payload();

        assertEquals("Bore oversize beyond upper tolerance (Operation: Honing)", payload.reworkDescription());
        Map<String, Object> mapped = EcrRequestMapper.toRmIntakeBody(payload);
        assertEquals("REWORK", mapped.get("type"));
        assertTrue(mapped.get("defectDescription").toString().startsWith("[ADDITIONAL PROCESS] Ref " + id + ": "));
    }

    @Test
    void refFormatIsExactInMappedDefectDescription() {
        UUID id = UUID.fromString("11111111-2222-4333-8444-555555555555");
        BuildOutcome outcome = builder.build(
                baseRow(id, "EXECUTED", "REJECT_AND_RESTART", "PO-1001", null, List.of(param(1))));
        EcrExceptionPayload payload = assertInstanceOf(BuildOutcome.Built.class, outcome).payload();
        String desc = EcrRequestMapper.toRmIntakeBody(payload).get("defectDescription").toString();

        assertEquals(
                "Ref 11111111-2222-4333-8444-555555555555: SC SC-2026-0042 | Hydraulic Body | Piece SC-2026-0042-P001 | Op Boring | Failed: Param1 12.1 (10–11)",
                desc);
    }

    @Test
    void zeroFailedParametersOmitsFailedSection() {
        UUID id = UUID.randomUUID();
        BuildOutcome outcome = builder.build(baseRow(id, "EXECUTED", "REJECT_AND_RESTART", "PO-1001", null, List.of()));
        EcrExceptionPayload payload = assertInstanceOf(BuildOutcome.Built.class, outcome).payload();
        String desc = EcrRequestMapper.toRmIntakeBody(payload).get("defectDescription").toString();

        assertTrue(!desc.contains("| Failed:"));
        assertTrue(desc.endsWith("Op Boring"));
    }

    @Test
    void fiveFailedParametersRendersAllFiveWithoutMoreSuffix() {
        UUID id = UUID.randomUUID();
        List<FailedParameterRow> five = List.of(param(1), param(2), param(3), param(4), param(5));
        BuildOutcome outcome = builder.build(baseRow(id, "EXECUTED", "REJECT_AND_RESTART", "PO-1001", null, five));
        EcrExceptionPayload payload = assertInstanceOf(BuildOutcome.Built.class, outcome).payload();
        String desc = EcrRequestMapper.toRmIntakeBody(payload).get("defectDescription").toString();

        assertTrue(desc.contains("Param5 12.5 (10–11)"));
        assertTrue(!desc.contains("more"));
    }

    @Test
    void sevenFailedParametersRendersFiveAndPlusTwoMore() {
        UUID id = UUID.randomUUID();
        List<FailedParameterRow> seven = List.of(
                param(1), param(2), param(3), param(4), param(5), param(6), param(7));
        BuildOutcome outcome = builder.build(baseRow(id, "EXECUTED", "REJECT_AND_RESTART", "PO-1001", null, seven));
        EcrExceptionPayload payload = assertInstanceOf(BuildOutcome.Built.class, outcome).payload();
        String desc = EcrRequestMapper.toRmIntakeBody(payload).get("defectDescription").toString();

        assertTrue(desc.contains("Param5 12.5 (10–11) +2 more"));
        assertTrue(!desc.contains("Param6"));
    }

    @Test
    void missingPoNumberReturnsSkippedMissingPo() {
        UUID id = UUID.randomUUID();
        BuildOutcome outcome = builder.build(baseRow(id, "EXECUTED", "REJECT_AND_RESTART", null, null, List.of()));
        assertEquals(BuildStatus.SKIPPED_MISSING_PO, outcome.status());
        assertEquals("SC-2026-0042", assertInstanceOf(BuildOutcome.SkippedMissingPo.class, outcome).scNumber());
    }

    @Test
    void blankPoNumberReturnsSkippedMissingPo() {
        UUID id = UUID.randomUUID();
        BuildOutcome outcome = builder.build(baseRow(id, "EXECUTED", "REJECT_AND_RESTART", "   ", null, List.of()));
        assertEquals(BuildStatus.SKIPPED_MISSING_PO, outcome.status());
    }

    @Test
    void notExecutedStatusReturnsSkippedNotExecuted() {
        UUID id = UUID.randomUUID();
        BuildOutcome outcome = builder.build(baseRow(id, "DECIDED", "REJECT_AND_RESTART", "PO-1001", null, List.of()));
        assertEquals(BuildStatus.SKIPPED_NOT_EXECUTED, outcome.status());
        assertEquals("DECIDED", assertInstanceOf(BuildOutcome.SkippedNotExecuted.class, outcome).actualStatus());
    }

    @Test
    void resolvedExecutedExceptionIsBuilt() {
        UUID id = UUID.randomUUID();
        ExceptionPayloadSourceRow resolved = new ExceptionPayloadSourceRow(
                id, "RESOLVED", Instant.parse("2026-12-10T09:00:00Z"),
                "EXTRA_PROCESS", "SC-2026-0042", "PO-1001", "Hydraulic Body",
                "SC-2026-0042-P001", "Boring", "Honing", "Ravi QC", "QC_FAIL",
                "Bore oversize", List.of(param(1)));
        BuildOutcome outcome = builder.build(resolved);
        assertEquals(BuildStatus.BUILT, outcome.status());
    }

    @Test
    void executedStatusWithNullExecutedAtIsSkippedAsNeverExecuted() {
        UUID id = UUID.randomUUID();
        ExceptionPayloadSourceRow neverExecuted = new ExceptionPayloadSourceRow(
                id, "EXECUTED", null,
                "REJECT_AND_RESTART", "SC-2026-0042", "PO-1001", "Hydraulic Body",
                "SC-2026-0042-P001", "Boring", null, "Ravi QC", "QC_FAIL",
                "Bore oversize", List.of());
        BuildOutcome outcome = builder.build(neverExecuted);
        assertEquals(BuildStatus.SKIPPED_NOT_EXECUTED, outcome.status());
    }

    @Test
    void executedThenCancelledExceptionIsSkipped() {
        UUID id = UUID.randomUUID();
        ExceptionPayloadSourceRow cancelled = new ExceptionPayloadSourceRow(
                id, "CANCELLED", Instant.parse("2026-12-10T09:00:00Z"),
                "REJECT_AND_RESTART", "SC-2026-0042", "PO-1001", "Hydraulic Body",
                "SC-2026-0042-P001", "Boring", null, "Ravi QC", "QC_FAIL",
                "Bore oversize", List.of());
        BuildOutcome outcome = builder.build(cancelled);
        assertEquals(BuildStatus.SKIPPED_NOT_EXECUTED, outcome.status());
    }

    @Test
    void cancelledScReturnsSkippedScCancelled() {
        UUID id = UUID.randomUUID();
        ExceptionPayloadSourceRow scCancelled = new ExceptionPayloadSourceRow(
                id, UUID.randomUUID(), "CANCELLED", "EXECUTED", Instant.parse("2026-12-10T09:00:00Z"),
                "REJECT_AND_RESTART", "SC-2026-0042", "PO-1001", "Hydraulic Body",
                "SC-2026-0042-P001", "Boring", null, "Ravi QC", "QC_FAIL",
                "Bore oversize", List.of());
        BuildOutcome outcome = builder.build(scCancelled);
        assertEquals(BuildStatus.SKIPPED_SC_CANCELLED, outcome.status());
        assertEquals("SC-2026-0042", assertInstanceOf(BuildOutcome.SkippedScCancelled.class, outcome).scNumber());
    }

    @Test
    void continueDispositionReturnsSkippedNotEcrType() {
        UUID id = UUID.randomUUID();
        ExceptionPayloadSourceRow row = new ExceptionPayloadSourceRow(
                id, UUID.randomUUID(), "ACTIVE", "RESOLVED", Instant.parse("2026-12-10T09:00:00Z"),
                "CONTINUE", "SC-2026-0042", "PO-1001", "Hydraulic Body",
                "SC-2026-0042-P001", "Boring", null, "Ravi QC", "QC_FAIL",
                "Minor cosmetic scratch", List.of());
        BuildOutcome outcome = builder.build(row);
        assertEquals(BuildStatus.SKIPPED_NOT_ECR_TYPE, outcome.status());
        assertEquals("CONTINUE", assertInstanceOf(BuildOutcome.SkippedNotEcrType.class, outcome).disposition());
    }

    @Test
    void unknownDispositionFailsFast() {
        UUID id = UUID.randomUUID();
        assertThrows(
                IllegalArgumentException.class,
                () -> builder.build(baseRow(id, "EXECUTED", "UNKNOWN_DISP", "PO-1001", null, List.of())));
    }

    @Test
    void truncationKeepsPrefixAndRefAndTruncatesOnlyFailedPart() {
        UUID id = UUID.randomUUID();
        String hugeName = "P".repeat(1200);
        List<FailedParameterRow> fiveHuge = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            fiveHuge.add(new FailedParameterRow(hugeName + i, "99", new BigDecimal("1"), new BigDecimal("2"), null));
        }

        BuildOutcome outcome = builder.build(baseRow(id, "EXECUTED", "EXTRA_PROCESS", "PO-1001", "Honing", fiveHuge));
        EcrExceptionPayload payload = assertInstanceOf(BuildOutcome.Built.class, outcome).payload();
        String desc = EcrRequestMapper.toRmIntakeBody(payload).get("defectDescription").toString();

        assertTrue(desc.length() <= EcrRequestMapper.MAX_TEXT_FIELD_LENGTH);
        assertTrue(desc.startsWith("[ADDITIONAL PROCESS] Ref " + id + ": SC SC-2026-0042 | Hydraulic Body | Piece SC-2026-0042-P001 | Op Boring | Failed:"));
        assertTrue(desc.endsWith("..."));
    }

    @Test
    void everyBuiltPayloadPassesEcrRequestMapper() {
        for (String disp : List.of("REJECT_AND_RESTART", "RETURN_TO_EARLIER_OPERATION", "EXTRA_PROCESS")) {
            UUID id = UUID.randomUUID();
            BuildOutcome outcome = builder.build(baseRow(id, "EXECUTED", disp, "PO-1001", "TargetOp", List.of(param(1))));
            EcrExceptionPayload payload = assertInstanceOf(BuildOutcome.Built.class, outcome).payload();
            Map<String, Object> body = EcrRequestMapper.toRmIntakeBody(payload);
            assertTrue(EcrRequestMapper.WHITELISTED_FIELDS.containsAll(body.keySet()));
        }
    }
}
