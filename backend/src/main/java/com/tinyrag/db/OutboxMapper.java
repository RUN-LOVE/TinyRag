package com.tinyrag.db;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.util.List;

public interface OutboxMapper extends BaseMapper<OutboxRow> {
    @Insert("""
            INSERT INTO ingest_outbox (id, document_id, available_at)
            VALUES (gen_random_uuid()::text, #{documentId}, now() + #{delaySeconds} * interval '1 second')
            """)
    void enqueue(@Param("documentId") String documentId, @Param("delaySeconds") int delaySeconds);

    @Select("""
            SELECT * FROM ingest_outbox WHERE state='PENDING' AND available_at <= now()
            ORDER BY created_at LIMIT 20
            """)
    List<OutboxRow> pending();

    @Update("UPDATE ingest_outbox SET state='PUBLISHED',published_at=now() WHERE id=#{id} AND state='PENDING'")
    int published(String id);
}
