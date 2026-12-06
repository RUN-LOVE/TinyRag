package com.tinyrag.db;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface ChunkMapper {
    @Delete("DELETE FROM document_chunks WHERE document_id=#{documentId}")
    void deleteForDocument(String documentId);

    @Insert("""
            INSERT INTO document_chunks (id, document_id, workspace_id, chunk_index, content, embedding_model, embedding)
            VALUES (#{id}, #{documentId}, #{workspaceId}, #{chunkIndex}, #{content}, #{embeddingModel}, CAST(#{embedding} AS vector))
            """)
    void insert(
            @Param("id") String id,
            @Param("documentId") String documentId,
            @Param("workspaceId") String workspaceId,
            @Param("chunkIndex") int chunkIndex,
            @Param("content") String content,
            @Param("embeddingModel") String embeddingModel,
            @Param("embedding") String embedding);
}
