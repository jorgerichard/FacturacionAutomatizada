package com.businessflow.bff.document;

import jakarta.mail.MessagingException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManualDocumentMailTransportTest {
    @Test
    void stagingRejectsAnyOtherRecipientBeforeCallingSmtp() throws Exception {
        var transport = new ManualDocumentMailTransport("127.0.0.1", 1, "sender@example.test",
                "", "", false, "mailbox@example.test");
        assertThat(transport.allowsRecipient("mailbox@example.test")).isTrue();
        assertThat(transport.allowsRecipient("other@example.test")).isFalse();
        assertThatThrownBy(() -> transport.send(java.util.UUID.randomUUID(), BusinessDocumentMail.DocumentType.INVOICE,
                "other@example.test", "factura-demo.pdf", new byte[0]))
                .isInstanceOf(MessagingException.class).hasMessageContaining("fuera del entorno de pruebas");
    }

    @Test
    void stagingRejectsAListInPlaceOfTheSingleMailbox() {
        assertThatThrownBy(() -> new ManualDocumentMailTransport("127.0.0.1", 1,
                "sender@example.test", "", "", false, "a@example.test,b@example.test"))
                .isInstanceOfAny(MessagingException.class, IllegalArgumentException.class);
    }
}
