package com.tinyrag.db;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

public interface UploadMapper {
    @Insert("""
            INSERT INTO upload_sessions(id, workspace_id, uploader_id, sha256, name, size_bytes)
            VALUES(#{id}, #{workspaceId}, #{uploaderId}, #{sha256}, #{name}, #{sizeBytes})
            """)
    void create(UploadSession session);

    @Select("""
            SELECT * FROM upload_sessions WHERE workspace_id=#{workspaceId}
              AND uploader_id=#{userId} AND sha256=#{sha256} FOR UPDATE
            """)
    UploadSession byHash(String workspaceId, String userId, String sha256);

    // 分片之间允许并发，但合并和清理必须等待正在写入的所有分片。
    @Select("""
            SELECT * FROM upload_sessions WHERE id=#{id} AND workspace_id=#{workspaceId}
              AND uploader_id=#{userId} AND expires_at>now() FOR SHARE
            """)
    UploadSession forPart(String id, String workspaceId, String userId);

    @Select("""
            SELECT * FROM upload_sessions WHERE id=#{id} AND workspace_id=#{workspaceId}
              AND uploader_id=#{userId} AND expires_at>now() FOR UPDATE
            """)
    UploadSession forMerge(String id, String workspaceId, String userId);

    @Update("""
            UPDATE upload_sessions SET document_id=#{documentId}, expires_at=now()+interval '15 minutes'
            WHERE id=#{id}
            """)
    void complete(String id, String documentId);

    @Select("SELECT * FROM upload_sessions WHERE expires_at<=now() ORDER BY expires_at LIMIT 8 FOR UPDATE SKIP LOCKED")
    List<UploadSession> expired();

    @Delete("DELETE FROM upload_sessions WHERE id=#{id}")
    void delete(String id);
}
