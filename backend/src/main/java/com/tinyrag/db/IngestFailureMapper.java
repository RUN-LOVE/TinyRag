package com.tinyrag.db;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

public interface IngestFailureMapper {
    record Failure(String id, String documentId, String name, String workspaceName, long attempt, int retryCount,
                   String stage, String reason, String sourceTopic, Integer sourcePartition, Long sourceOffset,
                   OffsetDateTime failedAt, OffsetDateTime publishedAt, OffsetDateTime replayedAt,
                   String replayedBy, String status, boolean canReplay) {}

    record Target(String documentId, long attempt) {}

    @Insert("""
            INSERT INTO ingest_failures(id, document_id, attempt, retry_count, stage, reason,
                                        source_topic, source_partition, source_offset)
            SELECT #{id}, id, processing_attempt, retry_count, #{stage}, error_message,
                   source_topic, source_partition, source_offset
            FROM documents WHERE id=#{documentId} AND status='FAILED'
            """)
    void recordFailure(String id, String documentId, String stage);

    @Select("""
            SELECT f.id, f.document_id, d.name, w.name AS workspace_name, f.attempt, f.retry_count,
                   f.stage, f.reason, f.source_topic, f.source_partition, f.source_offset,
                   f.failed_at, o.published_at, f.replayed_at, f.replayed_by, d.status,
                   (f.replayed_at IS NULL AND d.status='FAILED' AND d.processing_attempt=f.attempt) AS can_replay
            FROM ingest_failures f
            JOIN documents d ON d.id=f.document_id
            JOIN workspaces w ON w.id=d.workspace_id
            LEFT JOIN ingest_outbox o ON o.failure_id=f.id
            WHERE NOT #{pending} OR f.replayed_at IS NULL
            ORDER BY f.failed_at DESC, f.id LIMIT 21 OFFSET #{offset}
            """)
    List<Failure> page(boolean pending, long offset);

    @Select("SELECT document_id, attempt FROM ingest_failures WHERE id=#{id} AND replayed_at IS NULL")
    Target target(String id);

    @Update("""
            UPDATE ingest_failures SET replayed_by=#{userId}, replayed_at=now()
            WHERE document_id=#{documentId} AND attempt=#{attempt} AND replayed_at IS NULL
            """)
    int markReplayed(String documentId, long attempt, String userId);
}
