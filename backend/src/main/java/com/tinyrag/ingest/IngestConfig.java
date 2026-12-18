package com.tinyrag.ingest;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class IngestConfig {
    @Bean
    NewTopic deadLetterTopic(@Value("${tinyrag.topic}") String topic) {
        // 保持与主主题相同的分区数，扩容时两个主题应同步调整。
        return new NewTopic(topic + ".DLT", 1, (short) 1);
    }

    @Bean
    DefaultErrorHandler ingestErrorHandler() {
        // 业务失败已由数据库安排重试。这里只处理连领取或失败状态都无法持久化的基础设施故障。
        return new DefaultErrorHandler(new FixedBackOff(3000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }

    @Bean
    NewTopic ingestTopic(@Value("${tinyrag.topic}") String topic) {
        return new NewTopic(topic, 1, (short) 1);
    }
}
