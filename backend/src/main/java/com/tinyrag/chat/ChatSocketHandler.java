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
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

@Component
class ChatSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(ChatSocketHandler.class);
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Pattern RECORD_ID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    static final int MAX_MESSAGE_BYTES = 16_384;
    private static final int MAX_QUESTION_LENGTH = 2_000;
    private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(60);

    private final AuthService auth;
    private final RagChatService chat;
    private final ChatHistory history;
    private final ObjectMapper json;
    private final Map<String, Disposable.Swap> active = new ConcurrentHashMap<>();

    ChatSocketHandler(AuthService auth, RagChatService chat, ChatHistory history, ObjectMapper json) {
        this.auth = auth;
        this.chat = chat;
        this.history = history;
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
                .onErrorResume(failure -> {
                    log.warn("知识库问答失败 sessionId={} errorType={}", session.getId(), failure.getClass().getSimpleName());
                    return Flux.just(ChatEvent.error(errorMessage(failure)));
                })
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
            if (request.workspaceId() == null || !RECORD_ID.matcher(request.workspaceId()).matches()) {
                throw new ChatRequestException("工作区无效。");
            }
            if (request.conversationId() != null && !RECORD_ID.matcher(request.conversationId()).matches()) {
                throw new ChatRequestException("会话无效。");
            }
            String question = request.question() == null ? "" : request.question().strip();
            if (question.isEmpty() || question.length() > MAX_QUESTION_LENGTH) {
                throw new ChatRequestException("请输入 1 至 2000 个字符的问题。");
            }
            return new Question(request.token(), request.workspaceId(), request.conversationId(), question);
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
        // 用回合作为流的资源。报错和断连走不同的结束状态，均保留已提交的问题。
        return Flux.usingWhen(
                        Mono.fromCallable(() -> history.start(request.workspaceId(), user.id, request.conversationId(), request.question())),
                        turn -> streamTurn(turn, user.id),
                        turn -> Mono.empty(),
                        (turn, failure) -> persistEndState(turn, () -> history.fail(turn, errorMessage(failure))),
                        turn -> persistEndState(turn, () -> history.stop(turn)))
                .doOnComplete(() -> log.info("知识库问答完成 sessionId={} workspaceId={}", sessionId, request.workspaceId()));
    }

    private Flux<ChatEvent> streamTurn(ChatHistory.Turn turn, String userId) {
        TurnDraft draft = new TurnDraft();
        Flux<ChatEvent> output = chat.answer(userId, turn)
                .timeout(RESPONSE_TIMEOUT)
                .concatMap(event -> appendOrSave(turn, draft, event));
        return Flux.concat(Flux.just(ChatEvent.accepted(turn)), output);
    }

    private Flux<ChatEvent> appendOrSave(ChatHistory.Turn turn, TurnDraft draft, ChatEvent event) {
        return switch (event.type()) {
            case "delta" -> {
                draft.answer.append(event.text());
                yield Flux.just(event);
            }
            case "references" -> {
                draft.references = event.references();
                yield Flux.empty();
            }
            case "done" -> Mono.fromRunnable(() -> history.complete(turn, draft.answer.toString(), draft.references))
                    .subscribeOn(Schedulers.boundedElastic())
                    .thenMany(Flux.just(ChatEvent.sources(draft.references), event));
            default -> Flux.error(new IllegalStateException("Unexpected event from answer stream"));
        };
    }

    private Mono<Void> persistEndState(ChatHistory.Turn turn, Runnable action) {
        return Mono.<Void>fromRunnable(action)
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(failure -> {
                    log.error("问答结束状态写入失败 conversationId={} errorType={}",
                            turn.conversation().id(), failure.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    private String errorMessage(Throwable failure) {
        if (failure instanceof ChatRequestException) {
            return failure.getMessage();
        }
        if (failure instanceof TimeoutException) {
            return "模型响应超时，请稍后重试。";
        }
        // 上游异常可能包含回答内容或凭证，客户端和业务日志只收到安全消息。
        return "问答暂时失败，请检查模型配置和额度后重试。";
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

    private record Question(String token, String workspaceId, String conversationId, String question) {
    }

    private static final class TurnDraft {
        private final StringBuilder answer = new StringBuilder();
        private List<ChatEvent.Reference> references = List.of();
    }
}
