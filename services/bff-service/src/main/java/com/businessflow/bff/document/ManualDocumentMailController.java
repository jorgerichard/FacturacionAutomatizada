package com.businessflow.bff.document;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.MailException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/document-emails")
public class ManualDocumentMailController {
    private static final Logger log = LoggerFactory.getLogger(ManualDocumentMailController.class);
    private static final Duration CONFIRMATION_TTL = Duration.ofMinutes(2);
    private static final int MAX_PREVIEWS = 128;
    private final WebClient gateway;
    private final BusinessDocumentPdf pdf;
    private final ObjectProvider<ManualDocumentMailTransport> transport;
    private final DocumentMailHistory history;
    private final Map<UUID, Draft> drafts = new HashMap<>();

    public ManualDocumentMailController(WebClient.Builder builder, BusinessDocumentPdf pdf,
                                        ObjectProvider<ManualDocumentMailTransport> transport, DocumentMailHistory history,
                                        @Value("${businessflow.gateway-url:http://gateway-service:8080}") String gatewayUrl) {
        this.gateway = builder.baseUrl(gatewayUrl).build();
        this.pdf = pdf;
        this.transport = transport;
        this.history = history;
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handledFailure(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).cacheControl(CacheControl.noStore())
                .body(Map.of("message", error.getReason()));
    }

    @GetMapping("/availability")
    public ResponseEntity<Map<String, Boolean>> availability() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("enabled", transport.getIfAvailable() != null));
    }

    @GetMapping("/{kind}/{id}/history")
    public ResponseEntity<List<DocumentMailHistory.Entry>> history(@PathVariable String kind, @PathVariable String id,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        adminSession(auth);
        DocumentRef ref = documentRef(kind, id);
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(history.recent(ref.resource(), ref.id()));
        } catch (SQLException ex) {
            log.warn("No se pudo consultar el historial de correo");
            throw failure(HttpStatus.SERVICE_UNAVAILABLE, "El historial de correo no está disponible");
        }
    }

    @PostMapping("/{kind}/{id}/preview")
    public ResponseEntity<Preview> preview(@PathVariable String kind, @PathVariable String id,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        var smtp = enabledTransport();
        String session = adminSession(auth);
        DocumentRef ref = documentRef(kind, id);
        Snapshot data = resolve(ref, auth);
        if (!smtp.allowsRecipient(data.recipient())) {
            throw failure(HttpStatus.FORBIDDEN, "El destinatario no está autorizado para esta prueba");
        }
        final DocumentMailHistory.Snapshot mailHistory;
        try {
            mailHistory = history.snapshot(ref.resource(), ref.id());
        } catch (SQLException ex) {
            log.warn("No se pudo validar el historial antes de preparar el correo");
            throw failure(HttpStatus.SERVICE_UNAVAILABLE, "El historial de correo no está disponible");
        }
        if (mailHistory.pending()) {
            throw failure(HttpStatus.CONFLICT,
                    "Existe un envío pendiente de verificación. Consulta el historial y el servidor de correo antes de reenviar");
        }
        UUID key = UUID.randomUUID();
        Instant expires = Instant.now().plus(CONFIRMATION_TTL);
        store(key, new Draft(session, ref, data, expires, mailHistory.revision()));

        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Preview(key, data.recipient(), data.filename(), expires));
    }

    @PostMapping("/send")
    public ResponseEntity<Map<String, String>> send(@RequestBody Confirmation confirmation,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        ManualDocumentMailTransport smtp = enabledTransport();
        String session = adminSession(auth);
        UUID key = confirmation.previewId();
        if (key == null) {
            throw failure(HttpStatus.BAD_REQUEST, "Falta la confirmación del envío");
        }
        Draft draft = take(key, session);
        Snapshot current = resolve(draft.ref(), auth);
        if (!smtp.allowsRecipient(current.recipient())) {
            throw failure(HttpStatus.FORBIDDEN, "El destinatario no está autorizado para esta prueba");
        }
        if (!current.equals(draft.snapshot())) {
            throw failure(HttpStatus.CONFLICT, "Cambiaron el documento o el destinatario; revisa de nuevo");
        }

        final byte[] attachment;
        try {
            attachment = draft.ref().invoice() ? pdf.invoice(current.document()) : pdf.receipt(current.document());
        } catch (IOException | IllegalArgumentException ex) {
            log.warn("No se generó el adjunto del envío manual {}", key);
            throw failure(HttpStatus.INTERNAL_SERVER_ERROR, "No se pudo generar el PDF");
        }
        try (var smtpLease = history.openSendLease()) {
            try {
                history.start(key, draft.ref().resource(), draft.ref().id(), draft.historyRevision(), smtp.messageId(key));
            } catch (DocumentMailHistory.HistoryConflict ex) {
                throw failure(HttpStatus.CONFLICT, ex.getMessage());
            } catch (SQLException ex) {
                log.warn("No se inició el registro de correo {}", key);
                throw failure(HttpStatus.SERVICE_UNAVAILABLE, "Correo no enviado: no se pudo iniciar el registro");
            }

            try {
                var type = draft.ref().invoice() ? BusinessDocumentMail.DocumentType.INVOICE
                        : BusinessDocumentMail.DocumentType.RECEIPT;
                smtp.send(key, type, current.recipient(), current.filename(), attachment);
            } catch (MailException | MessagingException ex) {
                try {
                    history.finish(key, DocumentMailHistory.State.SMTP_UNCONFIRMED);
                } catch (SQLException auditError) {
                    log.warn("No se pudo cerrar el registro de correo {}", key);
                }
                log.warn("SMTP no confirmó el envío manual {} ({}/{})", key, draft.ref().resource(), draft.ref().id());
                throw failure(HttpStatus.BAD_GATEWAY,
                        "SMTP no confirmó el envío. No se permite reenviar hasta una reconciliación");
            }

            try {
                history.finish(key, DocumentMailHistory.State.SMTP_ACCEPTED);
            } catch (SQLException ex) {
                log.error("SMTP aceptó el envío {}, pero no se pudo actualizar el historial", key);
                throw failure(HttpStatus.SERVICE_UNAVAILABLE,
                        "El servidor aceptó el correo, pero falló el registro. No vuelvas a enviarlo sin verificar");
            }
            log.info("SMTP aceptó el envío manual {} ({}/{})", key, draft.ref().resource(), draft.ref().id());
            return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                    .body(Map.of("status", "SMTP_ACCEPTED"));
        } catch (SQLException ex) {
            log.warn("No se pudo obtener o cerrar el acceso exclusivo al historial de correo {}", key);
            throw failure(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo asegurar el historial de correo. Verifica el estado antes de reenviar");
        }
    }

    private ManualDocumentMailTransport enabledTransport() {
        var enabled = transport.getIfAvailable();
        if (enabled == null) {
            throw failure(HttpStatus.NOT_FOUND, "El correo manual no está habilitado");
        }
        return enabled;
    }

    private String adminSession(String auth) {
        if (auth == null || !auth.startsWith("Bearer ") || auth.length() <= 7) {
            throw failure(HttpStatus.UNAUTHORIZED, "Se requiere una sesión");
        }
        JsonNode profile = fetch("/api/auth/me", auth);
        if (!profile.path("roles").isArray() || !profile.path("username").isTextual()
                || profile.path("username").asText().isBlank()) {
            throw failure(HttpStatus.FORBIDDEN, "Se requiere un administrador");
        }
        boolean admin = false;
        for (JsonNode role : profile.path("roles")) {
            admin |= "ADMIN".equals(role.asText());
        }
        if (!admin) {
            throw failure(HttpStatus.FORBIDDEN, "Se requiere un administrador");
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(auth.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Snapshot resolve(DocumentRef ref, String auth) {
        JsonNode document = fetch("/api/" + ref.resource() + "/" + ref.id(), auth);
        if (!ref.id().equals(document.path("id").asText())) {
            throw failure(HttpStatus.BAD_GATEWAY, "El documento recibido no coincide");
        }
        String customerId = document.path("customerId").asText("");
        if (!numericId(customerId)) {
            throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "El documento no está asociado a un cliente");
        }

        if (ref.invoice()) {
            // Historical invoices may legitimately have no recorded total.
            if (DocumentAmount.hasRecordedAmount(document, "total")
                    && DocumentAmount.consistentAmount(document, "total") == null) {
                throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "El monto de la factura no es consistente");
            }
        } else {
            String invoiceId = document.path("invoiceId").asText("");
            if (!numericId(invoiceId)) {
                throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "Falta una factura asociada válida");
            }
            JsonNode invoice = fetch("/api/invoices/" + invoiceId, auth);
            BigDecimal invoiceTotal = DocumentAmount.consistentAmount(invoice, "total");
            BigDecimal receiptAmount = DocumentAmount.consistentAmount(document, "amount");
            if (!invoiceId.equals(invoice.path("id").asText())
                    || !customerId.equals(invoice.path("customerId").asText())
                    || !"Pagada".equals(invoice.path("paymentStatus").asText())
                    || !"VALIDATED".equals(document.path("status").asText())
                    || !"CLP".equals(document.path("currency").asText())
                    || invoiceTotal == null || receiptAmount == null
                    || invoiceTotal.compareTo(receiptAmount) != 0) {
                throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "La boleta no coincide con la factura pagada");
            }
        }

        JsonNode customer = fetch("/api/customers/" + customerId, auth);
        if (!customerId.equals(customer.path("id").asText())) {
            throw failure(HttpStatus.BAD_GATEWAY, "El cliente recibido no coincide");
        }
        String recipient = customer.path("email").asText("").strip();
        try {
            InternetAddress parsed = new InternetAddress(recipient, true);
            parsed.validate();
            if (parsed.isGroup() || parsed.getPersonal() != null || !recipient.equals(parsed.getAddress())) {
                throw new AddressException("Se requiere una dirección individual");
            }
        } catch (AddressException ex) {
            throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "El cliente no tiene un correo válido");
        }
        return new Snapshot(recipient, BusinessDocumentPdf.filename(ref.invoice(), ref.id(), document), document);
    }

    private JsonNode fetch(String path, String auth) {
        try {
            String payload = gateway.get().uri(path)
                    .header(HttpHeaders.AUTHORIZATION, auth)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve().bodyToMono(String.class)
                    .block(Duration.ofSeconds(5));
            JsonNode data = payload == null ? null : DocumentAmount.read(payload);
            if (data == null || !data.isObject()) {
                throw failure(HttpStatus.BAD_GATEWAY, "Respuesta inválida del Gateway");
            }
            return data;
        } catch (WebClientResponseException ex) {
            HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
            if (status == HttpStatus.UNAUTHORIZED || status == HttpStatus.FORBIDDEN || status == HttpStatus.NOT_FOUND) {
                throw failure(status, "El registro no está disponible");
            }
            throw failure(HttpStatus.BAD_GATEWAY, "No se pudo consultar el registro");
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw failure(HttpStatus.BAD_GATEWAY, "No se pudo consultar el Gateway");
        }
    }

    private synchronized void store(UUID key, Draft draft) {
        Instant now = Instant.now();
        drafts.values().removeIf(item -> !item.expiresAt().isAfter(now));
        if (drafts.size() >= MAX_PREVIEWS) {
            throw failure(HttpStatus.TOO_MANY_REQUESTS, "Demasiadas confirmaciones pendientes; vuelve a intentarlo");
        }
        drafts.put(key, draft);
    }

    private synchronized Draft take(UUID key, String session) {
        Draft draft = drafts.get(key);
        if (draft != null && !draft.expiresAt().isAfter(Instant.now())) {
            drafts.remove(key);
            draft = null;
        }
        if (draft == null || !draft.session().equals(session)) {
            throw failure(HttpStatus.CONFLICT, "Confirmación vencida o ya utilizada");
        }
        drafts.remove(key);
        return draft;
    }

    private static DocumentRef documentRef(String kind, String id) {
        return switch (kind) {
            case "factura" -> {
                if (!numericId(id)) {
                    throw failure(HttpStatus.BAD_REQUEST, "ID de factura inválido");
                }
                yield new DocumentRef("invoices", id, true);
            }
            case "boleta" -> {
                if (!id.matches("[a-zA-Z0-9_-]{1,36}")) {
                    throw failure(HttpStatus.BAD_REQUEST, "ID de boleta inválido");
                }
                yield new DocumentRef("receipts", id, false);
            }
            default -> throw failure(HttpStatus.BAD_REQUEST, "Tipo de documento inválido");
        };
    }

    private static boolean numericId(String id) {
        return id.matches("[1-9][0-9]{0,18}");
    }

    private static ResponseStatusException failure(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }

    private record DocumentRef(String resource, String id, boolean invoice) {}
    private record Snapshot(String recipient, String filename, JsonNode document) {}
    private record Draft(String session, DocumentRef ref, Snapshot snapshot, Instant expiresAt, long historyRevision) {}
    public record Preview(UUID previewId, String recipient, String filename, Instant expiresAt) {}
    public record Confirmation(UUID previewId) {}
}
