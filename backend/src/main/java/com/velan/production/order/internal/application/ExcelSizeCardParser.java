package com.velan.production.order.internal.application;

import com.velan.production.order.internal.domain.IntakeConstraints;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/**
 * Pure stateless Excel parser and validator for Size Card intake (.xlsx only, 2 MB, 1,000 rows).
 * Never evaluates formulas, never persists to DB, and enforces ZipSecureFile / OOXML security guards.
 */
@Component
public class ExcelSizeCardParser {

    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x1F\\x7F]");
    private static final int MAX_ID_LENGTH = 64;
    private static final int MAX_PRODUCT_NAME_LENGTH = 150;

    static {
        ZipSecureFile.setMinInflateRatio(ExcelSizeCardTemplate.MIN_INFLATE_RATIO);
        ZipSecureFile.setMaxEntrySize(ExcelSizeCardTemplate.MAX_ZIP_ENTRY_SIZE_BYTES);
        ZipSecureFile.setMaxTextSize(ExcelSizeCardTemplate.MAX_TEXT_SIZE_BYTES);
    }

    private final SetProductSplitter setProductSplitter;

    public ExcelSizeCardParser(SetProductSplitter setProductSplitter) {
        this.setProductSplitter = setProductSplitter;
    }

    public ExcelSizeCardParser() {
        this(new SetProductSplitter());
    }

    public record CellError(int rowNumber, String column, String code, String message) {
    }

    public record ParsedRow(
            int rowNumber,
            String poNumber,
            String scNumber,
            String productName,
            Integer quantity,
            boolean set,
            List<CellError> errors) {

        public boolean valid() {
            return errors == null || errors.isEmpty();
        }
    }

    public record ParseResult(
            boolean fileValid,
            String fileErrorCode,
            String fileErrorMessage,
            String sheetName,
            int totalDataRows,
            List<ParsedRow> rows,
            List<CellError> errors) {

        public static ParseResult fileError(String code, String message) {
            return new ParseResult(false, code, message, null, 0, List.of(), List.of());
        }
    }

    public ParseResult parse(byte[] bytes, String originalFilename) {
        if (bytes == null || bytes.length == 0) {
            return ParseResult.fileError("IMPORT_EMPTY_FILE", "Uploaded file is empty");
        }
        if (bytes.length > ExcelSizeCardTemplate.MAX_FILE_SIZE_BYTES) {
            return ParseResult.fileError(
                    "IMPORT_FILE_TOO_LARGE",
                    "Uploaded file exceeds maximum allowed size of 2 MB");
        }
        if (originalFilename != null && !originalFilename.isBlank()) {
            String lowerName = originalFilename.trim().toLowerCase(Locale.ROOT);
            if (lowerName.endsWith(".xlsm")) {
                return ParseResult.fileError(
                        "IMPORT_MACRO_NOT_ALLOWED",
                        "Macro-enabled workbooks (.xlsm) are not allowed");
            }
            if (!lowerName.endsWith(ExcelSizeCardTemplate.ALLOWED_EXTENSION)) {
                return ParseResult.fileError(
                        "IMPORT_INVALID_FILE_FORMAT",
                        "Only .xlsx Excel files are supported");
            }
        }
        if (!hasZipMagicBytes(bytes)) {
            return ParseResult.fileError(
                    "IMPORT_INVALID_FILE_FORMAT",
                    "File is not a valid .xlsx OOXML archive");
        }

        ParseResult zipCheck = inspectZipStructure(bytes);
        if (zipCheck != null) {
            return zipCheck;
        }

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = findFirstVisibleSheet(workbook);
            if (sheet == null) {
                return ParseResult.fileError(
                        "IMPORT_NO_VISIBLE_SHEET",
                        "Workbook contains no visible sheets");
            }

            Row headerRow = sheet.getRow(0);
            if (headerRow == null) {
                return ParseResult.fileError(
                        "IMPORT_MISSING_HEADER",
                        "Header row (row 1) is missing");
            }

            Map<ExcelSizeCardTemplate.Column, Integer> colIndex = new EnumMap<>(ExcelSizeCardTemplate.Column.class);
            short lastCell = headerRow.getLastCellNum();
            for (int c = 0; c < lastCell; c++) {
                Cell cell = headerRow.getCell(c);
                if (cell == null || cell.getCellType() == CellType.BLANK) {
                    continue;
                }
                if (cell.getCellType() == CellType.FORMULA) {
                    return ParseResult.fileError(
                            "IMPORT_FORMULA_IN_HEADER",
                            "Header row must not contain formulas");
                }
                String rawHeader = readCellAsTrimmedString(cell);
                if (rawHeader == null || rawHeader.isEmpty()) {
                    continue;
                }
                ExcelSizeCardTemplate.Column matched = ExcelSizeCardTemplate.matchHeader(rawHeader);
                if (matched == null) {
                    return ParseResult.fileError(
                            "IMPORT_UNKNOWN_COLUMN",
                            "Unknown column in header: " + rawHeader);
                }
                if (colIndex.containsKey(matched)) {
                    return ParseResult.fileError(
                            "IMPORT_DUPLICATE_COLUMN",
                            "Duplicate column in header: " + matched.header());
                }
                colIndex.put(matched, c);
            }

            for (ExcelSizeCardTemplate.Column col : ExcelSizeCardTemplate.Column.values()) {
                if (col.required() && !colIndex.containsKey(col)) {
                    return ParseResult.fileError(
                            "IMPORT_MISSING_COLUMN",
                            "Missing required column: " + col.header());
                }
            }

            Set<Integer> mappedColumns = new HashSet<>(colIndex.values());
            List<CellRangeAddress> mergedRegions = sheet.getMergedRegions();

            List<ParsedRow> parsedRows = new ArrayList<>();
            int lastRowNum = sheet.getLastRowNum();
            for (int r = 1; r <= lastRowNum; r++) {
                Row row = sheet.getRow(r);
                if (row == null || isRowBlank(row, mappedColumns)) {
                    continue;
                }
                if (parsedRows.size() >= ExcelSizeCardTemplate.MAX_DATA_ROWS) {
                    return ParseResult.fileError(
                            "IMPORT_ROW_LIMIT_EXCEEDED",
                            "File exceeds maximum of " + ExcelSizeCardTemplate.MAX_DATA_ROWS + " data rows");
                }
                parsedRows.add(parseDataRow(r + 1, row, colIndex, mergedRegions));
            }

            if (parsedRows.isEmpty()) {
                return ParseResult.fileError(
                        "IMPORT_NO_DATA_ROWS",
                        "Workbook contains no data rows");
            }

            validateCrossRowSizeCardRules(parsedRows);

            List<CellError> allErrors = parsedRows.stream()
                    .flatMap(pr -> pr.errors().stream())
                    .toList();

            return new ParseResult(true, null, null, sheet.getSheetName(), parsedRows.size(), parsedRows, allErrors);
        } catch (Exception ex) {
            String msg = ex.getMessage() != null ? ex.getMessage() : "Corrupt or unreadable .xlsx file";
            if (msg.toLowerCase(Locale.ROOT).contains("zip bomb")) {
                return ParseResult.fileError("IMPORT_ZIP_BOMB_DETECTED", "File rejected by decompression ratio guard");
            }
            return ParseResult.fileError("IMPORT_CORRUPT_FILE", "Invalid or corrupted .xlsx file: " + msg);
        }
    }

    private ParsedRow parseDataRow(
            int oneBasedRowNum,
            Row row,
            Map<ExcelSizeCardTemplate.Column, Integer> colIndex,
            List<CellRangeAddress> mergedRegions) {

        List<CellError> errors = new ArrayList<>();
        if (row.getZeroHeight()) {
            errors.add(new CellError(oneBasedRowNum, null, "SC_HIDDEN_ROW", "Hidden rows are not allowed"));
        }

        int zeroBasedRow = oneBasedRowNum - 1;
        for (Map.Entry<ExcelSizeCardTemplate.Column, Integer> entry : colIndex.entrySet()) {
            int colIdx = entry.getValue();
            if (isCellMerged(zeroBasedRow, colIdx, mergedRegions)) {
                errors.add(new CellError(
                        oneBasedRowNum,
                        entry.getKey().header(),
                        "SC_MERGED_CELL",
                        "Merged cells are not allowed"));
            }
        }

        String poNumber = readTextField(oneBasedRowNum, row, colIndex.get(ExcelSizeCardTemplate.Column.PO_NUMBER),
                ExcelSizeCardTemplate.COL_PO_NUMBER, true, MAX_ID_LENGTH, errors);
        String scNumber = readTextField(oneBasedRowNum, row, colIndex.get(ExcelSizeCardTemplate.Column.SC_NUMBER),
                ExcelSizeCardTemplate.COL_SC_NUMBER, true, MAX_ID_LENGTH, errors);
        String productName = readTextField(oneBasedRowNum, row, colIndex.get(ExcelSizeCardTemplate.Column.PRODUCT_NAME),
                ExcelSizeCardTemplate.COL_PRODUCT_NAME, true, MAX_PRODUCT_NAME_LENGTH, errors);

        boolean setFlag = readSetFlag(oneBasedRowNum, row, colIndex.get(ExcelSizeCardTemplate.Column.SET), errors);
        Integer quantity = readWholeInteger(oneBasedRowNum, row, colIndex.get(ExcelSizeCardTemplate.Column.QUANTITY), errors);

        if (productName != null && quantity != null) {
            try {
                setProductSplitter.splitSingle(productName, quantity, setFlag);
            } catch (RuntimeException ex) {
                errors.add(new CellError(
                        oneBasedRowNum,
                        ExcelSizeCardTemplate.COL_QUANTITY,
                        "SC_SET_OR_QTY_RULE",
                        ex.getMessage()));
            }
        }

        return new ParsedRow(oneBasedRowNum, poNumber, scNumber, productName, quantity, setFlag, List.copyOf(errors));
    }

    private void validateCrossRowSizeCardRules(List<ParsedRow> parsedRows) {
        Map<String, List<Integer>> indicesBySc = new LinkedHashMap<>();
        for (int i = 0; i < parsedRows.size(); i++) {
            ParsedRow row = parsedRows.get(i);
            if (row.scNumber() == null || row.scNumber().isBlank()) {
                continue;
            }
            String scKey = row.scNumber().trim().toLowerCase(Locale.ROOT);
            indicesBySc.computeIfAbsent(scKey, k -> new ArrayList<>()).add(i);
        }

        for (List<Integer> rowIndices : indicesBySc.values()) {
            Set<String> poNumbers = new HashSet<>();
            for (int idx : rowIndices) {
                String po = parsedRows.get(idx).poNumber();
                if (po != null && !po.isBlank()) {
                    poNumbers.add(po.trim().toLowerCase(Locale.ROOT));
                }
            }
            if (poNumbers.size() > 1) {
                for (int idx : rowIndices) {
                    addRowError(parsedRows, idx, ExcelSizeCardTemplate.COL_PO_NUMBER,
                            "SC_PO_MISMATCH_IN_SC",
                            "Size Card number appears with conflicting PO numbers in this file");
                }
            }

            Map<String, Integer> seenProducts = new HashMap<>();
            int resultingProductCount = 0;
            for (int idx : rowIndices) {
                ParsedRow row = parsedRows.get(idx);
                if (!row.valid() || row.productName() == null || row.quantity() == null) {
                    continue;
                }
                List<SetProductSplitter.SplitProduct> splits = setProductSplitter.splitSingle(
                        row.productName(), row.quantity(), row.set());
                resultingProductCount += splits.size();
                for (SetProductSplitter.SplitProduct sp : splits) {
                    String norm = ProductNameNormalizer.normalize(sp.productName());
                    Integer prevIdx = seenProducts.putIfAbsent(norm, idx);
                    if (prevIdx != null) {
                        addRowError(parsedRows, idx, ExcelSizeCardTemplate.COL_PRODUCT_NAME,
                                "SC_DUPLICATE_PRODUCT_IN_SC",
                                "Duplicate product in Size Card: " + sp.productName());
                    }
                }
            }

            if (resultingProductCount > IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD) {
                for (int idx : rowIndices) {
                    addRowError(parsedRows, idx, ExcelSizeCardTemplate.COL_PRODUCT_NAME,
                            "SC_PRODUCT_CAP_EXCEEDED",
                            "Size Card exceeds maximum of " + IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD + " products");
                }
            }
        }
    }

    private static void addRowError(
            List<ParsedRow> parsedRows, int idx, String column, String code, String message) {
        ParsedRow existing = parsedRows.get(idx);
        List<CellError> updated = new ArrayList<>(existing.errors());
        updated.add(new CellError(existing.rowNumber(), column, code, message));
        parsedRows.set(idx, new ParsedRow(
                existing.rowNumber(),
                existing.poNumber(),
                existing.scNumber(),
                existing.productName(),
                existing.quantity(),
                existing.set(),
                List.copyOf(updated)));
    }

    private static String readTextField(
            int rowNum,
            Row row,
            Integer colIdx,
            String colName,
            boolean required,
            int maxLen,
            List<CellError> errors) {
        if (colIdx == null) {
            return null;
        }
        Cell cell = row.getCell(colIdx);
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            if (required) {
                errors.add(new CellError(rowNum, colName, "SC_REQUIRED_FIELD", colName + " is required"));
            }
            return null;
        }
        if (cell.getCellType() == CellType.FORMULA) {
            errors.add(new CellError(rowNum, colName, "SC_FORMULA_NOT_ALLOWED",
                    "Formulas are not allowed in " + colName));
            return null;
        }
        String val = readCellAsTrimmedString(cell);
        if (val == null || val.isEmpty()) {
            if (required) {
                errors.add(new CellError(rowNum, colName, "SC_REQUIRED_FIELD", colName + " is required"));
            }
            return null;
        }
        if (CONTROL_CHARS.matcher(val).find()) {
            errors.add(new CellError(rowNum, colName, "SC_INVALID_CHARACTERS",
                    colName + " contains invalid control characters"));
            return null;
        }
        if (val.length() > maxLen) {
            errors.add(new CellError(rowNum, colName, "SC_MAX_LENGTH_EXCEEDED",
                    colName + " must be at most " + maxLen + " characters"));
            return null;
        }
        return val;
    }

    private static boolean readSetFlag(int rowNum, Row row, Integer colIdx, List<CellError> errors) {
        if (colIdx == null) {
            return false;
        }
        Cell cell = row.getCell(colIdx);
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            return false;
        }
        if (cell.getCellType() == CellType.FORMULA) {
            errors.add(new CellError(rowNum, ExcelSizeCardTemplate.COL_SET, "SC_FORMULA_NOT_ALLOWED",
                    "Formulas are not allowed in Set"));
            return false;
        }
        String val = readCellAsTrimmedString(cell);
        if (val == null || val.isEmpty()) {
            return false;
        }
        String upper = val.toUpperCase(Locale.ROOT);
        if ("Y".equals(upper) || "YES".equals(upper)) {
            return true;
        }
        if ("N".equals(upper) || "NO".equals(upper)) {
            return false;
        }
        errors.add(new CellError(rowNum, ExcelSizeCardTemplate.COL_SET, "SC_SET_FLAG_INVALID",
                "Set must be Y, N, or blank (got '" + val + "')"));
        return false;
    }

    private static Integer readWholeInteger(int rowNum, Row row, Integer colIdx, List<CellError> errors) {
        if (colIdx == null) {
            return null;
        }
        Cell cell = row.getCell(colIdx);
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            errors.add(new CellError(rowNum, ExcelSizeCardTemplate.COL_QUANTITY, "SC_REQUIRED_FIELD",
                    "Quantity is required"));
            return null;
        }
        if (cell.getCellType() == CellType.FORMULA) {
            errors.add(new CellError(rowNum, ExcelSizeCardTemplate.COL_QUANTITY, "SC_FORMULA_NOT_ALLOWED",
                    "Formulas are not allowed in Quantity"));
            return null;
        }
        BigDecimal bd;
        try {
            if (cell.getCellType() == CellType.NUMERIC) {
                bd = BigDecimal.valueOf(cell.getNumericCellValue());
            } else if (cell.getCellType() == CellType.STRING) {
                String raw = cell.getStringCellValue() == null ? "" : cell.getStringCellValue().trim();
                if (raw.isEmpty()) {
                    errors.add(new CellError(rowNum, ExcelSizeCardTemplate.COL_QUANTITY, "SC_REQUIRED_FIELD",
                            "Quantity is required"));
                    return null;
                }
                bd = new BigDecimal(raw);
            } else {
                errors.add(new CellError(rowNum, ExcelSizeCardTemplate.COL_QUANTITY, "SC_QUANTITY_INVALID",
                        "Quantity must be a whole number"));
                return null;
            }
        } catch (NumberFormatException ex) {
            errors.add(new CellError(rowNum, ExcelSizeCardTemplate.COL_QUANTITY, "SC_QUANTITY_INVALID",
                    "Quantity must be a whole number"));
            return null;
        }

        BigDecimal normalized = bd.stripTrailingZeros();
        if (normalized.scale() > 0) {
            errors.add(new CellError(rowNum, ExcelSizeCardTemplate.COL_QUANTITY, "SC_QUANTITY_NOT_INTEGER",
                    "Quantity must be a whole number (got " + normalized.toPlainString() + ")"));
            return null;
        }
        try {
            return normalized.intValueExact();
        } catch (ArithmeticException ex) {
            errors.add(new CellError(rowNum, ExcelSizeCardTemplate.COL_QUANTITY, "SC_QUANTITY_OUT_OF_RANGE",
                    "Quantity is out of valid range"));
            return null;
        }
    }

    private static String readCellAsTrimmedString(Cell cell) {
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue() == null ? null : cell.getStringCellValue().trim();
            case NUMERIC -> {
                BigDecimal bd = BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros();
                yield bd.scale() <= 0 ? bd.toBigInteger().toString() : bd.toPlainString();
            }
            case BOOLEAN -> Boolean.toString(cell.getBooleanCellValue());
            case BLANK -> null;
            default -> null;
        };
    }

    private static boolean isRowBlank(Row row, Set<Integer> mappedColumns) {
        for (int colIdx : mappedColumns) {
            Cell cell = row.getCell(colIdx);
            if (cell == null || cell.getCellType() == CellType.BLANK) {
                continue;
            }
            if (cell.getCellType() == CellType.FORMULA) {
                return false;
            }
            String s = readCellAsTrimmedString(cell);
            if (s != null && !s.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static boolean isCellMerged(int rowIdx, int colIdx, List<CellRangeAddress> mergedRegions) {
        for (CellRangeAddress range : mergedRegions) {
            if (range.isInRange(rowIdx, colIdx)) {
                return true;
            }
        }
        return false;
    }

    private static Sheet findFirstVisibleSheet(XSSFWorkbook workbook) {
        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            if (!workbook.isSheetHidden(i) && !workbook.isSheetVeryHidden(i)) {
                return workbook.getSheetAt(i);
            }
        }
        return null;
    }

    private static boolean hasZipMagicBytes(byte[] bytes) {
        return bytes.length >= 4
                && bytes[0] == 0x50
                && bytes[1] == 0x4B
                && bytes[2] == 0x03
                && bytes[3] == 0x04;
    }

    private static ParseResult inspectZipStructure(byte[] bytes) {
        boolean hasContentTypes = false;
        boolean hasWorkbook = false;
        int entryCount = 0;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            byte[] buf = new byte[4096];
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > ExcelSizeCardTemplate.MAX_ZIP_ENTRY_COUNT) {
                    return ParseResult.fileError("IMPORT_ZIP_BOMB_DETECTED",
                            "Archive exceeds maximum allowed ZIP entry count");
                }
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (name.equals("xl/vbaproject.bin") || name.endsWith("/vbaproject.bin")) {
                    return ParseResult.fileError("IMPORT_MACRO_NOT_ALLOWED",
                            "Macros (vbaProject.bin) are not allowed");
                }
                if (name.startsWith("xl/externallinks/")) {
                    return ParseResult.fileError("IMPORT_EXTERNAL_LINKS_NOT_ALLOWED",
                            "External workbook links are not allowed");
                }
                if (name.equals("[content_types].xml")) {
                    hasContentTypes = true;
                } else if (name.equals("xl/workbook.xml")) {
                    hasWorkbook = true;
                }
                long entryBytes = 0;
                int read;
                while ((read = zis.read(buf)) > 0) {
                    entryBytes += read;
                    if (entryBytes > ExcelSizeCardTemplate.MAX_ZIP_ENTRY_SIZE_BYTES) {
                        return ParseResult.fileError("IMPORT_ZIP_BOMB_DETECTED",
                                "Archive entry exceeds maximum uncompressed size limit");
                    }
                }
            }
        } catch (IOException ex) {
            return ParseResult.fileError("IMPORT_CORRUPT_FILE", "Invalid ZIP/OOXML structure");
        }

        if (!hasContentTypes || !hasWorkbook) {
            return ParseResult.fileError("IMPORT_INVALID_FILE_FORMAT",
                    "File is not a valid .xlsx workbook");
        }
        return null;
    }
}
