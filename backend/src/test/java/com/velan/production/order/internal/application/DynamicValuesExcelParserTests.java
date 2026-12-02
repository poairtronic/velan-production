package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class DynamicValuesExcelParserTests {

    private final DynamicValuesExcelParser parser = new DynamicValuesExcelParser();

    @Test
    void validFileWithRangesTargetOnlyHmLmAndSuffixesParsesCleanly() throws Exception {
        byte[] bytes = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("DynamicValues");
            writeHeader(s);

            Row r1 = s.createRow(1);
            r1.createCell(0).setCellValue("APG Body");
            r1.createCell(1).setCellValue("OP10_TURNING");
            r1.createCell(2).setCellValue("OD TURNING_001");
            r1.createCell(3).setCellValue(35.3);
            r1.createCell(4).setCellValue(35.4);
            r1.createCell(5).setCellValue(35.3);

            Row r2 = s.createRow(2);
            r2.createCell(0).setCellValue("SRG Ring hm");
            r2.createCell(1).setCellValue("OP10_TURNING");
            r2.createCell(2).setCellValue("OD TURNING");
            r2.createCell(5).setCellValue("12.5000"); // target-only

            Row r3 = s.createRow(3);
            r3.createCell(0).setCellValue("SRG Ring lm");
            r3.createCell(1).setCellValue("OP10_TURNING");
            r3.createCell(2).setCellValue("OD TURNING");
            r3.createCell(3).setCellValue(12.4);
            r3.createCell(4).setCellValue(12.6);
            r3.createCell(5).setCellValue(12.5);
        });

        DynamicValuesExcelParser.ParseResult res = parser.parse(bytes, "dyn.xlsx");
        assertTrue(res.fileValid());
        assertEquals(3, res.totalDataRows());
        assertTrue(res.errors().isEmpty());
        assertEquals(new BigDecimal("35.3"), res.rows().get(0).minValue());
        assertNull(res.rows().get(1).minValue());
        assertNull(res.rows().get(1).maxValue());
        assertEquals(new BigDecimal("12.5"), res.rows().get(1).targetValue());
    }

    @Test
    void reorderedColumnsAndHeaderVariantsAccepted() throws Exception {
        byte[] bytes = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            Row h = s.createRow(0);
            h.createCell(0).setCellValue("target");
            h.createCell(1).setCellValue("parameter_name");
            h.createCell(2).setCellValue("op_code");
            h.createCell(3).setCellValue("product_code");

            Row r1 = s.createRow(1);
            r1.createCell(0).setCellValue(25.0);
            r1.createCell(1).setCellValue("BORE");
            r1.createCell(2).setCellValue("OP20");
            r1.createCell(3).setCellValue("  Valve-\u00D850  ");
        });

        DynamicValuesExcelParser.ParseResult res = parser.parse(bytes, "reordered.xlsx");
        assertTrue(res.fileValid());
        assertTrue(res.errors().isEmpty());
        assertEquals("Valve-\u00D850", res.rows().getFirst().productCode());
        assertEquals(new BigDecimal("25"), res.rows().getFirst().targetValue());
    }

    @Test
    void missingOrExtraColumnFailsFileValidation() throws Exception {
        byte[] missing = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            Row h = s.createRow(0);
            h.createCell(0).setCellValue("Product Code");
            h.createCell(1).setCellValue("Operation Code");
            h.createCell(2).setCellValue("Parameters Name");
        });
        assertEquals("IMPORT_MISSING_COLUMN", parser.parse(missing, "a.xlsx").fileErrorCode());

        byte[] extra = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            Row h = s.createRow(0);
            h.createCell(0).setCellValue("Product Code");
            h.createCell(1).setCellValue("Operation Code");
            h.createCell(2).setCellValue("Parameters Name");
            h.createCell(3).setCellValue("Target");
            h.createCell(4).setCellValue("SC Number");
        });
        assertEquals("IMPORT_UNKNOWN_COLUMN", parser.parse(extra, "a.xlsx").fileErrorCode());
    }

    @Test
    void emptyRowsSkippedAndOver1000RowsRejected() throws Exception {
        byte[] withBlanks = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            writeHeader(s);
            Row r1 = s.createRow(1);
            r1.createCell(0).setCellValue("P1");
            r1.createCell(1).setCellValue("OP1");
            r1.createCell(2).setCellValue("OD");
            r1.createCell(5).setCellValue(10);
            s.createRow(2);
            Row r3 = s.createRow(3);
            r3.createCell(0).setCellValue("P2");
            r3.createCell(1).setCellValue("OP1");
            r3.createCell(2).setCellValue("OD");
            r3.createCell(5).setCellValue(20);
        });
        DynamicValuesExcelParser.ParseResult blankRes = parser.parse(withBlanks, "blanks.xlsx");
        assertTrue(blankRes.fileValid());
        assertEquals(2, blankRes.totalDataRows());

        byte[] over1000 = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            writeHeader(s);
            for (int i = 1; i <= 1001; i++) {
                Row r = s.createRow(i);
                r.createCell(0).setCellValue("P-" + i);
                r.createCell(1).setCellValue("OP1");
                r.createCell(2).setCellValue("OD");
                r.createCell(5).setCellValue(10);
            }
        });
        assertEquals("IMPORT_ROW_LIMIT_EXCEEDED", parser.parse(over1000, "1001.xlsx").fileErrorCode());
    }

    @Test
    void formulasHiddenRowsMergedCellsAndRangeViolationsFailRows() throws Exception {
        byte[] bytes = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            writeHeader(s);

            Row r1 = s.createRow(1);
            r1.createCell(0).setCellValue("P1");
            r1.createCell(1).setCellValue("OP1");
            r1.createCell(2).setCellValue("OD");
            r1.createCell(5).setCellFormula("10+5");

            Row r2 = s.createRow(2);
            r2.setZeroHeight(true);
            r2.createCell(0).setCellValue("P2");
            r2.createCell(1).setCellValue("OP1");
            r2.createCell(2).setCellValue("OD");
            r2.createCell(5).setCellValue(10);

            Row r3 = s.createRow(3);
            r3.createCell(0).setCellValue("P3");
            r3.createCell(1).setCellValue("OP1");
            r3.createCell(2).setCellValue("OD");
            r3.createCell(5).setCellValue(10);
            s.addMergedRegion(new CellRangeAddress(3, 3, 1, 2));

            Row r4 = s.createRow(4);
            r4.createCell(0).setCellValue("P4");
            r4.createCell(1).setCellValue("OP1");
            r4.createCell(2).setCellValue("OD");
            r4.createCell(3).setCellValue(20);
            r4.createCell(4).setCellValue(10); // min > max
            r4.createCell(5).setCellValue(5);  // target < min

            Row r5 = s.createRow(5);
            r5.createCell(0).setCellValue("P5");
            r5.createCell(1).setCellValue("OP1");
            r5.createCell(2).setCellValue("OD");
            r5.createCell(3).setCellValue(10);
            r5.createCell(4).setCellValue(20);
            r5.createCell(5).setCellValue(25); // target > max
        });

        DynamicValuesExcelParser.ParseResult res = parser.parse(bytes, "bad.xlsx");
        assertTrue(res.fileValid());
        assertTrue(res.rows().get(0).errors().stream().anyMatch(e -> "DYNAMIC_FORMULA_NOT_ALLOWED".equals(e.code())));
        assertTrue(res.rows().get(1).errors().stream().anyMatch(e -> "DYNAMIC_HIDDEN_ROW".equals(e.code())));
        assertTrue(res.rows().get(2).errors().stream().anyMatch(e -> "DYNAMIC_MERGED_CELL".equals(e.code())));
        assertTrue(res.rows().get(3).errors().stream().anyMatch(e -> "DYNAMIC_MIN_GREATER_THAN_MAX".equals(e.code())));
        assertTrue(res.rows().get(3).errors().stream().anyMatch(e -> "DYNAMIC_TARGET_BELOW_MIN".equals(e.code())));
        assertTrue(res.rows().get(4).errors().stream().anyMatch(e -> "DYNAMIC_TARGET_ABOVE_MAX".equals(e.code())));
    }

    @Test
    void duplicateRowAndMultiSheetAndSecurityGuardsChecked() throws Exception {
        byte[] dup = buildWorkbook(wb -> {
            Sheet hidden = wb.createSheet("Hidden");
            writeHeader(hidden);
            wb.setSheetHidden(0, true);

            Sheet visible = wb.createSheet("Visible");
            writeHeader(visible);
            Row r1 = visible.createRow(1);
            r1.createCell(0).setCellValue("APG");
            r1.createCell(1).setCellValue("OP1");
            r1.createCell(2).setCellValue("OD");
            r1.createCell(5).setCellValue(10);

            Row r2 = visible.createRow(2);
            r2.createCell(0).setCellValue("apg ");
            r2.createCell(1).setCellValue("op1");
            r2.createCell(2).setCellValue("o d");
            r2.createCell(5).setCellValue(11);
        });
        DynamicValuesExcelParser.ParseResult dupRes = parser.parse(dup, "dup.xlsx");
        assertTrue(dupRes.fileValid());
        assertEquals("Visible", dupRes.sheetName());
        assertFalse(dupRes.rows().get(1).valid());
        assertTrue(dupRes.rows().get(1).errors().stream().anyMatch(e -> "DYNAMIC_DUPLICATE_ROW".equals(e.code())));

        byte[] valid = buildWorkbook(wb -> writeHeader(wb.createSheet("S")));
        assertEquals("IMPORT_MACRO_NOT_ALLOWED", parser.parse(valid, "bad.xlsm").fileErrorCode());
        assertEquals("IMPORT_INVALID_FILE_FORMAT", parser.parse("plain-text".getBytes(StandardCharsets.UTF_8), "fake.xlsx").fileErrorCode());
        assertEquals("IMPORT_MACRO_NOT_ALLOWED", parser.parse(zipWithEntry("xl/vbaProject.bin", new byte[]{1}), "renamed.xlsx").fileErrorCode());
        assertEquals("IMPORT_EXTERNAL_LINKS_NOT_ALLOWED", parser.parse(zipWithEntry("xl/externalLinks/externalLink1.xml", new byte[]{1}), "links.xlsx").fileErrorCode());
        assertEquals("IMPORT_FILE_TOO_LARGE", parser.parse(new byte[DynamicValuesExcelTemplate.MAX_FILE_SIZE_BYTES + 1], "big.xlsx").fileErrorCode());
        byte[] zeros = new byte[(int) DynamicValuesExcelTemplate.MAX_ZIP_ENTRY_SIZE_BYTES + 1024];
        assertEquals("IMPORT_ZIP_BOMB_DETECTED", parser.parse(zipWithEntry("xl/sharedStrings.xml", zeros), "bomb.xlsx").fileErrorCode());
    }

    @Test
    void zipInflateRatioEntryCountXxeNonXlsxHeaderFormulaAndNumericBoundsChecked() throws Exception {
        // 1. Non-.xlsx extensions (.xls, .csv) -> IMPORT_INVALID_FILE_FORMAT
        byte[] valid = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            writeHeader(s);
            Row r = s.createRow(1);
            r.createCell(0).setCellValue("P1");
            r.createCell(1).setCellValue("OP1");
            r.createCell(2).setCellValue("OD");
            r.createCell(5).setCellValue(10);
        });
        assertEquals("IMPORT_INVALID_FILE_FORMAT", parser.parse(valid, "values.xls").fileErrorCode());
        assertEquals("IMPORT_INVALID_FILE_FORMAT", parser.parse(valid, "values.csv").fileErrorCode());

        // 2. Formula in header -> IMPORT_FORMULA_IN_HEADER
        byte[] headerFormula = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            Row h = s.createRow(0);
            h.createCell(0).setCellFormula("\"Product Code\"");
            h.createCell(1).setCellValue("Operation Code");
            h.createCell(2).setCellValue("Parameters Name");
            h.createCell(5).setCellValue("Target");
        });
        assertEquals("IMPORT_FORMULA_IN_HEADER", parser.parse(headerFormula, "hformula.xlsx").fileErrorCode());

        // 3. ZipSecureFile inflate ratio guard (< 0.01) using a small ~300 KB repetitive XML entry inside valid .xlsx
        byte[] highRatioSheet = replaceZipEntry(valid, "xl/worksheets/sheet1.xml", oldBytes -> {
            String xml = new String(oldBytes, StandardCharsets.UTF_8);
            String pad = "<!-- " + " ".repeat(300_000) + " -->";
            return xml.replace("</worksheet>", pad + "</worksheet>").getBytes(StandardCharsets.UTF_8);
        });
        assertEquals("IMPORT_ZIP_BOMB_DETECTED", parser.parse(highRatioSheet, "ratio-bomb.xlsx").fileErrorCode());

        // 4. ZIP entry count limit (> MAX_ZIP_ENTRY_COUNT = 500)
        byte[] manyEntries = zipWithManyEntries(DynamicValuesExcelTemplate.MAX_ZIP_ENTRY_COUNT + 1);
        assertEquals("IMPORT_ZIP_BOMB_DETECTED", parser.parse(manyEntries, "many-entries.xlsx").fileErrorCode());

        // 5. XXE DOCTYPE / ENTITY injection in OOXML part -> IMPORT_XXE_NOT_ALLOWED
        byte[] xxeWorkbook = replaceZipEntry(valid, "xl/workbook.xml", oldBytes -> {
            String xml = new String(oldBytes, StandardCharsets.UTF_8);
            String doctype = "<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"http://127.0.0.1:1/xxe\">]>";
            int idx = xml.indexOf("?>");
            String injected = idx >= 0
                    ? xml.substring(0, idx + 2) + doctype + xml.substring(idx + 2)
                    : doctype + xml;
            return injected.getBytes(StandardCharsets.UTF_8);
        });
        assertEquals("IMPORT_XXE_NOT_ALLOWED", parser.parse(xxeWorkbook, "xxe.xlsx").fileErrorCode());

        // 6. NUMERIC(14,4) bounds: >10 integer digits and >4 scale fail; 10 int digits + 4 scale passes
        byte[] precisionBounds = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            writeHeader(s);

            Row ok = s.createRow(1);
            ok.createCell(0).setCellValue("P-OK");
            ok.createCell(1).setCellValue("OP1");
            ok.createCell(2).setCellValue("OD");
            ok.createCell(5).setCellValue("1234567890.1234");

            Row tooManyInt = s.createRow(2);
            tooManyInt.createCell(0).setCellValue("P-INT");
            tooManyInt.createCell(1).setCellValue("OP1");
            tooManyInt.createCell(2).setCellValue("OD");
            tooManyInt.createCell(5).setCellValue("12345678901"); // 11 integer digits

            Row tooManyScale = s.createRow(3);
            tooManyScale.createCell(0).setCellValue("P-SCALE");
            tooManyScale.createCell(1).setCellValue("OP1");
            tooManyScale.createCell(2).setCellValue("OD");
            tooManyScale.createCell(5).setCellValue("10.12345"); // 5 decimal places
        });
        DynamicValuesExcelParser.ParseResult precRes = parser.parse(precisionBounds, "precision.xlsx");
        assertTrue(precRes.fileValid());
        assertTrue(precRes.rows().get(0).valid());
        assertEquals(new BigDecimal("1234567890.1234"), precRes.rows().get(0).targetValue());
        assertTrue(precRes.rows().get(1).errors().stream().anyMatch(e -> "DYNAMIC_PRECISION_EXCEEDED".equals(e.code())));
        assertTrue(precRes.rows().get(2).errors().stream().anyMatch(e -> "DYNAMIC_PRECISION_EXCEEDED".equals(e.code())));
    }

    private static void writeHeader(Sheet s) {
        Row h = s.createRow(0);
        h.createCell(0).setCellValue("Product Code");
        h.createCell(1).setCellValue("Operation Code");
        h.createCell(2).setCellValue("Parameters Name");
        h.createCell(3).setCellValue("Min");
        h.createCell(4).setCellValue("Max");
        h.createCell(5).setCellValue("Target");
    }

    private static byte[] buildWorkbook(java.util.function.Consumer<XSSFWorkbook> writer) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            writer.accept(wb);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] zipWithEntry(String entryName, byte[] content) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(out)) {
            for (String req : new String[]{"[Content_Types].xml", "xl/workbook.xml"}) {
                zos.putNextEntry(new ZipEntry(req));
                zos.write("<xml/>".getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(content);
            zos.closeEntry();
            zos.finish();
            return out.toByteArray();
        }
    }

    private static byte[] zipWithManyEntries(int count) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write("<xml/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("xl/workbook.xml"));
            zos.write("<xml/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            for (int i = 2; i < count; i++) {
                zos.putNextEntry(new ZipEntry("xl/extra/e-" + i + ".txt"));
                zos.write('a');
                zos.closeEntry();
            }
            zos.finish();
            return out.toByteArray();
        }
    }

    private static byte[] replaceZipEntry(
            byte[] zipBytes, String targetEntry, java.util.function.UnaryOperator<byte[]> transform)
            throws IOException {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes));
             ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(out)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                byte[] data = zis.readAllBytes();
                if (targetEntry.equals(entry.getName())) {
                    data = transform.apply(data);
                }
                zos.putNextEntry(new ZipEntry(entry.getName()));
                zos.write(data);
                zos.closeEntry();
            }
            zos.finish();
            return out.toByteArray();
        }
    }
}
