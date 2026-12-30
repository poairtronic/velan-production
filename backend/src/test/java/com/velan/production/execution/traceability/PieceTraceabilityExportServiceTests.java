package com.velan.production.execution.traceability;

import com.velan.production.execution.traceability.TraceabilityDtos.ExportBundle;
import com.velan.production.execution.traceability.TraceabilityDtos.ParameterTraceRow;
import com.velan.production.execution.traceability.TraceabilityDtos.PieceEventTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.PieceTraceDetail;
import com.velan.production.execution.traceability.TraceabilityDtos.PmDispositionTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.QcExceptionTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.ReplacementLink;
import com.velan.production.execution.traceability.TraceabilityDtos.StepTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.VendorReworkTraceItem;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PieceTraceabilityExportServiceTests {

    private final PieceTraceabilityExportService exportService = new PieceTraceabilityExportService();

    private ExportBundle sampleBundle() {
        Instant t1 = Instant.parse("2026-12-30T04:00:00Z");
        Instant t2 = Instant.parse("2026-12-30T05:30:00Z");

        ParameterTraceRow paramPass = new ParameterTraceRow(
                UUID.randomUUID(), 1, "DIA", "Outer Diameter", "Measure at center", "DYNAMIC", "NUMERIC", "mm",
                true, new BigDecimal("10.00"), new BigDecimal("9.90"), new BigDecimal("10.10"),
                "Target 10 mm [Min 9.9 – Max 10.1]",
                "SUBMITTED", "10.02 mm", "PASS", null, null, "Ravi", t1, false,
                "SUBMITTED", "10.01 mm", "PASS", null, null, "Priya", t2);

        ParameterTraceRow paramFailOot = new ParameterTraceRow(
                UUID.randomUUID(), 2, "LEN", "Length", null, "DYNAMIC", "NUMERIC", "mm",
                true, new BigDecimal("50.00"), new BigDecimal("49.80"), new BigDecimal("50.20"),
                "Target 50 mm [Min 49.8 – Max 50.2]",
                "SUBMITTED", "50.50 mm", "PASS", null, null, "Ravi", t1, true,
                "SUBMITTED", "50.45 mm", "FAIL", null, null, "Priya", t2);

        QcExceptionTraceItem exc = new QcExceptionTraceItem(
                UUID.randomUUID(), "DIMENSION_OUT", "=FORMULA_TEST_REASON", "RESOLVED_REWORK", 1,
                "SENT", "ECR-001", null, null, "Priya", t2,
                List.of(new PmDispositionTraceItem(UUID.randomUUID(), "EXTRA_PROCESS", "Re-machine", "Arun PM", t2)));

        VendorReworkTraceItem rw = new VendorReworkTraceItem(
                UUID.randomUUID(), 1, "PRODUCTION", "BOTH", "RETURNED", "Apex Heat", "DC-88", 1,
                "Stress relieve", "PASS", "OK now", "Priya", t1, t2, t1);

        StepTraceItem doneStep = new StepTraceItem(
                UUID.randomUUID(), 1, "OPERATION", "Turning", "OP10", "IN_HOUSE",
                false, false, false, UUID.randomUUID(), 1, "FAILED", "IN_HOUSE",
                "Ravi", "CNC-01", t1, t2, "Priya", "FAILED", "Oversize", t2,
                null, null, null, null, null, false, null,
                List.of(paramPass, paramFailOot), List.of(exc), List.of(rw));

        StepTraceItem upcomingStep = new StepTraceItem(
                UUID.randomUUID(), 2, "OPERATION", "Grinding", "OP20", "IN_HOUSE",
                false, false, true, null, 0, "UPCOMING", null,
                null, null, null, null, null, null, null, null,
                null, null, null, null, null, false, null,
                List.of(), List.of(), List.of());

        PieceTraceDetail piece = new PieceTraceDetail(
                UUID.randomUUID(), "2671", "PO-99", "ACTIVE", "RM",
                UUID.randomUUID(), UUID.randomUUID(), "JIG FEET", 2,
                UUID.randomUUID(), "2671-JF-1", "JIG FEET — 2671-JF-1", "ON_HOLD_QC_FAILED",
                false, null, List.of(new ReplacementLink(UUID.randomUUID(), "2671-JF-1-R1", "CREATED", 1)),
                true, true, true, true, false, 0, 2,
                List.of(doneStep, upcomingStep),
                List.of(new PieceEventTraceItem(UUID.randomUUID(), null, "CREATED", null, "CREATED", "Admin", t1, "Generated")));

        return new ExportBundle("Piece Trace Report", "SC 2671 • JIG FEET", "trace_piece_2671", List.of(piece));
    }

    @Test
    void csvExportIncludesBomHeadersUpcomingAndValues() {
        byte[] bytes = exportService.exportCsv(sampleBundle());
        String csv = new String(bytes, StandardCharsets.UTF_8);

        assertThat(csv).startsWith("\uFEFF");
        assertThat(csv).contains("SC #", "Operator Value", "QC Value", "UPCOMING", "10.02 mm", "50.45 mm", "Turning", "Grinding");
    }

    @Test
    void excelExportProducesFourValidSheets() throws Exception {
        byte[] bytes = exportService.exportExcel(sampleBundle());
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(4);
            assertThat(wb.getSheetName(0)).isEqualTo("Summary");
            assertThat(wb.getSheetName(1)).isEqualTo("Parameter Details");
            assertThat(wb.getSheetName(2)).isEqualTo("Exceptions & Rework");
            assertThat(wb.getSheetName(3)).isEqualTo("Event Timeline");

            assertThat(wb.getSheet("Summary").getLastRowNum()).isEqualTo(1);
            assertThat(wb.getSheet("Parameter Details").getLastRowNum()).isEqualTo(3); // 2 params + 1 upcoming step
            assertThat(wb.getSheet("Exceptions & Rework").getLastRowNum()).isEqualTo(2); // 1 exc + 1 rework
            assertThat(wb.getSheet("Event Timeline").getLastRowNum()).isEqualTo(1);
        }
    }

    @Test
    void pdfExportProducesValidPdfMagicBytesAndNonEmptyOutput() {
        byte[] bytes = exportService.exportPdf(sampleBundle());
        assertThat(bytes.length).isGreaterThan(500);
        String header = new String(bytes, 0, 5, StandardCharsets.US_ASCII);
        assertThat(header).isEqualTo("%PDF-");
    }
}
