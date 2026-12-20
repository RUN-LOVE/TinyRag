package com.tinyrag.db;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import java.util.List;

public interface DocumentMapper extends BaseMapper<DocumentRow> {
    // 直传与分片合并共用一把事务锁，只有首次登记需要创建物理文件和 Outbox。
    @Select("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(#{key}, 0))")
    int lockUpload(String key);

    @Select("SELECT * FROM documents WHERE workspace_id=#{workspaceId} ORDER BY created_at DESC")
    List<DocumentRow> forWorkspace(String workspaceId);

    @Select("SELECT * FROM documents WHERE workspace_id=#{workspaceId} AND sha256=#{sha256}")
    DocumentRow byHash(@Param("workspaceId") String workspaceId, @Param("sha256") String sha256);

    // 同一条 SQL 领取任务并读取本次序号，防止超时重领后旧消费者拿到新序号。
    @Select(value = """
            UPDATE documents
            SET status='PROCESSING', processing_attempt=processing_attempt+1,
                processing_started_at=now(), error_message=NULL,
                source_topic=#{topic}, source_partition=#{partition}, source_offset=#{offset}
            WHERE id=#{id} AND status='PENDING'
              AND (CAST(#{expected} AS bigint) IS NULL OR processing_attempt=#{expected})
            RETURNING *
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    DocumentRow claim(@Param("id") String id, @Param("topic") String topic, @Param("partition") int partition,
                      @Param("offset") long offset, @Param("expected") Long expected);

    @Update("""
            UPDATE documents
            SET status='READY', chunk_count=#{chunkCount}, processing_started_at=NULL, error_message=NULL, indexed_at=now()
            WHERE id=#{id} AND status='PROCESSING' AND processing_attempt=#{attempt}
            """)
    int ready(@Param("id") String id, @Param("attempt") long attempt, @Param("chunkCount") int chunkCount);

    @Update("""
            UPDATE documents
            SET status='FAILED', error_message=#{message}, processing_started_at=NULL
            WHERE id=#{id} AND status='PROCESSING' AND processing_attempt=#{attempt}
            """)
    int failed(@Param("id") String id, @Param("attempt") long attempt, @Param("message") String message);

    @Update("""
            UPDATE documents
            SET status='PENDING', processing_started_at=NULL, retry_count=retry_count+1, error_message=NULL
            WHERE id=#{id} AND status='PROCESSING' AND processing_attempt=#{attempt}
            """)
    int requeue(@Param("id") String id, @Param("attempt") long attempt);

    // 旧版中途退出的任务没有领取时间，升级后也要能恢复。
    @Select("""
            SELECT id, processing_attempt, retry_count FROM documents
            WHERE status='PROCESSING'
              AND (processing_started_at IS NULL OR processing_started_at < now() - #{seconds} * interval '1 second')
            ORDER BY processing_started_at NULLS FIRST, id
            LIMIT 20 FOR UPDATE SKIP LOCKED
            """)
    List<DocumentRow> expired(@Param("seconds") int seconds);

    @Update("""
            UPDATE documents SET status='PENDING', retry_count=0, error_message=NULL
            WHERE id=#{id} AND status='FAILED' AND processing_attempt=#{attempt}
            """)
    int retry(@Param("id") String id, @Param("attempt") long attempt);
}
