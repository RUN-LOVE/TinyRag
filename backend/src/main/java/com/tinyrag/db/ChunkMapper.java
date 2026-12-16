package com.tinyrag.db;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface ChunkMapper {
    @Delete("DELETE FROM document_chunks WHERE document_id=#{documentId}")
    void deleteForDocument(String documentId);

    @Insert("""
            INSERT INTO document_chunks (id, document_id, workspace_id, chunk_index, content, location, embedding_model, embedding)
            VALUES (#{id}, #{documentId}, #{workspaceId}, #{chunkIndex}, #{content}, #{location}, #{embeddingModel}, CAST(#{embedding} AS vector))
            """)
    void insert(
            @Param("id") String id,
            @Param("documentId") String documentId,
            @Param("workspaceId") String workspaceId,
            @Param("chunkIndex") int chunkIndex,
            @Param("content") String content,
            @Param("location") String location,
            @Param("embeddingModel") String embeddingModel,
            @Param("embedding") String embedding);

    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM document_chunks c
                JOIN documents d ON d.id = c.document_id AND d.workspace_id = c.workspace_id
                WHERE c.workspace_id = #{workspaceId} AND d.status = 'READY' AND c.embedding_model = #{modelId}
            )
            """)
    boolean hasSearchableChunks(@Param("workspaceId") String workspaceId, @Param("modelId") String modelId);

    // 先固定权限、模型和维度过滤的结果，再计算距离。旧向量可能与当前查询向量维度不同。
    @Select("""
            WITH eligible AS MATERIALIZED (
                SELECT c.id AS chunk_id, c.document_id, d.name AS document_name, c.chunk_index, c.content, c.location, c.embedding
                FROM document_chunks c
                JOIN documents d ON d.id = c.document_id AND d.workspace_id = c.workspace_id
                JOIN workspace_members m ON m.workspace_id = c.workspace_id AND m.user_id = #{userId}
                WHERE c.workspace_id = #{workspaceId}
                    AND d.status = 'READY'
                    AND c.embedding_model = #{modelId}
                    AND vector_dims(c.embedding) = #{dimensions}
            )
            SELECT chunk_id, document_id, document_name, chunk_index, content, location,
                1 - (embedding <=> CAST(#{queryVector} AS vector)) AS similarity
            FROM eligible
            ORDER BY similarity DESC, chunk_id
            LIMIT #{limit}
            """)
    List<ChunkCandidate> nearest(
            @Param("workspaceId") String workspaceId,
            @Param("userId") String userId,
            @Param("modelId") String modelId,
            @Param("dimensions") int dimensions,
            @Param("queryVector") String queryVector,
            @Param("limit") int limit);
}
