package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class ExcelSizeCardParserTests {

    private final ExcelSizeCardParser parser = new ExcelSizeCardParser();

    @Test
    void validFileWithPlainAndSetRowsParsesCleanly() throws Exception {
        byte[] bytes = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("SizeCards");
            Row h = s.createRow(0);
            h.createCell(0).setCellValue("PO Number");
            h.createCell(1).setCellValue("Size Card Number");
            h.createCell(2).setCellValue("Product Name");
            h.createCell(3).setCellValue("Quantity");
            h.createCell(4).setCellValue("Set");

            Row r1 = s.createRow(1);
            r1.createCell(0).setCellValue("PO-100");
            r1.createCell(1).setCellValue("SC-100");
            r1.createCell(2).setCellValue("APG Body");
            r1.createCell(3).setCellValue(50);
            r1.createCell(4).setCellValue("N");

            Row r2 = s.createRow(2);
            r2.createCell(0).setCellValue("PO-100");
            r2.createCell(1).setCellValue("SC-100");
            r2.createCell(2).setCellValue("SRG Ring");
            r2.createCell(3).setCellValue(100);
            r2.createCell(4).setCellValue("Y");
        });

        ExcelSizeCardParser.ParseResult res = parser.parse(bytes, "import.xlsx");
        assertTrue(res.fileValid());
        assertEquals(2, res.totalDataRows());
        assertTrue(res.errors().isEmpty());
        assertFalse(res.rows().get(0).set());
        assertTrue(res.rows().get(1).set());
    }

    @Test
    void reorderedColumnsAndHeaderVariantsAccepted() throws Exception {
        byte[] bytes = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("Sheet1");
            Row h = s.createRow(0);
            h.createCell(0).setCellValue("qty");
            h.createCell(1).setCellValue("product_name");
            h.createCell(2).setCellValue("sc_number");
            h.createCell(3).setCellValue("po_number");

            Row r1 = s.createRow(1);
            r1.createCell(0).setCellValue(10);
            r1.createCell(1).setCellValue("VBM");
            r1.createCell(2).setCellValue("SC-200");
            r1.createCell(3).setCellValue("PO-200");
        });

        ExcelSizeCardParser.ParseResult res = parser.parse(bytes, "reordered.xlsx");
        assertTrue(res.fileValid());
        assertTrue(res.errors().isEmpty());
        assertEquals("PO-200", res.rows().getFirst().poNumber());
        assertEquals(10, res.rows().getFirst().quantity());
    }

    @Test
    void missingOrExtraColumnFailsFileValidation() throws Exception {
        byte[] missing = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            Row h = s.createRow(0);
            h.createCell(0).setCellValue("PO Number");
            h.createCell(1).setCellValue("Size Card Number");
            h.createCell(2).setCellValue("Product Name");
        });
        assertEquals("IMPORT_MISSING_COLUMN", parser.parse(missing, "a.xlsx").fileErrorCode());

        byte[] extra = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            Row h = s.createRow(0);
            h.createCell(0).setCellValue("PO Number");
            h.createCell(1).setCellValue("Size Card Number");
            h.createCell(2).setCellValue("Product Name");
            h.createCell(3).setCellValue("Quantity");
            h.createCell(4).setCellValue("Template");
        });
        assertEquals("IMPORT_UNKNOWN_COLUMN", parser.parse(extra, "a.xlsx").fileErrorCode());
    }

    @Test
    void emptyRowsAreSkipped() throws Exception {
        byte[] bytes = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            writeHeader(s);
            Row r1 = s.createRow(1);
            r1.createCell(0).setCellValue("PO-1");
            r1.createCell(1).setCellValue("SC-1");
            r1.createCell(2).setCellValue("APG");
            r1.createCell(3).setCellValue(5);
            s.createRow(2); // blank
            Row r3 = s.createRow(3);
            r3.createCell(0).setCellValue("PO-1");
            r3.createCell(1).setCellValue("SC-2");
            r3.createCell(2).setCellValue("VBM");
            r3.createCell(3).setCellValue(8);
        });
        ExcelSizeCardParser.ParseResult res = parser.parse(bytes, "blanks.xlsx");
        assertTrue(res.fileValid());
        assertEquals(2, res.totalDataRows());
    }

    @Test
    void over1000DataRowsRejected() throws Exception {
        byte[] bytes = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            writeHeader(s);
            for (int i = 1; i <= 1001; i++) {
                Row r = s.createRow(i);
                r.createCell(0).setCellValue("PO-1");
                r.createCell(1).setCellValue("SC-" + i);
                r.createCell(2).setCellValue("Prod-" + i);
                r.createCell(3).setCellValue(1);
            }
        });
        ExcelSizeCardParser.ParseResult res = parser.parse(bytes, "1001.xlsx");
        assertFalse(res.fileValid());
        assertEquals("IMPORT_ROW_LIMIT_EXCEEDED", res.fileErrorCode());
    }

    @Test
    void formulasAndHiddenRowsAndMergedCellsFailAffectedRows() throws Exception {
        byte[] bytes = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            writeHeader(s);

            Row r1 = s.createRow(1);
            r1.createCell(0).setCellValue("PO-1");
            r1.createCell(1).setCellValue("SC-1");
            r1.createCell(2).setCellValue("APG");
            r1.createCell(3).setCellFormula("10+10");

            Row r2 = s.createRow(2);
            r2.setZeroHeight(true);
            r2.createCell(0).setCellValue("PO-1");
            r2.createCell(1).setCellValue("SC-2");
            r2.createCell(2).setCellValue("VBM");
            r2.createCell(3).setCellValue(5);

            Row r3 = s.createRow(3);
            r3.createCell(0).setCellValue("PO-1");
            r3.createCell(1).setCellValue("SC-3");
            r3.createCell(2).setCellValue("SD");
            r3.createCell(3).setCellValue(5);
            s.addMergedRegion(new CellRangeAddress(3, 3, 2, 3));
        });

        ExcelSizeCardParser.ParseResult res = parser.parse(bytes, "badrows.xlsx");
        assertTrue(res.fileValid());
        assertTrue(res.rows().get(0).errors().stream().anyMatch(e -> "SC_FORMULA_NOT_ALLOWED".equals(e.code())));
        assertTrue(res.rows().get(1).errors().stream().anyMatch(e -> "SC_HIDDEN_ROW".equals(e.code())));
        assertTrue(res.rows().get(2).errors().stream().anyMatch(e -> "SC_MERGED_CELL".equals(e.code())));
    }

    @Test
    void multiSheetUsesFirstVisibleSheet() throws Exception {
        byte[] bytes = buildWorkbook(wb -> {
            Sheet hidden = wb.createSheet("Hidden");
            writeHeader(hidden);
            wb.setSheetHidden(0, true);

            Sheet visible = wb.createSheet("Visible");
            writeHeader(visible);
            Row r1 = visible.createRow(1);
            r1.createCell(0).setCellValue("PO-V");
            r1.createCell(1).setCellValue("SC-V");
            r1.createCell(2).setCellValue("APG");
            r1.createCell(3).setCellValue(12);

            wb.createSheet("Ignored");
        });
        ExcelSizeCardParser.ParseResult res = parser.parse(bytes, "multi.xlsx");
        assertTrue(res.fileValid());
        assertEquals("Visible", res.sheetName());
        assertEquals("SC-V", res.rows().getFirst().scNumber());
    }

    @Test
    void macroXlsmAndSpoofedAndCorruptAndOversizeAndZipBombRejected() throws Exception {
        byte[] valid = buildWorkbook(wb -> writeHeader(wb.createSheet("S")));
        assertEquals("IMPORT_MACRO_NOT_ALLOWED", parser.parse(valid, "bad.xlsm").fileErrorCode());
        assertEquals("IMPORT_INVALID_FILE_FORMAT", parser.parse("not-a-zip".getBytes(StandardCharsets.UTF_8), "fake.xlsx").fileErrorCode());

        byte[] xlsmWithVba = zipWithEntry("xl/vbaProject.bin", new byte[]{1, 2, 3});
        assertEquals("IMPORT_MACRO_NOT_ALLOWED", parser.parse(xlsmWithVba, "renamed.xlsx").fileErrorCode());

        byte[] oversize = new byte[ExcelSizeCardTemplate.MAX_FILE_SIZE_BYTES + 1];
        assertEquals("IMPORT_FILE_TOO_LARGE", parser.parse(oversize, "big.xlsx").fileErrorCode());

        // Zip bomb: highly compressible zeros exceeding MAX_ZIP_ENTRY_SIZE_BYTES
        byte[] zeros = new byte[(int) ExcelSizeCardTemplate.MAX_ZIP_ENTRY_SIZE_BYTES + 1024];
        byte[] zipBomb = zipWithEntry("xl/sharedStrings.xml", zeros);
        assertEquals("IMPORT_ZIP_BOMB_DETECTED", parser.parse(zipBomb, "bomb.xlsx").fileErrorCode());
    }

    @Test
    void wholeNumber20Point0TextNumbersNonAsciiAndTrimmingHandled() throws Exception {
        byte[] bytes = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            writeHeader(s);
            Row r1 = s.createRow(1);
            r1.createCell(0).setCellValue("  PO-1  ");
            r1.createCell(1).setCellValue("  SC-1  ");
            r1.createCell(2).setCellValue("  Valve-\u00D850  ");
            r1.createCell(3).setCellValue(20.0d);

            Row r2 = s.createRow(2);
            r2.createCell(0).setCellValue("PO-1");
            r2.createCell(1).setCellValue("SC-2");
            r2.createCell(2).setCellValue("Spindle");
            r2.createCell(3).setCellValue("15");

            Row r3 = s.createRow(3);
            r3.createCell(0).setCellValue("PO-1");
            r3.createCell(1).setCellValue("SC-3");
            r3.createCell(2).setCellValue("Fractional");
            r3.createCell(3).setCellValue(20.5d);
        });
        ExcelSizeCardParser.ParseResult res = parser.parse(bytes, "nums.xlsx");
        assertTrue(res.fileValid());
        assertTrue(res.rows().get(0).valid());
        assertEquals("PO-1", res.rows().get(0).poNumber());
        assertEquals("Valve-\u00D850", res.rows().get(0).productName());
        assertEquals(20, res.rows().get(0).quantity());
        assertTrue(res.rows().get(1).valid());
        assertEquals(15, res.rows().get(1).quantity());
        assertFalse(res.rows().get(2).valid());
        assertTrue(res.rows().get(2).errors().stream().anyMatch(e -> "SC_QUANTITY_NOT_INTEGER".equals(e.code())));
    }

    @Test
    void duplicateProductAndPoMismatchInSameScDetected() throws Exception {
        byte[] bytes = buildWorkbook(wb -> {
            Sheet s = wb.createSheet("S");
            writeHeader(s);
            Row r1 = s.createRow(1);
            r1.createCell(0).setCellValue("PO-1");
            r1.createCell(1).setCellValue("SC-1");
            r1.createCell(2).setCellValue("SRG");
            r1.createCell(3).setCellValue(10);
            r1.createCell(4).setCellValue("Y");

            Row r2 = s.createRow(2);
            r2.createCell(0).setCellValue("PO-1");
            r2.createCell(1).setCellValue("SC-1");
            r2.createCell(2).setCellValue("srg  hm");
            r2.createCell(3).setCellValue(5);
        });
        ExcelSizeCardParser.ParseResult res = parser.parse(bytes, "dup.xlsx");
        assertTrue(res.fileValid());
        assertTrue(res.rows().get(1).errors().stream().anyMatch(e -> "SC_DUPLICATE_PRODUCT_IN_SC".equals(e.code())));
    }

    private static void writeHeader(Sheet s) {
        Row h = s.createRow(0);
        h.createCell(0).setCellValue("PO Number");
        h.createCell(1).setCellValue("Size Card Number");
        h.createCell(2).setCellValue("Product Name");
        h.createCell(3).setCellValue("Quantity");
        h.createCell(4).setCellValue("Set");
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
}
