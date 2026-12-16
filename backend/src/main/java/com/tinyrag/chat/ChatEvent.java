package com.tinyrag.chat;

import java.util.List;

record ChatEvent(String type, String text, List<Reference> references, ChatHistory.Turn turn) {
    static ChatEvent accepted(ChatHistory.Turn turn) {
        return new ChatEvent("accepted", null, null, turn);
    }

    static ChatEvent delta(String text) {
        return new ChatEvent("delta", text, null, null);
    }

    static ChatEvent sources(List<Reference> references) {
        return new ChatEvent("references", null, references, null);
    }

    static ChatEvent done() {
        return new ChatEvent("done", null, null, null);
    }

    static ChatEvent error(String text) {
        return new ChatEvent("error", text, null, null);
    }

    record Reference(int number, String documentId, String documentName, String location, String excerpt) {
    }
}
