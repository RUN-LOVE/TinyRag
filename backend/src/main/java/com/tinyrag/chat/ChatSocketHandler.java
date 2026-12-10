package com.tinyrag.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tinyrag.auth.AuthService;
import com.tinyrag.db.UserRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import reactor.core.Disposable;
import reactor.core.Disposables;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

@Component
class ChatSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(ChatSocketHandler.class);
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Pattern WORKSPACE_ID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    static final int MAX_MESSAGE_BYTES = 16_384;
    private static final int MAX_QUESTION_LENGTH = 2_000;
    private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(60);

    private final AuthService auth;
    private final RagChatService chat;
    private final ObjectMapper json;
    private final Map<String, Disposable.Swap> active = new ConcurrentHashMap<>();

    ChatSocketHandler(AuthService auth, RagChatService chat, ObjectMapper json) {
        this.auth = auth;
        this.chat = chat;
        this.json = json;
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Disposable.Swap exchange = Disposables.swap();
        if (active.putIfAbsent(session.getId(), exchange) != null) {
            return; // 一个连接只处理一次提问。停止回答由客户端关闭连接。
        }
        if (!session.isOpen()) {
            cancel(session.getId());
            return;
        }

        var socket = new ConcurrentWebSocketSessionDecorator(session, 10_000, 65_536);
        // 浏览器无法为握手设置 Authorization，令牌随首帧发送，避免出现在 URL 中。
        Disposable stream = Flux.defer(() -> authorizeAndAnswer(readQuestion(message), session.getId()))
                .subscribeOn(Schedulers.boundedElastic())
                .timeout(RESPONSE_TIMEOUT)
                .onErrorResume(failure -> Flux.just(errorEvent(session.getId(), failure)))
                .publishOn(Schedulers.boundedElastic(), 16)
                .subscribe(
                        event -> send(socket, event),
                        failure -> {
                            log.debug("问答连接写入失败 sessionId={} errorType={}",
                                    session.getId(), failure.getClass().getSimpleName());
                            close(socket, CloseStatus.SERVER_ERROR);
                        },
                        () -> close(socket, CloseStatus.NORMAL));
        exchange.update(stream);
    }

    private Question readQuestion(TextMessage message) {
        if (message.getPayloadLength() > MAX_MESSAGE_BYTES) {
            throw new ChatRequestException("问题请求过大。");
        }
        try {
            Question request = json.readValue(message.getPayload(), Question.class);
            if (request == null || request.token() == null || !TOKEN.matcher(request.token()).matches()) {
                throw new ChatRequestException("请重新登录后提问。");
            }
            if (request.workspaceId() == null || !WORKSPACE_ID.matcher(request.workspaceId()).matches()) {
                throw new ChatRequestException("工作区无效。");
            }
            String question = request.question() == null ? "" : request.question().strip();
            if (question.isEmpty() || question.length() > MAX_QUESTION_LENGTH) {
                throw new ChatRequestException("请输入 1 至 2000 个字符的问题。");
            }
            return new Question(request.token(), request.workspaceId(), question);
        } catch (JsonProcessingException exception) {
            throw new ChatRequestException("问答请求格式不正确。");
        }
    }

    private Flux<ChatEvent> authorizeAndAnswer(Question request, String sessionId) {
        UserRow user = auth.findSessionUser(AuthService.sha256(request.token()));
        if (user == null) {
            throw new ChatRequestException("登录已过期，请重新登录。");
        }
        log.info("开始知识库问答 sessionId={} workspaceId={} userId={}", sessionId, request.workspaceId(), user.id);
        return chat.answer(request.workspaceId(), user.id, request.question())
                .doOnComplete(() -> log.info("知识库问答完成 sessionId={} workspaceId={}", sessionId, request.workspaceId()));
    }

    private ChatEvent errorEvent(String sessionId, Throwable failure) {
        log.warn("知识库问答失败 sessionId={} errorType={}", sessionId, failure.getClass().getSimpleName());
        if (failure instanceof ChatRequestException) {
            return ChatEvent.error(failure.getMessage());
        }
        if (failure instanceof TimeoutException) {
            return ChatEvent.error("模型响应超时，请稍后重试。");
        }
        // 上游异常可能包含回答内容或凭证，客户端和业务日志只收到安全消息。
        return ChatEvent.error("问答暂时失败，请检查模型配置和额度后重试。");
    }

    private void send(WebSocketSession session, ChatEvent event) {
        if (session.isOpen()) {
            try {
                session.sendMessage(new TextMessage(json.writeValueAsString(event)));
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        cancel(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        cancel(session.getId());
        close(session, CloseStatus.SERVER_ERROR);
    }

    private void cancel(String sessionId) {
        Disposable.Swap exchange = active.remove(sessionId);
        if (exchange != null) {
            exchange.dispose();
        }
    }

    private void close(WebSocketSession session, CloseStatus status) {
        try {
            if (session.isOpen()) {
                session.close(status);
            }
        } catch (IOException exception) {
            log.debug("问答连接关闭失败 sessionId={} errorType={}", session.getId(), exception.getClass().getSimpleName());
        } finally {
            cancel(session.getId());
        }
    }

    private record Question(String token, String workspaceId, String question) {
    }
}
