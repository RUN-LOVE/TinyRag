package com.tinyrag.db;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

public interface ConversationMapper {
    String OWNED_CONVERSATIONS = """
            FROM chat_conversations c
            JOIN workspace_members w ON w.workspace_id = c.workspace_id AND w.user_id = #{userId}
            WHERE c.workspace_id = #{workspaceId} AND c.owner_id = #{userId}
            """;

    @Select("SELECT c.id, c.workspace_id, c.title, c.created_at, c.updated_at " + OWNED_CONVERSATIONS
            + " ORDER BY c.updated_at DESC, c.id")
    List<ConversationRow> listOwned(@Param("workspaceId") String workspaceId, @Param("userId") String userId);

    @Select("SELECT c.id, c.workspace_id, c.title, c.created_at, c.updated_at " + OWNED_CONVERSATIONS
            + " AND c.id = #{id}")
    ConversationRow findOwned(@Param("workspaceId") String workspaceId, @Param("userId") String userId,
                              @Param("id") String id);

    @Select("SELECT c.id, c.workspace_id, c.title, c.created_at, c.updated_at " + OWNED_CONVERSATIONS
            + " AND c.id = #{id} FOR UPDATE OF c")
    ConversationRow lockOwned(@Param("workspaceId") String workspaceId, @Param("userId") String userId,
                              @Param("id") String id);

    @Insert("""
            INSERT INTO chat_conversations (id, workspace_id, owner_id, title, created_at, updated_at)
            SELECT #{id}, workspace_id, user_id, #{title}, #{now}, #{now}
            FROM workspace_members WHERE workspace_id = #{workspaceId} AND user_id = #{userId}
            """)
    int insertOwned(@Param("id") String id, @Param("workspaceId") String workspaceId,
                    @Param("userId") String userId, @Param("title") String title, @Param("now") OffsetDateTime now);

    @Update("""
            UPDATE chat_conversations c
            SET updated_at = GREATEST(c.updated_at, #{now}),
                title = CASE
                    WHEN NOT EXISTS (SELECT 1 FROM chat_messages m WHERE m.conversation_id = c.id)
                    THEN #{firstQuestionTitle}
                    ELSE c.title
                END
            WHERE c.id = #{id}
            """)
    void beginTurn(@Param("id") String id, @Param("firstQuestionTitle") String firstQuestionTitle,
                   @Param("now") OffsetDateTime now);

    @Update("UPDATE chat_conversations SET updated_at = GREATEST(updated_at, #{now}) WHERE id = #{id}")
    void touch(@Param("id") String id, @Param("now") OffsetDateTime now);

    @Insert("""
            INSERT INTO chat_messages (id, conversation_id, role, status, content, created_at)
            VALUES (#{message.id}, #{conversationId}, #{message.role}, #{message.status}, #{message.content}, #{message.createdAt})
            """)
    void insertMessage(@Param("conversationId") String conversationId, @Param("message") MessageRow message);

    @Update("""
            UPDATE chat_messages SET status = #{status}, content = #{content}, status_message = #{statusMessage}
            WHERE id = #{id} AND conversation_id = #{conversationId} AND role = 'assistant' AND status = 'GENERATING'
            """)
    int finishReply(@Param("conversationId") String conversationId, @Param("id") String id,
                    @Param("status") String status, @Param("content") String content,
                    @Param("statusMessage") String statusMessage);

    @Insert("""
            INSERT INTO chat_message_references
                (message_id, citation_number, display_order, document_id, document_name, location, excerpt)
            VALUES (#{ref.messageId}, #{ref.number}, #{position}, #{ref.documentId}, #{ref.documentName},
                    #{ref.location}, #{ref.excerpt})
            """)
    void insertReference(@Param("ref") ReferenceRow reference, @Param("position") int position);

    @Select("""
            SELECT id, role, content, status, status_message, created_at
            FROM chat_messages WHERE conversation_id = #{id} ORDER BY sequence
            """)
    List<MessageRow> messages(@Param("id") String id);

    // 消息在同一会话内按问题、回答成对写入。sequence 在全表递增，不能按序号减一配对。
    // 先截取已完成回答，再在本会话中找紧邻的问题，跳过失败、停止或仍在生成的回合。
    @Select("""
            SELECT left(q.content, 500) AS question, left(a.content, 800) AS answer
            FROM (
                SELECT sequence, content FROM chat_messages
                WHERE conversation_id = #{id} AND role = 'assistant' AND status = 'COMPLETE'
                ORDER BY sequence DESC LIMIT #{limit}
            ) a
            JOIN LATERAL (
                SELECT role, content FROM chat_messages
                WHERE conversation_id = #{id} AND sequence < a.sequence
                ORDER BY sequence DESC LIMIT 1
            ) q ON q.role = 'user'
            ORDER BY a.sequence
            """)
    List<PastTurn> recentTurns(@Param("id") String id, @Param("limit") int limit);

    @Select("""
            SELECT r.message_id, r.citation_number, r.document_id, r.document_name, r.location, r.excerpt
            FROM chat_message_references r JOIN chat_messages m ON m.id = r.message_id
            WHERE m.conversation_id = #{id} ORDER BY m.sequence, r.display_order
            """)
    List<ReferenceRow> references(@Param("id") String id);

    record ConversationRow(String id, String workspaceId, String title, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    record MessageRow(String id, String role, String content, String status, String statusMessage, OffsetDateTime createdAt) {
    }

    record PastTurn(String question, String answer) {
    }

    record ReferenceRow(String messageId, int number, String documentId, String documentName, String location, String excerpt) {
    }
}
