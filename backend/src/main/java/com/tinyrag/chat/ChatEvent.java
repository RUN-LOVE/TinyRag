package com.tinyrag.chat;

import java.util.List;

record ChatEvent(String type, String text, List<Reference> references) {
    static ChatEvent delta(String text) {
        return new ChatEvent("delta", text, null);
    }

    static ChatEvent sources(List<Reference> references) {
        return new ChatEvent("references", null, references);
    }

    static ChatEvent done() {
        return new ChatEvent("done", null, null);
    }

    static ChatEvent error(String text) {
        return new ChatEvent("error", text, null);
    }

    record Reference(int number, String documentId, String documentName, String location, String excerpt) {
    }
}
