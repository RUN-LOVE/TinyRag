package com.tinyrag.chat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@Configuration
@EnableWebSocket
class ChatSocketConfiguration implements WebSocketConfigurer {
    private final ChatSocketHandler handler;
    private final String[] allowedOrigins;

    ChatSocketConfiguration(
            ChatSocketHandler handler, @Value("${tinyrag.chat.allowed-origins}") String[] allowedOrigins) {
        this.handler = handler;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws/chat").setAllowedOrigins(allowedOrigins);
    }

    @Bean
    ServletServerContainerFactoryBean chatWebSocketContainer() {
        var container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(ChatSocketHandler.MAX_MESSAGE_BYTES);
        container.setMaxSessionIdleTimeout(90_000L);
        return container;
    }
}
