package com.tinyrag.chat;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.tinyrag.chat.ChatEvent.Reference;
import com.tinyrag.db.ConversationMapper;
import com.tinyrag.db.ConversationMapper.ConversationRow;
import com.tinyrag.db.ConversationMapper.MessageRow;
import com.tinyrag.db.ConversationMapper.PastTurn;
import com.tinyrag.db.ConversationMapper.ReferenceRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
class ChatHistory {
    private static final Logger log = LoggerFactory.getLogger(ChatHistory.class);
    private static final String NOT_FOUND = "会话或工作区不存在，或你没有访问权限。";
    private static final String COMPLETE = "COMPLETE";
    private static final String GENERATING = "GENERATING";
    private static final int HISTORY_TURN_LIMIT = 3;
    private final ConversationMapper conversations;

    ChatHistory(ConversationMapper conversations) {
        this.conversations = conversations;
    }

    List<ConversationRow> list(String workspaceId, String userId) {
        return conversations.listOwned(workspaceId, userId);
    }

    ConversationRow create(String workspaceId, String userId) {
        return createOwned(workspaceId, userId, OffsetDateTime.now());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Message> messages(String workspaceId, String userId, String conversationId) {
        // 在同一个读取快照中校验成员和所有者，再批量读取消息与引用。
        if (conversations.findOwned(workspaceId, userId, conversationId) == null) {
            throw new ChatRequestException(NOT_FOUND);
        }
        Map<String, List<Reference>> references = new HashMap<>();
        for (ReferenceRow row : conversations.references(conversationId)) {
            references.computeIfAbsent(row.messageId(), ignored -> new ArrayList<>()).add(
                    new Reference(row.number(), row.documentId(), row.documentName(), row.location(), row.excerpt()));
        }
        return conversations.messages(conversationId).stream()
                .map(row -> Message.of(row, references.getOrDefault(row.id(), List.of())))
                .toList();
    }

    @Transactional
    public Turn start(String workspaceId, String userId, String conversationId, String question) {
        OffsetDateTime now = OffsetDateTime.now();
        ConversationRow conversation = conversationId == null
                ? createOwned(workspaceId, userId, now)
                : conversations.lockOwned(workspaceId, userId, conversationId);
        if (conversation == null) {
            throw new ChatRequestException(NOT_FOUND);
        }
        String id = conversation.id();
        // 已校验会话归属并加锁。只读取有限的历史文本，避免把历史引用当成当前知识库的依据。
        List<PastTurn> context = conversationId == null
                ? List.of() : conversations.recentTurns(id, HISTORY_TURN_LIMIT);
        // 锁住会话后插入同一回合的问题和回答占位，避免并发提问打乱消息顺序。
        conversations.beginTurn(id, shortTitle(question), now);
        MessageRow user = new MessageRow(newId(), "user", question, COMPLETE, null, now);
        MessageRow reply = new MessageRow(newId(), "assistant", "", GENERATING, null, now);
        conversations.insertMessage(id, user);
        conversations.insertMessage(id, reply);
        log.info("问答已保存问题 workspaceId={} conversationId={} messageId={} historyTurns={}",
                workspaceId, id, user.id(), context.size());
        return new Turn(conversations.findOwned(workspaceId, userId, id),
                Message.of(user, List.of()), Message.of(reply, List.of()), context);
    }

    @Transactional
    public void complete(Turn turn, String answer, List<Reference> references) {
        String conversationId = turn.conversation().id();
        String messageId = turn.reply().id();
        // 先声明成功，再在同一事务内保存引用。写入失败时一起回滚。
        if (conversations.finishReply(conversationId, messageId, COMPLETE, answer, null) != 1) {
            throw new ChatRequestException("这条回答已结束，请重新提问。");
        }
        for (int index = 0; index < references.size(); index++) {
            Reference reference = references.get(index);
            conversations.insertReference(new ReferenceRow(messageId, reference.number(), reference.documentId(),
                    reference.documentName(), reference.location(), reference.excerpt()), index);
        }
        conversations.touch(conversationId, OffsetDateTime.now());
        log.info("问答历史已保存回答 conversationId={} messageId={} referenceCount={}",
                conversationId, messageId, references.size());
    }

    @Transactional
    public void fail(Turn turn, String message) {
        finishWithoutAnswer(turn, "FAILED", message);
    }

    @Transactional
    public void stop(Turn turn) {
        finishWithoutAnswer(turn, "STOPPED", "已停止生成或连接已断开。");
    }

    private void finishWithoutAnswer(Turn turn, String status, String message) {
        String conversationId = turn.conversation().id();
        String messageId = turn.reply().id();
        // 客户端断开可能与事务提交同时发生。只有尚未结束的回答才更新状态。
        if (conversations.finishReply(conversationId, messageId, status, "", message) == 1) {
            conversations.touch(conversationId, OffsetDateTime.now());
            log.info("问答历史已保存结束状态 conversationId={} messageId={} status={}", conversationId, messageId, status);
        }
    }

    private ConversationRow createOwned(String workspaceId, String userId, OffsetDateTime now) {
        String id = newId();
        String title = "新对话";
        if (conversations.insertOwned(id, workspaceId, userId, title, now) != 1) {
            throw new ChatRequestException(NOT_FOUND);
        }
        return new ConversationRow(id, workspaceId, title, now, now);
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }

    private static String shortTitle(String question) {
        int count = Math.min(32, question.codePointCount(0, question.length()));
        return question.substring(0, question.offsetByCodePoints(0, count));
    }

    record Turn(ConversationRow conversation, Message question, Message reply, @JsonIgnore List<PastTurn> context) {
    }

    record Message(String id, String role, String content, String status, String statusMessage,
                   OffsetDateTime createdAt, List<Reference> references) {
        static Message of(MessageRow row, List<Reference> references) {
            return new Message(row.id(), row.role(), row.content(), row.status(), row.statusMessage(),
                    row.createdAt(), references);
        }
    }
}
