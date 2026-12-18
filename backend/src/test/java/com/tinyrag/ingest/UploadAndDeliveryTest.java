package com.tinyrag.ingest;

import com.tinyrag.db.DocumentMapper;
import com.tinyrag.db.OutboxMapper;
import com.tinyrag.db.OutboxRow;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class UploadAndDeliveryTest {
    @Test
    void partSizeRequiresExactBoundaries() {
        int bytes = ResumableUploads.PART_BYTES;
        assertEquals(1, ResumableUploads.count(bytes));
        assertEquals(2, ResumableUploads.count(bytes + 1));
        assertEquals(bytes, ResumableUploads.partSize(bytes * 2L, 1));
        assertEquals(1, ResumableUploads.partSize(bytes + 1L, 1));
        assertThrows(ResponseStatusException.class, () -> ResumableUploads.partSize(bytes, 1));
        assertThrows(ResponseStatusException.class, () -> ResumableUploads.partSize(bytes, -1));
    }

    @Test
    void redisUsesMostSignificantBitFirstAndIgnoresPadding() {
        assertEquals(List.of(), UploadBitmap.decode(null, 9));
        assertEquals(List.of(0, 2, 7, 8), UploadBitmap.decode(new byte[]{(byte) 0xa1, (byte) 0xff}, 9));
    }

    @Test
    void deadLetterUsesOriginalPartitionAndContainsOnlyIds() {
        var publisher = new OutboxPublisher(mock(OutboxMapper.class), null, "ingest");
        var task = new OutboxRow();
        task.documentId = "doc";
        task.failureId = "failure";
        task.sourcePartition = 3;
        var event = publisher.event(task);
        assertEquals("ingest.DLT", event.topic());
        assertEquals(3, event.partition());
        assertEquals("doc", event.key());
        assertEquals("failure", event.value());
    }

    @Test
    void rejectedDeliveryNeverParsesOrCallsModel() {
        var documents = mock(DocumentMapper.class);
        var recovery = mock(IngestRecovery.class);
        var storage = mock(UploadObjects.class);
        var vectorizer = mock(DocumentVectorizer.class);
        var persistence = mock(ChunkPersistence.class);
        var consumer = new IngestConsumer(documents, recovery, persistence, vectorizer, storage, ".");
        var event = new ConsumerRecord<>("ingest", 0, 99, "doc", "doc");
        event.headers().add(OutboxPublisher.EXPECTED_ATTEMPT, "3".getBytes(StandardCharsets.US_ASCII));
        consumer.ingest(event);
        verify(documents).claim("doc", "ingest", 0, 99, 3L);
        verifyNoInteractions(recovery, storage, vectorizer, persistence);
    }
}
