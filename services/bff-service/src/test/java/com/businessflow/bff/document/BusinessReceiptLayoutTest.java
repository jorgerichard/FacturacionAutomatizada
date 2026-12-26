package com.businessflow.bff.document;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessReceiptLayoutTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void exactDecimalProjectionTakesPrecedenceOverRoundedNumericField() throws IOException {
        var data = fixture("VALIDATED").put("amount", 1000000000000000d)
                .put("amountExact", "999999999999999.9999");
        try (PDDocument pdf = Loader.loadPDF(new BusinessDocumentPdf().receipt(data))) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("999.999.999.999.999,9999")
                    .doesNotContain("1.000.000.000.000.000");
        }
    }

    @Test
    void independentRendersOfUnchangedVisibleDataAreIdenticalAndARealChangeUpdatesThePdf() throws Exception {
        var first = fixture("VALIDATED");
        var second = first.deepCopy();
        second.put("fixturePrivateFieldNotShown", "does not alter the document");
        byte[] original = new BusinessDocumentPdf().receipt(first);
        Thread.sleep(30);
        byte[] independentlyRendered = new BusinessDocumentPdf().receipt(second);
        assertThat(independentlyRendered).isEqualTo(original);
        byte[] changed = new BusinessDocumentPdf().receipt(first.deepCopy().put("amount", 32100));
        assertThat(Arrays.equals(changed, original)).isFalse();
        try (PDDocument pdf = Loader.loadPDF(changed)) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("32.100 CLP");
        }
    }

    @Test
    void rendersRecordedFieldsForValidatedAndCreatedDocumentsAndExportsSyntheticPreviews() throws IOException {
        assertReceipt("VALIDATED", "Validado", "boleta-interna-validada");
        assertReceipt("CREATED", "Creado", "boleta-interna-creada");
    }

    @Test
    void nameFitsMultipleLinesAndMissingFieldsAreNotInvented() throws IOException {
        String customerName = "W".repeat(240) + " Final QA";
        var data = fixture("CREATED");
        data.put("customerName", customerName);
        data.remove(List.of("createdAt", "invoiceId", "customerId"));
        try (PDDocument pdf = Loader.loadPDF(new BusinessDocumentPdf().receipt(data))) {
            var positions = new Positions();
            String text = positions.getText(pdf);
            assertThat(text.replaceAll("\\s+", "")).contains(customerName.replaceAll("\\s+", ""));
            assertThat(text).contains("Sin registro", "No válido como DTE del SII")
                    .doesNotContain("ID interno de cliente:", "21/12/2026 09:00");
            var wide = positions.glyphs.stream().filter(g -> g.getUnicode().equals("W") && g.getYDirAdj() > 190)
                    .toList();
            assertThat(wide).hasSize(240).allSatisfy(g -> {
                assertThat(g.getXDirAdj()).isGreaterThanOrEqualTo(57.0f);
                assertThat(g.getXDirAdj() + g.getWidthDirAdj()).isLessThan(540.0f);
                assertThat(g.getYDirAdj()).isBetween(213.0f, 289.0f);
            });
            assertThat(wide.stream().map(TextPosition::getYDirAdj).distinct().count()).isGreaterThan(1);
        }
    }

    private void assertReceipt(String state, String label, String sample) throws IOException {
        byte[] bytes = new BusinessDocumentPdf().receipt(fixture(state));
        try (PDDocument pdf = Loader.loadPDF(bytes)) {
            assertThat(pdf.getNumberOfPages()).isOne();
            assertThat(new PDFTextStripper().getText(pdf)).contains("BUSINESSFLOW", "Boleta interna",
                    "Comprobante interno de boleta", "boleta-qa-001", "ID de factura asociada", "42",
                    "Comercial Cordillera de Prueba SpA", "ID interno de cliente: 73", "21/12/2026 09:00",
                    label, "Monto registrado", "24.000 CLP", "Documento interno · No válido como DTE del SII")
                    .doesNotContain("Fecha de emisión", "IVA", "RUT", "Datos del emisor", "Cantidad");
            String dir = System.getProperty("businessflow.receiptEvidenceDir");
            if (dir != null && !dir.isBlank()) {
                Path folder = Path.of(dir);
                Files.createDirectories(folder);
                Files.write(folder.resolve(sample + ".pdf"), bytes);
                assertThat(ImageIO.write(new PDFRenderer(pdf).renderImageWithDPI(0, 144),
                        "png", folder.resolve(sample + ".png").toFile())).isTrue();
            }
        }
    }

    private ObjectNode fixture(String state) {
        return mapper.createObjectNode().put("id", "boleta-qa-001").put("invoiceId", "42")
                .put("customerName", "Comercial Cordillera de Prueba SpA").put("customerId", 73)
                .put("createdAt", "2026-12-21T12:00:00Z").put("amount", 24000).put("currency", "CLP")
                .put("status", state);
    }

    private static final class Positions extends PDFTextStripper {
        private final List<TextPosition> glyphs = new ArrayList<>();

        private Positions() throws IOException {
        }

        @Override
        protected void writeString(String text, List<TextPosition> positions) throws IOException {
            glyphs.addAll(positions);
            super.writeString(text, positions);
        }
    }
}
