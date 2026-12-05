package com.tinyrag.db;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import java.util.List;

public interface DocumentMapper extends BaseMapper<DocumentRow> {
    @Select("SELECT * FROM documents WHERE workspace_id=#{workspaceId} ORDER BY created_at DESC")
    List<DocumentRow> forWorkspace(String workspaceId);

    @Select("SELECT * FROM documents WHERE workspace_id=#{workspaceId} AND sha256=#{sha256}")
    DocumentRow byHash(@Param("workspaceId") String workspaceId, @Param("sha256") String sha256);

    @Update("UPDATE documents SET status='PROCESSING',error_message=NULL WHERE id=#{id} AND status='PENDING'")
    int claim(String id);

    @Update("UPDATE documents SET status='READY',chunk_count=#{chunkCount},error_message=NULL WHERE id=#{id} AND status='PROCESSING'")
    int ready(@Param("id") String id, @Param("chunkCount") int chunkCount);

    @Update("UPDATE documents SET status='FAILED',error_message=#{message} WHERE id=#{id} AND status='PROCESSING'")
    int failed(@Param("id") String id, @Param("message") String message);

    @Update("UPDATE documents SET status='PENDING',error_message=NULL WHERE id=#{id} AND status='FAILED'")
    int retry(String id);
}
