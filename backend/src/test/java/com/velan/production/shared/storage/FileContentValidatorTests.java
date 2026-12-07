package com.velan.production.shared.storage;

import com.velan.production.shared.error.ValidationException;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FileContentValidatorTests {

    private static final long TWENTY_MB = 20L * 1024 * 1024;
    private static final byte[] PDF_BYTES = "%PDF-1.7\n...".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG_BYTES = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPG_BYTES = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};

    @Test
    void acceptsValidPdfPngAndJpeg() throws Exception {
        var pdf = FileContentValidator.validate("drawing.pdf", "application/pdf", TWENTY_MB, new ByteArrayInputStream(PDF_BYTES));
        assertEquals("pdf", pdf.extension());
        assertEquals("application/pdf", pdf.normalizedContentType());
        assertEquals(PDF_BYTES.length, pdf.sizeBytes());
        assertEquals(64, pdf.sha256Hex().length());

        var png = FileContentValidator.validate("diagram.PNG", "image/png", TWENTY_MB, new ByteArrayInputStream(PNG_BYTES));
        assertEquals("png", png.extension());

        var jpg = FileContentValidator.validate("photo.jpeg", "image/jpeg", TWENTY_MB, new ByteArrayInputStream(JPG_BYTES));
        assertEquals("jpeg", jpg.extension());
    }

    @Test
    void rejectsSpoofedExtensionAndMismatchedContentType() {
        assertThrows(ValidationException.class, () ->
                FileContentValidator.validate("fake.pdf", "application/pdf", TWENTY_MB, new ByteArrayInputStream(PNG_BYTES)));
        assertThrows(ValidationException.class, () ->
                FileContentValidator.validate("fake.png", "application/pdf", TWENTY_MB, new ByteArrayInputStream(PNG_BYTES)));
    }

    @Test
    void rejectsEmptyFileAndEnforces20MbBoundary() throws Exception {
        assertThrows(ValidationException.class, () ->
                FileContentValidator.validate("empty.pdf", "application/pdf", TWENTY_MB, new ByteArrayInputStream(new byte[0])));

        byte[] exact20Mb = new byte[(int) TWENTY_MB];
        System.arraycopy(PDF_BYTES, 0, exact20Mb, 0, PDF_BYTES.length);
        var ok = FileContentValidator.validate("max.pdf", "application/pdf", TWENTY_MB, new ByteArrayInputStream(exact20Mb));
        assertEquals(TWENTY_MB, ok.sizeBytes());

        byte[] over20Mb = new byte[(int) TWENTY_MB + 1];
        System.arraycopy(PDF_BYTES, 0, over20Mb, 0, PDF_BYTES.length);
        assertThrows(ValidationException.class, () ->
                FileContentValidator.validate("over.pdf", "application/pdf", TWENTY_MB, new ByteArrayInputStream(over20Mb)));
    }

    @Test
    void handlesDoubleExtensionsPathTraversalAndUnicodeNames() throws Exception {
        assertThrows(ValidationException.class, () ->
                FileContentValidator.validate("drawing.pdf.exe", "application/pdf", TWENTY_MB, new ByteArrayInputStream(PDF_BYTES)));

        var doubleDot = FileContentValidator.validate(
                "drawing.v1.pdf", "application/pdf", TWENTY_MB, new ByteArrayInputStream(PDF_BYTES));
        assertEquals("drawing.v1.pdf", doubleDot.sanitizedFilename());
        assertEquals("pdf", doubleDot.extension());

        var traversalUnix = FileContentValidator.validate(
                "../../etc/passwd.pdf", "application/pdf", TWENTY_MB, new ByteArrayInputStream(PDF_BYTES));
        assertEquals("passwd.pdf", traversalUnix.sanitizedFilename());

        var traversalWin = FileContentValidator.validate(
                "C:\\fakepath\\..\\evil\u0007.png", "image/png", TWENTY_MB, new ByteArrayInputStream(PNG_BYTES));
        assertEquals("evil.png", traversalWin.sanitizedFilename());

        var unicode = FileContentValidator.validate(
                "Valve_图纸_v1.pdf", "application/pdf", TWENTY_MB, new ByteArrayInputStream(PDF_BYTES));
        assertEquals("Valve_图纸_v1.pdf", unicode.sanitizedFilename());
    }
}
