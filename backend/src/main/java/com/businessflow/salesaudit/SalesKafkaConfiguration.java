package com.businessflow.salesaudit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "businessflow.kafka.sales", name = "enabled", havingValue = "true")
public class SalesKafkaConfiguration {
    @Bean
    SalesAuditPublisher salesAuditPublisher(SalesConfirmedOutboxRepository outbox,
                                            KafkaTemplate<String, String> kafka, ObjectMapper json) {
        return new SalesAuditPublisher(outbox, kafka, json);
    }
}
