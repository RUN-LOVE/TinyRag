package com.tinyrag.db;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.util.List;

public interface OutboxMapper extends BaseMapper<OutboxRow> {
    @Insert("""
            INSERT INTO ingest_outbox (id, document_id, available_at, expected_attempt)
            SELECT gen_random_uuid()::text, id, now() + #{delaySeconds} * interval '1 second', processing_attempt
            FROM documents WHERE id=#{documentId}
            """)
    void enqueue(@Param("documentId") String documentId, @Param("delaySeconds") int delaySeconds);

    @Insert("""
            INSERT INTO ingest_outbox(id, document_id, failure_id)
            VALUES (gen_random_uuid()::text, #{documentId}, #{failureId})
            """)
    void deadLetter(String documentId, String failureId);

    @Select("""
            SELECT o.*, f.source_partition FROM ingest_outbox o
            LEFT JOIN ingest_failures f ON f.id=o.failure_id
            WHERE o.state='PENDING' AND o.available_at <= now()
            ORDER BY o.available_at, o.id LIMIT 20
            """)
    List<OutboxRow> pending();

    @Update("UPDATE ingest_outbox SET state='PUBLISHED',published_at=now() WHERE id=#{id} AND state='PENDING'")
    int published(String id);

    @Update("""
            UPDATE ingest_outbox SET available_at=now()+interval '10 seconds'
            WHERE id=#{id} AND state='PENDING'
            """)
    void postpone(String id);
}
