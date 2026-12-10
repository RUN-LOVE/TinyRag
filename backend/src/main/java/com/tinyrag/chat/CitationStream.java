package com.tinyrag.chat;

import com.tinyrag.chat.ChatEvent.Reference;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CitationStream {
    private static final Pattern CITATION = Pattern.compile("\\[([0-9]+)\\]");
    private static final Pattern OPEN_CITATION = Pattern.compile("\\[[0-9]*$");
    private static final int MAX_ANSWER_CHARS = 12_000;

    private final List<Reference> sources;
    private final Set<Integer> citedNumbers = new LinkedHashSet<>();
    private String pending = "";
    private int receivedChars;

    CitationStream(List<Reference> sources) {
        this.sources = sources;
    }

    String accept(String delta) {
        receivedChars += delta.length();
        if (receivedChars > MAX_ANSWER_CHARS) {
            throw new ChatRequestException("回答超出长度限制，请缩小问题范围。");
        }
        String text = pending + delta;

        // 模型可能将 [1] 拆成多个事件，保留可能未结束的编号到下一帧。
        Matcher openCitation = OPEN_CITATION.matcher(text);
        pending = "";
        if (openCitation.find()) {
            pending = text.substring(openCitation.start());
            text = text.substring(0, openCitation.start());
        }

        StringBuilder safeText = new StringBuilder(text.length());
        Matcher citation = CITATION.matcher(text);
        while (citation.find()) {
            String reference = "";
            try {
                int number = Integer.parseInt(citation.group(1));
                if (number >= 1 && number <= sources.size()) {
                    citedNumbers.add(number);
                    reference = "[" + number + "]";
                }
            } catch (NumberFormatException ignored) {
                // 超大的编号不对应任何候选来源。
            }
            citation.appendReplacement(safeText, reference);
        }
        citation.appendTail(safeText);
        return safeText.toString();
    }

    List<Reference> references() {
        return citedNumbers.stream().map(number -> sources.get(number - 1)).toList();
    }
}
