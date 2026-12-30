package com.velan.production.execution.traceability;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import com.velan.production.execution.traceability.TraceabilityDtos.ExportBundle;
import com.velan.production.execution.traceability.TraceabilityDtos.ParameterTraceRow;
import com.velan.production.execution.traceability.TraceabilityDtos.PieceEventTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.PieceTraceDetail;
import com.velan.production.execution.traceability.TraceabilityDtos.PmDispositionTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.QcExceptionTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.StepTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.VendorReworkTraceItem;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

/**
 * Generates downloadable CSV (UTF-8 BOM), Excel (.xlsx, 4 sheets), and PDF (landscape A4 via OpenPDF)
 * exports for Single Piece, Whole Product, and Whole SC traceability bundles.
 */
@Service
public class PieceTraceabilityExportService {

    private static final DateTimeFormatter IST_FMT = DateTimeFormatter
            .ofPattern("dd MMM yyyy HH:mm 'IST'")
            .withZone(ZoneId.of("Asia/Kolkata"));

    private static final String[] DETAIL_HEADERS = {
            "SC #", "PO #", "Product", "Serial #", "Piece Status", "Replacement",
            "Step #", "Operation", "Op Code", "Kind", "Attempt", "Op Status",
            "Flags", "Operator", "Machine", "Vendor", "DC #", "Vendor Verdict",
            "Started (IST)", "Completed (IST)", "QC Inspector", "QC Decision", "QC Inspected (IST)",
            "Param Code", "Param Name", "Param Kind", "Spec", "Spec Target", "Spec Min", "Spec Max",
            "Operator Value", "Operator Result", "Operator OOT", "Operator By", "Operator At (IST)",
            "QC Status", "QC Value", "QC Result", "QC By", "QC At (IST)",
            "Exceptions / Dispositions"
    };

    public byte[] exportCsv(ExportBundle bundle) {
        StringBuilder sb = new StringBuilder(8192);
        sb.append('\uFEFF'); // UTF-8 BOM for Excel compatibility
        appendCsvRow(sb, DETAIL_HEADERS);

        for (PieceTraceDetail piece : bundle.pieces()) {
            if (piece.steps().isEmpty()) {
                appendCsvRow(sb, buildDetailRow(piece, null, null));
                continue;
            }
            for (StepTraceItem step : piece.steps()) {
                if (step.parameters().isEmpty()) {
                    appendCsvRow(sb, buildDetailRow(piece, step, null));
                } else {
                    for (ParameterTraceRow param : step.parameters()) {
                        appendCsvRow(sb, buildDetailRow(piece, step, param));
                    }
                }
            }
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public byte[] exportExcel(ExportBundle bundle) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle headerStyle = createHeaderStyle(wb);
            CellStyle failStyle = createTintStyle(wb, IndexedColors.ROSE);
            CellStyle warnStyle = createTintStyle(wb, IndexedColors.LIGHT_YELLOW);
            CellStyle passStyle = createTintStyle(wb, IndexedColors.LIGHT_GREEN);
            CellStyle mutedStyle = createTintStyle(wb, IndexedColors.GREY_25_PERCENT);

            // Sheet 1: Summary
            Sheet summarySheet = wb.createSheet("Summary");
            String[] summaryHeaders = {
                    "SC #", "PO #", "SC Status", "Product", "Serial #", "Piece Status",
                    "Replacement", "Steps Completed", "Steps Total",
                    "Has FAIL", "Has OOT", "Has NCR/Exception", "Has Rework", "Has Extra/Ad-Hoc",
                    "Original Piece", "Replacements"
            };
            writeHeaderRow(summarySheet, summaryHeaders, headerStyle);
            int rIdx = 1;
            for (PieceTraceDetail piece : bundle.pieces()) {
                Row row = summarySheet.createRow(rIdx++);
                String[] vals = {
                        piece.scNumber(),
                        nvl(piece.poNumber()),
                        piece.scStatus(),
                        piece.productName(),
                        piece.serialNumber(),
                        piece.pieceStatus(),
                        piece.isReplacement() ? "YES" : "NO",
                        String.valueOf(piece.completedSteps()),
                        String.valueOf(piece.totalSteps()),
                        piece.hasFail() ? "YES" : "NO",
                        piece.hasOot() ? "YES" : "NO",
                        piece.hasException() ? "YES" : "NO",
                        piece.hasRework() ? "YES" : "NO",
                        piece.hasExtraOrAdhoc() ? "YES" : "NO",
                        piece.originalPiece() != null ? piece.originalPiece().serialNumber() : "",
                        piece.replacementPieces().stream()
                                .map(TraceabilityDtos.ReplacementLink::serialNumber)
                                .collect(Collectors.joining(", "))
                };
                CellStyle rowTint = (piece.hasFail() || piece.hasException()) ? failStyle
                        : (piece.hasOot() || piece.hasRework()) ? warnStyle
                        : "COMPLETED".equalsIgnoreCase(piece.pieceStatus()) ? passStyle : null;
                writeStringCells(row, vals, rowTint);
            }
            finalizeSheet(summarySheet, summaryHeaders.length, rIdx - 1);

            // Sheet 2: Parameter Details
            Sheet detailSheet = wb.createSheet("Parameter Details");
            writeHeaderRow(detailSheet, DETAIL_HEADERS, headerStyle);
            int dIdx = 1;
            for (PieceTraceDetail piece : bundle.pieces()) {
                if (piece.steps().isEmpty()) {
                    writeStringCells(detailSheet.createRow(dIdx++), buildDetailRow(piece, null, null), null);
                    continue;
                }
                for (StepTraceItem step : piece.steps()) {
                    if (step.parameters().isEmpty()) {
                        CellStyle tint = resolveStepTint(step, null, failStyle, warnStyle, passStyle, mutedStyle);
                        writeStringCells(detailSheet.createRow(dIdx++), buildDetailRow(piece, step, null), tint);
                    } else {
                        for (ParameterTraceRow param : step.parameters()) {
                            CellStyle tint = resolveStepTint(step, param, failStyle, warnStyle, passStyle, mutedStyle);
                            writeStringCells(detailSheet.createRow(dIdx++), buildDetailRow(piece, step, param), tint);
                        }
                    }
                }
            }
            finalizeSheet(detailSheet, DETAIL_HEADERS.length, dIdx - 1);

            // Sheet 3: Exceptions & Rework
            Sheet excSheet = wb.createSheet("Exceptions & Rework");
            String[] excHeaders = {
                    "SC #", "Product", "Serial #", "Step #", "Operation", "Attempt",
                    "Category", "Type / Origin", "Status", "Reason / Remarks",
                    "ECR / Vendor DC", "Raised / Created By", "Timestamp (IST)", "Disposition / Verdict Details"
            };
            writeHeaderRow(excSheet, excHeaders, headerStyle);
            int eIdx = 1;
            for (PieceTraceDetail piece : bundle.pieces()) {
                for (StepTraceItem step : piece.steps()) {
                    for (QcExceptionTraceItem exc : step.exceptions()) {
                        String dispSummary = exc.dispositions().stream()
                                .map(d -> d.disposition() + ": " + nvl(d.reason()) + " (" + nvl(d.decidedBy()) + ", " + fmt(d.decidedAt()) + ")")
                                .collect(Collectors.joining(" | "));
                        writeStringCells(excSheet.createRow(eIdx++), new String[]{
                                piece.scNumber(), piece.productName(), piece.serialNumber(),
                                String.valueOf(step.stepOrder()), step.operationName(), String.valueOf(step.attemptNo()),
                                "QC_EXCEPTION", exc.exceptionType(), exc.status(), nvl(exc.reason()),
                                nvl(exc.ecrStatus()) + (exc.ecrReference() != null ? " (" + exc.ecrReference() + ")" : ""),
                                nvl(exc.raisedBy()), fmt(exc.raisedAt()), dispSummary
                        }, failStyle);
                    }
                    for (VendorReworkTraceItem rw : step.reworkCycles()) {
                        String verdictSummary = rw.pieceVerdict() != null
                                ? "Verdict: " + rw.pieceVerdict() + " — " + nvl(rw.pieceRemark())
                                : "";
                        writeStringCells(excSheet.createRow(eIdx++), new String[]{
                                piece.scNumber(), piece.productName(), piece.serialNumber(),
                                String.valueOf(step.stepOrder()), step.operationName(), String.valueOf(step.attemptNo()),
                                "VENDOR_REWORK #" + rw.cycleNo(), rw.origin() + "/" + rw.qcMode(), rw.status(), nvl(rw.remarks()),
                                nvl(rw.vendorName()) + (rw.dcNumber() != null ? " • DC " + rw.dcNumber() : ""),
                                nvl(rw.decidedBy()), fmt(rw.createdAt()), verdictSummary
                        }, warnStyle);
                    }
                }
            }
            finalizeSheet(excSheet, excHeaders.length, eIdx - 1);

            // Sheet 4: Event Timeline
            Sheet evtSheet = wb.createSheet("Event Timeline");
            String[] evtHeaders = {
                    "SC #", "Product", "Serial #", "Event Type", "From Status", "To Status",
                    "Actor", "Occurred (IST)", "Note"
            };
            writeHeaderRow(evtSheet, evtHeaders, headerStyle);
            int evIdx = 1;
            for (PieceTraceDetail piece : bundle.pieces()) {
                for (PieceEventTraceItem ev : piece.events()) {
                    writeStringCells(evtSheet.createRow(evIdx++), new String[]{
                            piece.scNumber(), piece.productName(), piece.serialNumber(),
                            ev.eventType(), nvl(ev.fromStatus()), nvl(ev.toStatus()),
                            nvl(ev.actorName()), fmt(ev.occurredAt()), nvl(ev.note())
                    }, null);
                }
            }
            finalizeSheet(evtSheet, evtHeaders.length, evIdx - 1);

            wb.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to generate Excel traceability export", ex);
        }
    }

    public byte[] exportPdf(ExportBundle bundle) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document doc = new Document(PageSize.A4.rotate(), 24, 24, 30, 30);
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            String generatedAt = IST_FMT.format(Instant.now());
            writer.setPageEvent(new FooterPageEvent(bundle.title(), generatedAt));
            doc.open();

            Font titleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 14, new Color(15, 23, 42));
            Font subtitleFont = FontFactory.getFont(FontFactory.HELVETICA, 8.5f, new Color(71, 85, 105));
            Font pieceHeaderFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9.5f, Color.WHITE);
            Font stepTitleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8f, new Color(30, 41, 59));
            Font metaFont = FontFactory.getFont(FontFactory.HELVETICA, 6.8f, new Color(71, 85, 105));
            Font tblHeaderFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 6.6f, new Color(15, 23, 42));
            Font cellFont = FontFactory.getFont(FontFactory.HELVETICA, 6.5f, new Color(30, 41, 59));
            Font boldCellFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 6.5f, new Color(15, 23, 42));

            Paragraph title = new Paragraph(bundle.title(), titleFont);
            title.setSpacingAfter(2f);
            doc.add(title);

            Paragraph sub = new Paragraph(bundle.subtitle() + " • Generated: " + generatedAt, subtitleFont);
            sub.setSpacingAfter(10f);
            doc.add(sub);

            if (bundle.pieces().isEmpty()) {
                doc.add(new Paragraph("No pieces found for this export scope.", subtitleFont));
            }

            for (int pIdx = 0; pIdx < bundle.pieces().size(); pIdx++) {
                PieceTraceDetail piece = bundle.pieces().get(pIdx);
                if (pIdx > 0) {
                    doc.newPage();
                }

                // Piece Banner
                PdfPTable banner = new PdfPTable(new float[]{5f, 3f, 2f});
                banner.setWidthPercentage(100);
                banner.setSpacingAfter(5f);

                String flags = buildPieceFlagsText(piece);
                PdfPCell cLeft = new PdfPCell(new Phrase(
                        piece.productName() + "  |  " + piece.serialNumber()
                                + (piece.isReplacement() ? "  [REPLACEMENT]" : ""),
                        pieceHeaderFont));
                cLeft.setBackgroundColor(new Color(15, 23, 42));
                cLeft.setPadding(6f);
                cLeft.setBorder(Rectangle.NO_BORDER);

                PdfPCell cMid = new PdfPCell(new Phrase(
                        "Status: " + piece.pieceStatus() + "  •  Steps: " + piece.completedSteps() + "/" + piece.totalSteps(),
                        FontFactory.getFont(FontFactory.HELVETICA, 7.5f, new Color(226, 232, 240))));
                cMid.setBackgroundColor(new Color(15, 23, 42));
                cMid.setHorizontalAlignment(Element.ALIGN_RIGHT);
                cMid.setVerticalAlignment(Element.ALIGN_MIDDLE);
                cMid.setPadding(6f);
                cMid.setBorder(Rectangle.NO_BORDER);

                PdfPCell cRight = new PdfPCell(new Phrase(
                        flags.isEmpty() ? "NO ISSUES" : flags,
                        FontFactory.getFont(FontFactory.HELVETICA_BOLD, 6.8f,
                                flags.isEmpty() ? new Color(134, 239, 172) : new Color(254, 202, 202))));
                cRight.setBackgroundColor(new Color(15, 23, 42));
                cRight.setHorizontalAlignment(Element.ALIGN_RIGHT);
                cRight.setVerticalAlignment(Element.ALIGN_MIDDLE);
                cRight.setPadding(6f);
                cRight.setBorder(Rectangle.NO_BORDER);

                banner.addCell(cLeft);
                banner.addCell(cMid);
                banner.addCell(cRight);
                doc.add(banner);

                // Operations + Parameters
                for (StepTraceItem step : piece.steps()) {
                    PdfPTable stepBox = new PdfPTable(1);
                    stepBox.setWidthPercentage(100);
                    stepBox.setKeepTogether(false);
                    stepBox.setSpacingAfter(4f);

                    String stepFlags = buildStepFlagsText(step);
                    String headText = "#" + step.stepOrder() + "  " + step.operationName()
                            + (step.operationCode() != null ? " (" + step.operationCode() + ")" : "")
                            + "  •  " + step.operationKind()
                            + (step.isUpcoming() ? "  •  UPCOMING" : "  •  Attempt #" + step.attemptNo() + "  •  " + step.status())
                            + (stepFlags.isEmpty() ? "" : "  [" + stepFlags + "]");

                    Color headBg = step.isUpcoming()
                            ? new Color(241, 245, 249)
                            : ("FAILED".equalsIgnoreCase(step.status()) || "SUPERSEDED".equalsIgnoreCase(step.status()))
                            ? new Color(254, 226, 226)
                            : ("PASSED".equalsIgnoreCase(step.status()) ? new Color(220, 252, 231) : new Color(224, 242, 254));

                    PdfPCell headCell = new PdfPCell(new Phrase(headText, stepTitleFont));
                    headCell.setBackgroundColor(headBg);
                    headCell.setPadding(4f);
                    headCell.setBorderColor(new Color(203, 213, 225));
                    stepBox.addCell(headCell);

                    if (!step.isUpcoming()) {
                        String meta = buildWhoWhenWhere(step);
                        if (!meta.isEmpty()) {
                            PdfPCell metaCell = new PdfPCell(new Phrase(meta, metaFont));
                            metaCell.setBackgroundColor(new Color(248, 250, 252));
                            metaCell.setPadding(3f);
                            metaCell.setBorderColor(new Color(203, 213, 225));
                            stepBox.addCell(metaCell);
                        }
                    }

                    if (!step.parameters().isEmpty()) {
                        PdfPTable pTable = new PdfPTable(new float[]{2.4f, 2.0f, 1.8f, 0.9f, 1.5f, 1.8f, 0.9f, 1.5f});
                        pTable.setWidthPercentage(100);
                        String[] pHeaders = {
                                "Parameter", "Spec", "Operator Value", "Op Res", "Operator By / At",
                                "QC Value", "QC Res", "QC By / At"
                        };
                        for (String h : pHeaders) {
                            PdfPCell hc = new PdfPCell(new Phrase(h, tblHeaderFont));
                            hc.setBackgroundColor(new Color(226, 232, 240));
                            hc.setPadding(2.5f);
                            hc.setBorderColor(new Color(203, 213, 225));
                            pTable.addCell(hc);
                        }
                        for (ParameterTraceRow pr : step.parameters()) {
                            Color rowBg = (pr.operatorResult() != null && "FAIL".equalsIgnoreCase(pr.operatorResult()))
                                    || (pr.qcResult() != null && "FAIL".equalsIgnoreCase(pr.qcResult()))
                                    ? new Color(254, 242, 242)
                                    : (pr.operatorOot() ? new Color(254, 249, 195) : Color.WHITE);

                            addPdfCell(pTable, pr.name() + " (" + pr.code() + ")", cellFont, rowBg);
                            addPdfCell(pTable, nvl(pr.expectedDisplay()), cellFont, rowBg);
                            addPdfCell(pTable, nvl(pr.operatorValue()) + (pr.operatorOot() ? " [OOT]" : ""), boldCellFont, rowBg);
                            addPdfCell(pTable, nvl(pr.operatorResult()), boldCellFont, resultBg(pr.operatorResult(), pr.operatorOot(), rowBg));
                            addPdfCell(pTable, compactByAt(pr.operatorSubmittedBy(), pr.operatorSubmittedAt()), metaFont, rowBg);
                            addPdfCell(pTable, nvl(pr.qcValue()), boldCellFont, rowBg);
                            addPdfCell(pTable, nvl(pr.qcResult()), boldCellFont, resultBg(pr.qcResult(), false, rowBg));
                            addPdfCell(pTable, compactByAt(pr.qcRecordedBy(), pr.qcRecordedAt()), metaFont, rowBg);
                        }
                        PdfPCell nested = new PdfPCell(pTable);
                        nested.setPadding(0f);
                        nested.setBorderColor(new Color(203, 213, 225));
                        stepBox.addCell(nested);
                    }

                    // Exceptions & Rework lines inside the step box
                    for (QcExceptionTraceItem exc : step.exceptions()) {
                        StringBuilder line = new StringBuilder("NCR/Exception: ")
                                .append(exc.exceptionType()).append(" [").append(exc.status()).append("] — ")
                                .append(nvl(exc.reason()))
                                .append(" (").append(nvl(exc.raisedBy())).append(", ").append(fmt(exc.raisedAt())).append(")");
                        for (PmDispositionTraceItem d : exc.dispositions()) {
                            line.append("  →  Disposition: ").append(d.disposition())
                                    .append(" — ").append(nvl(d.reason()));
                        }
                        PdfPCell ec = new PdfPCell(new Phrase(line.toString(),
                                FontFactory.getFont(FontFactory.HELVETICA, 6.5f, new Color(153, 27, 27))));
                        ec.setBackgroundColor(new Color(254, 242, 242));
                        ec.setPadding(3f);
                        ec.setBorderColor(new Color(252, 165, 165));
                        stepBox.addCell(ec);
                    }

                    for (VendorReworkTraceItem rw : step.reworkCycles()) {
                        String line = "Vendor Rework #" + rw.cycleNo() + " [" + rw.status() + "] — "
                                + nvl(rw.vendorName()) + (rw.dcNumber() != null ? " • DC " + rw.dcNumber() : "")
                                + (rw.pieceVerdict() != null ? " • Verdict: " + rw.pieceVerdict() : "")
                                + (rw.remarks() != null ? " — " + rw.remarks() : "");
                        PdfPCell rc = new PdfPCell(new Phrase(line,
                                FontFactory.getFont(FontFactory.HELVETICA, 6.5f, new Color(146, 64, 14))));
                        rc.setBackgroundColor(new Color(255, 251, 235));
                        rc.setPadding(3f);
                        rc.setBorderColor(new Color(252, 211, 77));
                        stepBox.addCell(rc);
                    }

                    doc.add(stepBox);
                }
            }

            doc.close();
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to generate PDF traceability export", ex);
        }
    }

    private static String[] buildDetailRow(PieceTraceDetail piece, StepTraceItem step, ParameterTraceRow param) {
        String excText = "";
        if (step != null && !step.exceptions().isEmpty()) {
            excText = step.exceptions().stream()
                    .map(e -> {
                        String d = e.dispositions().stream()
                                .map(PmDispositionTraceItem::disposition)
                                .collect(Collectors.joining("/"));
                        return e.exceptionType() + "[" + e.status() + "]" + (d.isEmpty() ? "" : "→" + d) + ": " + nvl(e.reason());
                    })
                    .collect(Collectors.joining(" | "));
        }
        return new String[]{
                piece.scNumber(),
                nvl(piece.poNumber()),
                piece.productName(),
                piece.serialNumber(),
                piece.pieceStatus(),
                piece.isReplacement() ? "YES" : "NO",
                step != null ? String.valueOf(step.stepOrder()) : "",
                step != null ? step.operationName() : "",
                step != null ? nvl(step.operationCode()) : "",
                step != null ? nvl(step.operationKind()) : "",
                step != null && !step.isUpcoming() ? String.valueOf(step.attemptNo()) : "",
                step != null ? step.status() : "",
                step != null ? buildStepFlagsText(step) : "",
                step != null ? nvl(step.operatorName()) : "",
                step != null ? nvl(step.machineName()) : "",
                step != null ? nvl(step.vendorName()) : "",
                step != null ? nvl(step.vendorDcNumber()) : "",
                step != null ? nvl(step.vendorVerdict()) : "",
                step != null ? fmt(step.startedAt()) : "",
                step != null ? fmt(step.completedAt()) : "",
                step != null ? nvl(step.qcInspectorName()) : "",
                step != null ? nvl(step.qcDecision()) : "",
                step != null ? fmt(step.qcInspectedAt()) : "",
                param != null ? param.code() : "",
                param != null ? param.name() : "",
                param != null ? param.kind() : "",
                param != null ? nvl(param.expectedDisplay()) : "",
                param != null && param.targetValue() != null ? param.targetValue().stripTrailingZeros().toPlainString() : "",
                param != null && param.minValue() != null ? param.minValue().stripTrailingZeros().toPlainString() : "",
                param != null && param.maxValue() != null ? param.maxValue().stripTrailingZeros().toPlainString() : "",
                param != null ? nvl(param.operatorValue()) : "",
                param != null ? nvl(param.operatorResult()) : "",
                param != null && param.operatorOot() ? "YES" : "",
                param != null ? nvl(param.operatorSubmittedBy()) : "",
                param != null ? fmt(param.operatorSubmittedAt()) : "",
                param != null ? nvl(param.qcStatus()) : "",
                param != null ? nvl(param.qcValue()) : "",
                param != null ? nvl(param.qcResult()) : "",
                param != null ? nvl(param.qcRecordedBy()) : "",
                param != null ? fmt(param.qcRecordedAt()) : "",
                excText
        };
    }

    private static String buildPieceFlagsText(PieceTraceDetail piece) {
        List<String> flags = new ArrayList<>();
        if (piece.hasFail()) flags.add("FAIL");
        if (piece.hasOot()) flags.add("OOT");
        if (piece.hasException()) flags.add("NCR");
        if (piece.hasRework()) flags.add("REWORK");
        if (piece.hasExtraOrAdhoc()) flags.add("EXTRA/AD-HOC");
        return String.join(" • ", flags);
    }

    private static String buildStepFlagsText(StepTraceItem step) {
        List<String> flags = new ArrayList<>();
        if (step.isUpcoming()) flags.add("UPCOMING");
        if (step.isExtraProcess()) flags.add("EXTRA");
        if (step.isPieceScopedAdhoc()) flags.add("AD-HOC");
        if (step.attemptNo() > 1) flags.add("REATTEMPT");
        if (!step.reworkCycles().isEmpty()) flags.add("REWORK");
        return String.join(", ", flags);
    }

    private static String buildWhoWhenWhere(StepTraceItem step) {
        List<String> parts = new ArrayList<>();
        if (step.operatorName() != null) parts.add("Operator: " + step.operatorName());
        if (step.machineName() != null) parts.add("Machine: " + step.machineName());
        if (step.startedAt() != null) parts.add("Started: " + fmt(step.startedAt()));
        if (step.completedAt() != null) parts.add("Completed: " + fmt(step.completedAt()));
        if (step.qcInspectorName() != null) {
            parts.add("QC: " + step.qcInspectorName()
                    + (step.qcDecision() != null ? " (" + step.qcDecision() + ")" : "")
                    + (step.qcInspectedAt() != null ? " @ " + fmt(step.qcInspectedAt()) : ""));
        }
        if (step.vendorName() != null || step.vendorDcNumber() != null) {
            parts.add("Vendor: " + nvl(step.vendorName())
                    + (step.vendorDcNumber() != null ? " DC# " + step.vendorDcNumber() : "")
                    + (step.vendorVerdict() != null ? " [" + step.vendorVerdict() + "]" : ""));
        }
        return String.join("   |   ", parts);
    }

    private static String compactByAt(String by, Instant at) {
        if (by == null && at == null) {
            return "";
        }
        if (by != null && at != null) {
            return by + "\n" + fmt(at);
        }
        return by != null ? by : fmt(at);
    }

    private static void addPdfCell(PdfPTable table, String text, Font font, Color bg) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font));
        cell.setBackgroundColor(bg);
        cell.setPadding(2.5f);
        cell.setBorderColor(new Color(226, 232, 240));
        table.addCell(cell);
    }

    private static Color resultBg(String result, boolean oot, Color fallback) {
        if ("FAIL".equalsIgnoreCase(result)) {
            return new Color(254, 202, 202);
        }
        if (oot) {
            return new Color(254, 240, 138);
        }
        if ("PASS".equalsIgnoreCase(result)) {
            return new Color(187, 247, 208);
        }
        return fallback;
    }

    private static CellStyle resolveStepTint(
            StepTraceItem step,
            ParameterTraceRow param,
            CellStyle failStyle,
            CellStyle warnStyle,
            CellStyle passStyle,
            CellStyle mutedStyle) {
        if (step.isUpcoming()) return mutedStyle;
        if (param != null) {
            if ("FAIL".equalsIgnoreCase(param.operatorResult()) || "FAIL".equalsIgnoreCase(param.qcResult())) return failStyle;
            if (param.operatorOot()) return warnStyle;
        }
        if ("FAILED".equalsIgnoreCase(step.status()) || "SUPERSEDED".equalsIgnoreCase(step.status())) return failStyle;
        if (step.isExtraProcess() || step.isPieceScopedAdhoc() || !step.reworkCycles().isEmpty()) return warnStyle;
        if ("PASSED".equalsIgnoreCase(step.status())) return passStyle;
        return null;
    }

    private static CellStyle createHeaderStyle(XSSFWorkbook wb) {
        CellStyle style = wb.createCellStyle();
        org.apache.poi.ss.usermodel.Font font = wb.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        style.setFont(font);
        style.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setBorderBottom(BorderStyle.THIN);
        return style;
    }

    private static CellStyle createTintStyle(XSSFWorkbook wb, IndexedColors color) {
        CellStyle style = wb.createCellStyle();
        style.setFillForegroundColor(color.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }

    private static void writeHeaderRow(Sheet sheet, String[] headers, CellStyle style) {
        Row row = sheet.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            Cell c = row.createCell(i);
            c.setCellValue(headers[i]);
            c.setCellStyle(style);
        }
    }

    private static void writeStringCells(Row row, String[] values, CellStyle style) {
        for (int i = 0; i < values.length; i++) {
            Cell c = row.createCell(i);
            c.setCellValue(values[i] != null ? values[i] : "");
            if (style != null) {
                c.setCellStyle(style);
            }
        }
    }

    private static void finalizeSheet(Sheet sheet, int colCount, int lastRow) {
        sheet.createFreezePane(0, 1);
        if (colCount > 0 && lastRow >= 0) {
            sheet.setAutoFilter(new CellRangeAddress(0, Math.max(lastRow, 0), 0, colCount - 1));
        }
        for (int i = 0; i < colCount; i++) {
            sheet.setColumnWidth(i, i == 7 || i == 24 || i == colCount - 1 ? 24 * 256 : 16 * 256);
        }
    }

    private static void appendCsvRow(StringBuilder sb, String[] values) {
        for (int i = 0; i < values.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(csvEscape(values[i]));
        }
        sb.append("\r\n");
    }

    private static String csvEscape(String raw) {
        String val = raw == null ? "" : raw;
        if (!val.isEmpty()) {
            char ch = val.charAt(0);
            if (ch == '=' || ch == '+' || ch == '@' || ch == '\t' || ch == '\r') {
                val = "'" + val;
            }
        }
        if (val.contains(",") || val.contains("\"") || val.contains("\n") || val.contains("\r")) {
            return "\"" + val.replace("\"", "\"\"") + "\"";
        }
        return val;
    }

    private static String fmt(Instant instant) {
        return instant == null ? "" : IST_FMT.format(instant);
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }

    private static final class FooterPageEvent extends PdfPageEventHelper {
        private final String title;
        private final String generatedAt;
        private final Font footerFont = FontFactory.getFont(FontFactory.HELVETICA, 6.5f, new Color(100, 116, 139));

        private FooterPageEvent(String title, String generatedAt) {
            this.title = title;
            this.generatedAt = generatedAt;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            PdfPTable footer = new PdfPTable(new float[]{6f, 2f});
            try {
                footer.setTotalWidth(document.right() - document.left());
                PdfPCell left = new PdfPCell(new Phrase("Velan Production • " + title + " • " + generatedAt, footerFont));
                left.setBorder(Rectangle.TOP);
                left.setBorderColor(new Color(203, 213, 225));
                left.setPaddingTop(3f);

                PdfPCell right = new PdfPCell(new Phrase("Page " + writer.getPageNumber(), footerFont));
                right.setBorder(Rectangle.TOP);
                right.setBorderColor(new Color(203, 213, 225));
                right.setHorizontalAlignment(Element.ALIGN_RIGHT);
                right.setPaddingTop(3f);

                footer.addCell(left);
                footer.addCell(right);
                footer.writeSelectedRows(0, -1, document.left(), document.bottom() - 4f, writer.getDirectContent());
            } catch (Exception ignored) {
                // Footer rendering should never break export generation
            }
        }
    }
}
