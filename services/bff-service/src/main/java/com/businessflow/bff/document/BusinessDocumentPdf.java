package com.businessflow.bff.document;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.NumberFormat;
import java.text.Normalizer;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
public class BusinessDocumentPdf {
    private static final Color INK = new Color(15, 23, 42);
    private static final Color ACCENT = new Color(30, 64, 175);
    private static final Color MUTED = new Color(71, 85, 105);
    private static final DateTimeFormatter SANTIAGO_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.of("America/Santiago"));

    static String filename(boolean invoice, String id, JsonNode data) {
        String number = data.path("number").asText();
        String identifier = invoice && number.matches("[a-zA-Z0-9_-]{1,48}") ? number : id;
        return (invoice ? "factura-" : "boleta-") + identifier + ".pdf";
    }

    public byte[] invoice(JsonNode data) throws IOException {
        return render("Factura interna", List.of(
                new Item("Número interno", value(data, "number")),
                new Item("Cliente", value(data, "customerName")),
                new Item("Estado de pago", value(data, "paymentStatus")),
                new Item("Vencimiento", value(data, "dueDate")),
                new Item("Total registrado (CLP)", amount(data.path("total")))
        ));
    }

    public byte[] receipt(JsonNode data) throws IOException {
        String customer = value(data, "customerName");
        if ("Sin registro".equals(customer)) {
            customer = value(data, "customerId");
        }
        return render("Comprobante interno de boleta", List.of(
                new Item("Identificador", value(data, "id")),
                new Item("ID de factura asociada", value(data, "invoiceId")),
                new Item("Cliente", customer),
                new Item("Fecha de registro (Chile)", date(value(data, "createdAt"))),
                new Item("Monto registrado", amount(data.path("amount")) + " " + value(data, "currency")),
                new Item("Estado del registro", receiptStatus(value(data, "status")))
        ));
    }

    private byte[] render(String title, List<Item> items) throws IOException {
        try (var document = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            document.getDocumentInformation().setTitle(title + " | BusinessFlow");
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            try (var out = new PDPageContentStream(document, page)) {
                out.setNonStrokingColor(ACCENT);
                out.addRect(0, 702, page.getMediaBox().getWidth(), 140);
                out.fill();
                text(out, bold, 12, 48, 785, Color.WHITE, "BUSINESSFLOW");
                text(out, bold, 23, 48, 742, Color.WHITE, title);
                float y = 665;
                for (Item item : items) {
                    text(out, bold, 10, 48, y, MUTED, item.label());
                    for (String line : wrap(regular, item.value())) {
                        y -= 18;
                        text(out, regular, 12, 48, y, INK, line);
                    }
                    y -= 30;
                }
                text(out, bold, 10, 48, 72, ACCENT, "Documento interno · No válido como DTE del SII");
                text(out, regular, 9, 48, 55, MUTED, "Copia generada desde los datos registrados en BusinessFlow.");
            }
            document.save(bytes);
            return bytes.toByteArray();
        }
    }

    private void text(PDPageContentStream out, PDFont font, int size, float x, float y, Color color, String value)
            throws IOException {
        out.beginText();
        out.setFont(font, size);
        out.setNonStrokingColor(color);
        out.newLineAtOffset(x, y);
        out.showText(value);
        out.endText();
    }

    // Standard fonts preserve Spanish text. Substitute unsupported glyphs, and limit each value
    // to the width and height reserved on the page, including words with no spaces.
    private List<String> wrap(PDFont font, String value) throws IOException {
        List<String> lines = new ArrayList<>();
        String clean = Normalizer.normalize(value, Normalizer.Form.NFC).replaceAll("[\\p{C}\\s]+", " ").strip();
        StringBuilder line = new StringBuilder();
        float width = 0;
        var chars = clean.codePoints().limit(256).iterator();
        while (chars.hasNext()) {
            String glyph = new String(Character.toChars(chars.nextInt()));
            float glyphWidth;
            try {
                glyphWidth = font.getStringWidth(glyph) * .012f;
            } catch (IllegalArgumentException ex) {
                glyph = "?";
                glyphWidth = font.getStringWidth(glyph) * .012f;
            }
            if (width + glyphWidth > 486) {
                lines.add(line.toString().stripTrailing());
                if (lines.size() == 2) {
                    lines.set(1, lines.get(1) + "…");
                    return lines;
                }
                line.setLength(0);
                width = 0;
            }
            line.append(glyph);
            width += glyphWidth;
        }
        if (clean.codePointCount(0, clean.length()) > 256) {
            line.append('…');
        }
        lines.add(line.toString().strip());
        return lines;
    }

    private static String value(JsonNode data, String key) {
        return data.path(key).isValueNode() && !data.path(key).isNull() && !data.path(key).asText().isBlank()
                ? data.path(key).asText() : "Sin registro";
    }

    private static String amount(JsonNode node) {
        if (!node.isNumber()) {
            return "Sin registro";
        }
        NumberFormat format = NumberFormat.getNumberInstance(Locale.forLanguageTag("es-CL"));
        format.setMaximumFractionDigits(Math.max(2, node.decimalValue().scale()));
        format.setMinimumFractionDigits(node.decimalValue().stripTrailingZeros().scale() > 0 ? 2 : 0);
        return format.format(node.decimalValue());
    }

    private static String date(String value) {
        try {
            return SANTIAGO_DATE.format(Instant.parse(value));
        } catch (DateTimeParseException ex) {
            return "Sin registro";
        }
    }

    private static String receiptStatus(String status) {
        return switch (status) {
            case "VALIDATED" -> "Validado";
            case "CREATED" -> "Creado";
            case "PENDING" -> "Pendiente";
            default -> status;
        };
    }

    private record Item(String label, String value) {}
}
