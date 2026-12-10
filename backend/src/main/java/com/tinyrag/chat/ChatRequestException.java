package com.tinyrag.chat;

/** 业务层产生的错误消息可以直接显示给当前请求者。 */
class ChatRequestException extends RuntimeException {
    ChatRequestException(String message) {
        super(message);
    }
}
