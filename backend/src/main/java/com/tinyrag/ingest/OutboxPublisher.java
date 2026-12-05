package com.tinyrag.ingest;

import com.tinyrag.db.OutboxMapper;
import com.tinyrag.db.OutboxRow;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private final OutboxMapper outbox;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;

    public OutboxPublisher(
            OutboxMapper outbox, KafkaTemplate<String, String> kafka,
            @Value("${tinyrag.topic}") String topic) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.topic = topic;
    }

    @Scheduled(fixedDelay = 1000)
    public void publishPending() {
        for (OutboxRow task : outbox.pending()) {
            try {
                // 收到 broker 确认后才更新投递状态。确认后更新失败时，消费者可能收到重复消息。
                RecordMetadata metadata = kafka.send(topic, task.documentId, task.documentId)
                        .get(5, TimeUnit.SECONDS)
                        .getRecordMetadata();
                outbox.published(task.id);
                log.info("文档任务已投递 documentId={} taskId={} topic={} partition={} offset={}",
                        task.documentId, task.id, metadata.topic(), metadata.partition(), metadata.offset());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                log.warn("文档任务投递被中断 documentId={} taskId={} topic={}", task.documentId, task.id, topic);
                return;
            } catch (ExecutionException | TimeoutException | RuntimeException exception) {
                Throwable cause = exception instanceof ExecutionException && exception.getCause() != null
                        ? exception.getCause() : exception;
                log.warn("文档任务投递失败，稍后重试 documentId={} taskId={} topic={} errorType={}",
                        task.documentId, task.id, topic, cause.getClass().getSimpleName());
                break;
            }
        }
    }
}
