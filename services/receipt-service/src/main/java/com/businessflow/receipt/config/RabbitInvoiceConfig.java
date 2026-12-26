package com.businessflow.receipt.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitInvoiceConfig {

    public static final String BILLING_EXCHANGE = "billing-events";
    public static final String RECEIPT_EXCHANGE = "receipt-events";
    public static final String INVOICE_PAID_QUEUE = "receipt.invoice.paid.queue";
    public static final String INVOICE_PAID_ROUTING_KEY = "invoice.paid";
    public static final String PAYMENT_QUARANTINE_EXCHANGE = "receipt-payment-audit";
    public static final String PAYMENT_QUARANTINE_QUEUE = "receipt.invoice.paid.quarantine";
    public static final String PAYMENT_QUARANTINE_ROUTING_KEY = "payment.quarantine";

    @Bean
    public TopicExchange billingExchange() {
        return new TopicExchange(BILLING_EXCHANGE, true, false);
    }

    @Bean
    public TopicExchange receiptEventsExchange() {
        return new TopicExchange(RECEIPT_EXCHANGE, true, false);
    }

    @Bean
    public Queue invoicePaidQueue() {
        return new Queue(INVOICE_PAID_QUEUE, true);
    }

    @Bean
    public Binding invoicePaidBinding(@Qualifier("invoicePaidQueue") Queue invoicePaidQueue,
                                      @Qualifier("billingExchange") TopicExchange billingExchange) {
        return BindingBuilder.bind(invoicePaidQueue)
                .to(billingExchange)
                .with(INVOICE_PAID_ROUTING_KEY);
    }

    // Additive topology: do not redeclare the existing payment queue with
    // incompatible arguments or consume/delete historical messages.
    @Bean
    public TopicExchange paymentQuarantineExchange() {
        return new TopicExchange(PAYMENT_QUARANTINE_EXCHANGE, true, false);
    }

    @Bean
    public Queue paymentQuarantineQueue() {
        return new Queue(PAYMENT_QUARANTINE_QUEUE, true);
    }

    @Bean
    public Binding paymentQuarantineBinding(@Qualifier("paymentQuarantineQueue") Queue queue,
                                            @Qualifier("paymentQuarantineExchange") TopicExchange exchange) {
        return BindingBuilder.bind(queue).to(exchange).with(PAYMENT_QUARANTINE_ROUTING_KEY);
    }

    @Bean
    public Jackson2JsonMessageConverter rabbitMessageConverter(ObjectMapper mapper) {
        return new Jackson2JsonMessageConverter(mapper.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS));
    }
}
