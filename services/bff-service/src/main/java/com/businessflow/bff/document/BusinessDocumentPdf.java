package com.businessflow.bff.document;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSString;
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
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.text.NumberFormat;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
public class BusinessDocumentPdf {
    private static final Color INK = new Color(15, 23, 42);
    private static final Color ACCENT = new Color(30, 64, 175);
    private static final Color MUTED = new Color(71, 85, 105);
    private static final Color NAVY = new Color(15, 31, 62);
    private static final Color SKY = new Color(173, 200, 245);
    private static final Color RULE = new Color(221, 231, 247);
    private static final Color WASH = new Color(244, 248, 254);
    private static final DateTimeFormatter DUE_DATE = DateTimeFormatter
            .ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter SANTIAGO_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.of("America/Santiago"));

    static String filename(boolean invoice, String id, JsonNode data) {
        String number = data.path("number").asText();
        String identifier = invoice && number.matches("[a-zA-Z0-9_-]{1,48}") ? number : id;
        return (invoice ? "factura-" : "boleta-") + identifier + ".pdf";
    }

    public byte[] invoice(JsonNode data) throws IOException {
        try (var document = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            document.getDocumentInformation().setTitle("Factura interna | BusinessFlow");
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            float width = page.getMediaBox().getWidth();
            float left = 42, right = width - left, bodyWidth = right - left;
            String payment = value(data, "paymentStatus");
            BigDecimal exactTotal = decimalAmount(data, "total");
            String amount = amount(exactTotal);
            if (!"Sin registro".equals(amount)) {
                if (amount.length() > 40) amount = exactTotal.stripTrailingZeros().toEngineeringString();
                amount = "$" + amount;
            }
            try (var out = new PDPageContentStream(document, page)) {
                box(out, NAVY, 0, 699, width, page.getMediaBox().getHeight() - 699);
                box(out, new Color(73, 125, 227), 0, 695, width, 4);
                text(out, bold, 12, left, 790, SKY, "BUSINESSFLOW");
                text(out, bold, 33, left, 742, Color.WHITE, "Factura interna");
                rightText(out, regular, 10, right, 797, SKY, "Número interno");
                rightText(out, bold, 15, right, 777, Color.WHITE, single(bold, 15, 205, value(data, "number")));
                rightText(out, regular, 10, right, 752, SKY, "Estado de pago");
                String status = single(bold, 12, 170, payment);
                float badgeWidth = width(bold, 12, status) + 30;
                Color badge = switch (payment) {
                    case "Pagada" -> new Color(220, 252, 231);
                    case "Pendiente" -> new Color(254, 243, 199);
                    default -> WASH;
                };
                Color badgeInk = switch (payment) {
                    case "Pagada" -> new Color(22, 101, 52);
                    case "Pendiente" -> new Color(146, 64, 14);
                    default -> NAVY;
                };
                pill(out, badge, right - badgeWidth, 713, badgeWidth);
                rightText(out, bold, 12, right - 15, 722, badgeInk, status);

                box(out, WASH, left, 534, bodyWidth, 139);
                box(out, ACCENT, left, 534, 3, 139);
                text(out, bold, 11, 58, 648, MUTED, "Cliente");
                customerLines(out, bold, value(data, "customerName"), right - 74);
                String customerId = value(data, "customerId");
                if (!"Sin registro".equals(customerId)) {
                    text(out, regular, 10, 58, 546, MUTED,
                            "ID interno de cliente: " + single(regular, 10, right - 170, customerId));
                }

                box(out, WASH, left, 454, bodyWidth, 56);
                box(out, RULE, 295, 465, 1, 34);
                text(out, bold, 10, 58, 489, MUTED, "Vencimiento");
                text(out, regular, 13, 58, 470, INK, dueDate(value(data, "dueDate")));
                text(out, bold, 10, 313, 489, MUTED, "Moneda");
                text(out, regular, 13, 313, 470, INK, "CLP");

                text(out, bold, 13, left, 412, INK, "Resumen del importe");
                box(out, WASH, left, 346, bodyWidth, 44);
                text(out, regular, 12, 58, 364, INK, "Importe registrado");
                money(out, bold, 13, right - 16, 364, 250, INK, amount);
                box(out, NAVY, right - 298, 214, 298, 91);
                text(out, bold, 11, right - 280, 278, SKY, "Total registrado (CLP)");
                money(out, bold, 28, right - 17, 240, 264, Color.WHITE, amount);

                box(out, RULE, left, 87, bodyWidth, 1);
                text(out, bold, 10, left, 70, ACCENT, "Documento interno · No válido como DTE del SII");
                text(out, regular, 9, left, 54, MUTED, "Copia generada desde los datos registrados en BusinessFlow.");
            }
            document.save(bytes);
            return bytes.toByteArray();
        }
    }

    private void customerLines(PDPageContentStream out, PDFont font, String value, float maxWidth) throws IOException {
        String clean = safe(font, value);
        for (int size = 17; size >= 9; size--) {
            List<String> lines = new ArrayList<>();
            String next = clean;
            while (!next.isEmpty()) {
                int end = next.length();
                while (end > 1 && width(font, size, next.substring(0, end)) > maxWidth) end--;
                int space = end < next.length() ? next.lastIndexOf(' ', end) : -1;
                if (space > 0) end = space;
                lines.add(next.substring(0, end).strip());
                next = next.substring(end).stripLeading();
            }
            int leading = size + 5;
            if ((lines.size() - 1) * leading <= 65) {
                for (int i = 0; i < lines.size(); i++) {
                    text(out, font, size, 58, 624 - i * leading, INK, lines.get(i));
                }
                return;
            }
        }
        text(out, font, 9, 58, 624, INK, single(font, 9, maxWidth, clean));
    }

    private static String dueDate(String value) {
        try {
            return DUE_DATE.format(LocalDate.parse(value, DUE_DATE));
        } catch (DateTimeParseException ex) {
            return "Sin registro";
        }
    }

    private static String safe(PDFont font, String value) throws IOException {
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFC)
                .replaceAll("[\\p{C}\\s]+", " ").strip();
        var result = new StringBuilder();
        var chars = normalized.codePoints().limit(256).iterator();
        while (chars.hasNext()) {
            String glyph = new String(Character.toChars(chars.nextInt()));
            try {
                font.getStringWidth(glyph);
                result.append(glyph);
            } catch (IllegalArgumentException ex) {
                result.append('?');
            }
        }
        if (normalized.codePointCount(0, normalized.length()) > 256) result.append('…');
        return result.toString();
    }

    private static String single(PDFont font, int size, float maxWidth, String value) throws IOException {
        String clean = safe(font, value);
        if (width(font, size, clean) <= maxWidth) return clean;
        int end = clean.length();
        while (end > 0 && width(font, size, clean.substring(0, end) + "…") > maxWidth) end--;
        return clean.substring(0, end).stripTrailing() + "…";
    }

    private void money(PDPageContentStream out, PDFont font, int size, float right, float y, float maxWidth,
                       Color color, String value) throws IOException {
        while (size > 8 && width(font, size, value) > maxWidth) size--;
        rightText(out, font, size, right, y, color, value);
    }

    private static float width(PDFont font, int size, String value) throws IOException {
        return font.getStringWidth(value) * size / 1000f;
    }

    private void rightText(PDPageContentStream out, PDFont font, int size, float right, float y, Color color,
                           String value) throws IOException {
        text(out, font, size, right - width(font, size, value), y, color, value);
    }

    private void box(PDPageContentStream out, Color color, float x, float y, float width, float height)
            throws IOException {
        out.setNonStrokingColor(color);
        out.addRect(x, y, width, height);
        out.fill();
    }

    private void pill(PDPageContentStream out, Color color, float x, float y, float width) throws IOException {
        float r = 13.5f, a = r * .55228475f, right = x + width, top = y + 2 * r, middle = y + r;
        out.setNonStrokingColor(color);
        out.moveTo(x + r, y);
        out.lineTo(right - r, y);
        out.curveTo(right - r + a, y, right, middle - a, right, middle);
        out.curveTo(right, middle + a, right - r + a, top, right - r, top);
        out.lineTo(x + r, top);
        out.curveTo(x + r - a, top, x, middle + a, x, middle);
        out.curveTo(x, middle - a, x + r - a, y, x + r, y);
        out.closePath();
        out.fill();
    }

    public byte[] receipt(JsonNode data) throws IOException {
        String title = "Comprobante interno de boleta";
        String identifier = value(data, "id");
        String invoiceId = value(data, "invoiceId");
        String customer = value(data, "customerName");
        String customerId = value(data, "customerId");
        String registered = date(value(data, "createdAt"));
        String status = receiptStatus(value(data, "status"));
        String currency = value(data, "currency");
        BigDecimal exactReceiptAmount = decimalAmount(data, "amount");
        String printedAmount = amount(exactReceiptAmount);
        if (printedAmount.length() > 40 && exactReceiptAmount != null) {
            printedAmount = exactReceiptAmount.stripTrailingZeros().toEngineeringString();
        }
        String total = "Sin registro".equals(printedAmount) || "Sin registro".equals(currency)
                ? printedAmount : printedAmount + " " + currency;
        try (var document = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            document.getDocumentInformation().setTitle(title + " | BusinessFlow");
            setReceiptIdentity(document, List.of(identifier, invoiceId, customer, customerId, registered,
                    status, currency, total));
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            float pageWidth = page.getMediaBox().getWidth();
            float left = 42, right = pageWidth - left, bodyWidth = right - left;
            try (var out = new PDPageContentStream(document, page)) {
                box(out, NAVY, 0, 699, pageWidth, page.getMediaBox().getHeight() - 699);
                box(out, new Color(73, 125, 227), 0, 695, pageWidth, 4);
                text(out, bold, 12, left, 790, SKY, "BUSINESSFLOW");
                text(out, bold, 33, left, 742, Color.WHITE, "Boleta interna");
                text(out, regular, 11, left, 720, SKY, title);
                rightText(out, regular, 10, right, 797, SKY, "Identificador interno");
                int idSize = 15;
                String safeIdentifier = safe(bold, identifier);
                while (idSize > 9 && width(bold, idSize, safeIdentifier) > 225) idSize--;
                rightText(out, bold, idSize, right, 777, Color.WHITE,
                        single(bold, idSize, 225, safeIdentifier));
                rightText(out, regular, 10, right, 752, SKY, "Estado del registro");
                String stateLabel = single(bold, 12, 170, status);
                float badgeWidth = width(bold, 12, stateLabel) + 30;
                Color badge = switch (status) {
                    case "Validado" -> new Color(220, 252, 231);
                    case "Pendiente" -> new Color(254, 243, 199);
                    default -> WASH;
                };
                Color badgeInk = switch (status) {
                    case "Validado" -> new Color(22, 101, 52);
                    case "Pendiente" -> new Color(146, 64, 14);
                    default -> NAVY;
                };
                pill(out, badge, right - badgeWidth, 713, badgeWidth);
                rightText(out, bold, 12, right - 15, 722, badgeInk, stateLabel);

                box(out, WASH, left, 534, bodyWidth, 139);
                box(out, ACCENT, left, 534, 3, 139);
                text(out, bold, 11, 58, 648, MUTED, "Cliente");
                customerLines(out, bold, customer, right - 74);
                if (!"Sin registro".equals(customerId)) {
                    text(out, regular, 10, 58, 546, MUTED,
                            "ID interno de cliente: " + single(regular, 10, right - 170, customerId));
                }

                box(out, WASH, left, 454, bodyWidth, 56);
                box(out, RULE, 295, 465, 1, 34);
                text(out, bold, 10, 58, 489, MUTED, "ID de factura asociada");
                text(out, regular, 13, 58, 470, INK, single(regular, 13, 220, invoiceId));
                text(out, bold, 10, 313, 489, MUTED, "Fecha de registro (Chile)");
                text(out, regular, 13, 313, 470, INK, registered);

                text(out, bold, 13, left, 412, INK, "Resumen del importe");
                box(out, WASH, left, 346, bodyWidth, 44);
                text(out, regular, 12, 58, 364, INK, "Moneda");
                rightText(out, bold, 13, right - 16, 364, INK, single(bold, 13, 225, currency));
                box(out, NAVY, right - 298, 214, 298, 91);
                text(out, bold, 11, right - 280, 278, SKY, "Monto registrado");
                money(out, bold, 28, right - 17, 240, 264, Color.WHITE, single(bold, 8, 260, total));

                box(out, RULE, left, 87, bodyWidth, 1);
                text(out, bold, 10, left, 70, ACCENT, "Documento interno · No válido como DTE del SII");
                text(out, regular, 9, left, 54, MUTED, "Copia generada desde los datos registrados en BusinessFlow.");
            }
            document.save(bytes);
            return bytes.toByteArray();
        }
    }

    // PDFBox normally uses the render time for the PDF trailer ID. The same stored
    // receipt and renderer must instead produce identical download and attachment bytes.
    private static void setReceiptIdentity(PDDocument document, List<String> displayedFields) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update("BusinessFlow:internal-receipt-layout-v2".getBytes(StandardCharsets.UTF_8));
            for (String field : displayedFields) {
                byte[] encoded = field.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(4).putInt(encoded.length).array());
                digest.update(encoded);
            }
            COSString id = new COSString(Arrays.copyOf(digest.digest(), 16));
            COSArray identity = new COSArray();
            identity.add(id);
            identity.add(id);
            document.getDocument().setDocumentID(identity);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", ex);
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

    private static String value(JsonNode data, String key) {
        return data.path(key).isValueNode() && !data.path(key).isNull() && !data.path(key).asText().isBlank()
                ? data.path(key).asText() : "Sin registro";
    }

    private static BigDecimal decimalAmount(JsonNode data, String field) {
        JsonNode exact = data.path(field + "Exact");
        if (!exact.isMissingNode()) {
            if (!exact.isTextual() || exact.asText().length() > 400
                    || !exact.asText().matches("-?[0-9]+(\\.[0-9]+)?")) return null;
            return new BigDecimal(exact.asText());
        }
        // Older source contracts and test fixtures have only the numerical field.
        JsonNode legacy = data.path(field);
        return legacy.isNumber() ? legacy.decimalValue() : null;
    }

    private static String amount(BigDecimal value) {
        if (value == null) return "Sin registro";
        NumberFormat format = NumberFormat.getNumberInstance(Locale.forLanguageTag("es-CL"));
        format.setMaximumFractionDigits(Math.max(2, value.scale()));
        format.setMinimumFractionDigits(value.stripTrailingZeros().scale() > 0 ? 2 : 0);
        return format.format(value);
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
}
