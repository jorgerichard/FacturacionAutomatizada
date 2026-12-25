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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessInvoiceLayoutTest {
    private final BusinessDocumentPdf renderer = new BusinessDocumentPdf();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void exactDecimalProjectionTakesPrecedenceOverRoundedNumericField() throws IOException {
        var data = invoice("FAC-QA-EXACTO", "Cliente QA", "Pagada").put("total", 1000000000000000d)
                .put("totalExact", "999999999999999.9999");
        try (PDDocument pdf = Loader.loadPDF(renderer.invoice(data))) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("999.999.999.999.999,9999")
                    .doesNotContain("1.000.000.000.000.000");
        }
    }

    @Test
    void rendersPaidAndPendingWithRecordedFieldsAndExportsSyntheticPreviews() throws IOException {
        assertInvoice("FAC-QA-001", "Comercial Cordillera de Prueba SpA", "Pendiente", "factura-interna-pendiente");
        assertInvoice("FAC-QA-002", "Servicios Andinos de Prueba SpA", "Pagada", "factura-interna-pagada");
    }

    @Test
    void longCustomerNameFitsWithinTheBuyerCardAndDoesNotReachTheNextField() throws IOException {
        String customer = "W".repeat(240) + " Final QA";
        try (PDDocument pdf = Loader.loadPDF(renderer.invoice(invoice("FAC-QA-LARGO", customer, "Pendiente")))) {
            var position = new Positions();
            String text = position.getText(pdf);
            assertThat(pdf.getNumberOfPages()).isOne();
            assertThat(text.replaceAll("\\s+", "")).contains(customer.replaceAll("\\s+", ""));
            var wide = position.glyphs.stream().filter(g -> g.getUnicode().equals("W") && g.getYDirAdj() > 190)
                    .toList();
            assertThat(wide).hasSize(240).allSatisfy(g -> {
                assertThat(g.getXDirAdj()).isGreaterThanOrEqualTo(57.0f);
                assertThat(g.getXDirAdj() + g.getWidthDirAdj()).isLessThan(540.0f);
                // Top-origin positions: after the buyer label and above the fixed customer-ID line.
                assertThat(g.getYDirAdj()).isBetween(213.0f, 289.0f);
            });
            assertThat(wide.stream().map(TextPosition::getYDirAdj).distinct().count()).isGreaterThan(1);
            assertThat(text).contains("ID interno de cliente: 73", "Vencimiento", "No válido como DTE del SII");
        }
    }

    @Test
    void doesNotInventAnIssueDateOrReplaceAnInvalidDueDate() throws IOException {
        var data = invoice("FAC-QA-003", "Cliente de prueba", "Pendiente");
        data.put("dueDate", "31/02/2027");
        data.remove("customerId");
        try (PDDocument pdf = Loader.loadPDF(renderer.invoice(data))) {
            String text = new PDFTextStripper().getText(pdf);
            assertThat(text).contains("Vencimiento", "Sin registro");
            assertThat(text).doesNotContain("31/02/2027", "ID interno de cliente", "Fecha de emisión",
                    "Datos del emisor", "IVA", "RUT");
        }
    }

    private void assertInvoice(String folio, String customer, String paymentStatus, String sample) throws IOException {
        byte[] bytes = renderer.invoice(invoice(folio, customer, paymentStatus));
        try (PDDocument pdf = Loader.loadPDF(bytes)) {
            assertThat(pdf.getNumberOfPages()).isOne();
            assertThat(new PDFTextStripper().getText(pdf))
                    .contains("BUSINESSFLOW", "Factura interna", "Número interno", folio, customer, paymentStatus,
                            "17/12/2026", "Importe registrado", "Total registrado (CLP)", "24.000",
                            "Documento interno · No válido como DTE del SII")
                    .doesNotContain("Fecha de emisión", "IVA", "RUT", "Datos del emisor", "Cantidad");
            String evidenceDir = System.getProperty("businessflow.invoiceEvidenceDir");
            if (evidenceDir != null && !evidenceDir.isBlank()) {
                Path directory = Path.of(evidenceDir);
                Files.createDirectories(directory);
                Files.write(directory.resolve(sample + ".pdf"), bytes);
                assertThat(ImageIO.write(new PDFRenderer(pdf).renderImageWithDPI(0, 144),
                        "png", directory.resolve(sample + ".png").toFile())).isTrue();
            }
        }
    }

    private ObjectNode invoice(String folio, String customer, String paymentStatus) {
        return mapper.createObjectNode().put("number", folio).put("customerName", customer)
                .put("customerId", 73).put("paymentStatus", paymentStatus)
                .put("dueDate", "17/12/2026").put("total", 24000);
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
