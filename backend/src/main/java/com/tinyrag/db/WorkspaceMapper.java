package com.tinyrag.db;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface WorkspaceMapper extends BaseMapper<WorkspaceRow> {
    @Insert("INSERT INTO workspace_members(workspace_id,user_id,role) VALUES(#{workspaceId},#{userId},#{role})")
    void addMember(@Param("workspaceId") String workspaceId, @Param("userId") String userId, @Param("role") String role);

    @Select("""
            SELECT w.id, w.name, w.description,
                   (SELECT count(*)::int FROM workspace_members m WHERE m.workspace_id = w.id) AS member_count,
                   CASE WHEN w.owner_id = #{userId} THEN 'owner' ELSE 'member' END AS role
            FROM workspaces w
            JOIN workspace_members mine ON mine.workspace_id = w.id AND mine.user_id = #{userId}
            ORDER BY w.created_at DESC
            """)
    List<WorkspaceSummary> forUser(@Param("userId") String userId);

    @Select("SELECT count(*) FROM workspace_members WHERE workspace_id=#{workspaceId} AND user_id=#{userId}")
    int memberCount(@Param("workspaceId") String workspaceId, @Param("userId") String userId);

    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM workspaces w
                JOIN workspace_members m ON m.workspace_id = w.id AND m.user_id = w.owner_id
                WHERE w.id = #{workspaceId} AND w.owner_id = #{userId}
            )
            """)
    boolean isOwner(@Param("workspaceId") String workspaceId, @Param("userId") String userId);

    @Select("""
            SELECT u.id, u.name, u.email, m.role
            FROM workspace_members m JOIN app_users u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId}
            ORDER BY (m.role = 'owner') DESC, u.name, u.id
            """)
    List<MemberRow> members(@Param("workspaceId") String workspaceId);

    @Insert("""
            INSERT INTO workspace_members(workspace_id, user_id, role)
            VALUES (#{workspaceId}, #{userId}, 'member')
            ON CONFLICT (workspace_id, user_id) DO NOTHING
            """)
    int addExistingUser(@Param("workspaceId") String workspaceId, @Param("userId") String userId);

    @Delete("""
            DELETE FROM workspace_members
            WHERE workspace_id = #{workspaceId} AND user_id = #{userId} AND role = 'member'
            """)
    int removeMember(@Param("workspaceId") String workspaceId, @Param("userId") String userId);

    record WorkspaceSummary(String id, String name, String description, int memberCount, String role) {
    }

    record MemberRow(String id, String name, String email, String role) {
    }
}
