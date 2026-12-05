package com.tinyrag.db;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

public interface WorkspaceMapper extends BaseMapper<WorkspaceRow> {
    @Insert("INSERT INTO workspace_members(workspace_id,user_id,role) VALUES(#{workspaceId},#{userId},#{role})")
    void addMember(@Param("workspaceId") String workspaceId, @Param("userId") String userId, @Param("role") String role);

    @Select("SELECT w.* FROM workspaces w JOIN workspace_members m ON m.workspace_id=w.id WHERE m.user_id=#{userId} ORDER BY w.created_at DESC")
    List<WorkspaceRow> forUser(String userId);

    @Select("SELECT count(*) FROM workspace_members WHERE workspace_id=#{workspaceId} AND user_id=#{userId}")
    int memberCount(@Param("workspaceId") String workspaceId, @Param("userId") String userId);
}
