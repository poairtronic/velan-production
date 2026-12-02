package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class CsvFormulaSanitizerTests {

    @Test
    void neutralizesAllSpreadsheetFormulaTriggersAndEscapesCsv() {
        assertEquals("'=CMD()", CsvFormulaSanitizer.encodeCell("=CMD()"));
        assertEquals("'+1+2", CsvFormulaSanitizer.encodeCell("+1+2"));
        assertEquals("'-SUM(A1)", CsvFormulaSanitizer.encodeCell("-SUM(A1)"));
        assertEquals("'@SUM(A1)", CsvFormulaSanitizer.encodeCell("@SUM(A1)"));
        assertEquals("'\t=1", CsvFormulaSanitizer.encodeCell("\t=1"));
        assertEquals("\"'\r\"", CsvFormulaSanitizer.encodeCell("\r"));
        assertEquals("'  =1+1", CsvFormulaSanitizer.encodeCell("  =1+1"));
        assertEquals("\"value, with \"\"quotes\"\"\"", CsvFormulaSanitizer.encodeCell("value, with \"quotes\""));
        assertEquals("", CsvFormulaSanitizer.encodeCell(null));
        assertEquals("a,b,'=c\r\n", CsvFormulaSanitizer.formatRow(List.of("a", "b", "=c")));
    }
}
