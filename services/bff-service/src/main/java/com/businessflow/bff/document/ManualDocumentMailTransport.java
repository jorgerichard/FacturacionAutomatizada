package com.businessflow.bff.document;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import java.util.Locale;
import java.util.UUID;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "businessflow.document-mail.enabled", havingValue = "true")
public class ManualDocumentMailTransport {
    private final JavaMailSenderImpl smtp = new JavaMailSenderImpl();
    private final String sender;
    private final String testRecipient;
    private final String senderDomain;

    public ManualDocumentMailTransport(
            @Value("${businessflow.document-mail.host:}") String host,
            @Value("${businessflow.document-mail.port:587}") int port,
            @Value("${businessflow.document-mail.from:}") String sender,
            @Value("${businessflow.document-mail.username:}") String username,
            @Value("${businessflow.document-mail.password:}") String password,
            @Value("${businessflow.document-mail.require-starttls:true}") boolean tls,
            @Value("${businessflow.document-mail.required-test-recipient:}") String testRecipient) throws MessagingException {
        if (host.isBlank() || port < 1 || port > 65535 || sender.isBlank()
                || username.isBlank() != password.isBlank()) {
            throw new IllegalArgumentException("La configuración de correo manual está incompleta");
        }
        boolean local = "127.0.0.1".equals(host) || "::1".equals(host);
        if (!tls && (!local || !username.isBlank())) {
            throw new IllegalArgumentException("Solo se permite SMTP sin TLS en la prueba local sin credenciales");
        }
        var senderAddress = new InternetAddress(sender, true);
        senderAddress.validate();
        this.sender = sender;
        String mailbox = senderAddress.getAddress();
        String domain = mailbox.substring(mailbox.lastIndexOf('@') + 1);
        // Prefer the sender's domain, otherwise use a reserved non-routable
        // identifier domain. Do not allow arbitrary header text.
        this.senderDomain = domain.matches("[a-zA-Z0-9.-]{1,253}")
                ? domain.toLowerCase(Locale.ROOT) : "businessflow.invalid";
        this.testRecipient = testRecipient.strip();
        if (!this.testRecipient.isEmpty()) {
            var address = new InternetAddress(this.testRecipient, true);
            address.validate();
            if (address.isGroup() || address.getPersonal() != null || !address.getAddress().equals(this.testRecipient)) {
                throw new IllegalArgumentException("El destinatario de pruebas debe ser una sola dirección");
            }
        }
        smtp.setHost(host);
        smtp.setPort(port);
        if (!username.isBlank()) {
            smtp.setUsername(username);
            smtp.setPassword(password);
        }
        var props = smtp.getJavaMailProperties();
        props.setProperty("mail.smtp.auth", Boolean.toString(!username.isBlank()));
        props.setProperty("mail.smtp.starttls.enable", Boolean.toString(tls));
        props.setProperty("mail.smtp.starttls.required", Boolean.toString(tls));
        props.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        props.setProperty("mail.smtp.connectiontimeout", "5000");
        props.setProperty("mail.smtp.timeout", "5000");
        props.setProperty("mail.smtp.writetimeout", "5000");
    }

    boolean allowsRecipient(String recipient) {
        return testRecipient.isEmpty() || testRecipient.equals(recipient);
    }

    String messageId(UUID attempt) {
        return "<businessflow-" + Objects.requireNonNull(attempt) + "@" + senderDomain + ">";
    }

    public void send(UUID attempt, BusinessDocumentMail.DocumentType type, String recipient, String filename, byte[] pdf)
            throws MessagingException {
        if (!allowsRecipient(recipient)) throw new MessagingException("Destinatario fuera del entorno de pruebas");
        var message = BusinessDocumentMail.compose(smtp.createMimeMessage(), type, sender, recipient, filename, pdf);
        // A stable RFC Message-ID and opaque correlation header, set before
        // transport. The provider may rewrite/remove these; record them as sent,
        // not as evidence of provider acceptance or delivery.
        message.setHeader("Message-ID", messageId(attempt));
        message.setHeader("X-BusinessFlow-Attempt-ID", attempt.toString());
        smtp.send(message);
    }
}
