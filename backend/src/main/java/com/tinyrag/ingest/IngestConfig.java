package com.tinyrag.ingest;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class IngestConfig {
    @Bean
    NewTopic ingestTopic(@Value("${tinyrag.topic}") String topic) {
        return new NewTopic(topic, 1, (short) 1);
    }
}
