package com.businessflow.bff.document;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.MimeMessageHelper;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Prepares an internal document attachment without choosing a recipient or sending it.
 * The sender, recipient, and SMTP transport must be supplied by the caller.
 */
public final class BusinessDocumentMail {
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private BusinessDocumentMail() {}

    public enum DocumentType {
        INVOICE("factura-", "Factura interna"),
        RECEIPT("boleta-", "Comprobante interno de boleta");

        private final String prefix;
        private final String title;

        DocumentType(String prefix, String title) {
            this.prefix = prefix;
            this.title = title;
        }
    }

    public static MimeMessage compose(MimeMessage message, DocumentType type, String from, String to,
                                      String filename, byte[] file) throws MessagingException {
        Objects.requireNonNull(type, "Tipo de documento requerido");
        if (filename == null || !filename.matches(type.prefix + "[a-zA-Z0-9_-]{1,48}\\.pdf")) {
            throw new IllegalArgumentException("Nombre de adjunto inválido para el tipo de documento");
        }
        if (file == null || file.length < PDF_MAGIC.length || file.length > MAX_BYTES
                || !java.util.Arrays.equals(file, 0, PDF_MAGIC.length, PDF_MAGIC, 0, PDF_MAGIC.length)) {
            throw new IllegalArgumentException("Se requiere un PDF de BusinessFlow de hasta 5 MiB");
        }
        var helper = new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_MIXED,
                StandardCharsets.UTF_8.name());
        helper.setValidateAddresses(true);
        helper.setFrom(from);
        helper.setTo(to);
        helper.setSubject(type.title + " | BusinessFlow");
        helper.setText("Se adjunta el documento interno de BusinessFlow.\n"
                + "Este archivo no es válido como DTE del SII.", false);
        helper.addAttachment(filename, new ByteArrayResource(file.clone()), MediaType.APPLICATION_PDF_VALUE);
        return message;
    }
}
