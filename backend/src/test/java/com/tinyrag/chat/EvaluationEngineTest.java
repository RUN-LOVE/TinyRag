package com.tinyrag.chat;

import com.tinyrag.db.ChunkCandidate;
import org.junit.jupiter.api.Test;
import java.util.List;

import static com.tinyrag.chat.EvaluationEngine.isRefusal;
import static org.junit.jupiter.api.Assertions.*;

class EvaluationEngineTest {
    @Test
    void strictRefusalDoesNotAcceptGuessesOrCitations() {
        assertTrue(isRefusal(RagChatService.NO_EVIDENCE, List.of()));
        assertTrue(isRefusal("文档中未找到相关信息，无法回答。", List.of()));
        assertFalse(isRefusal("资料没有明确答案，但我猜是五天。", List.of()));
        assertFalse(isRefusal("知识库没有限制。", List.of()));
        assertFalse(isRefusal(RagChatService.NO_EVIDENCE, List.of(1)));
    }

    @Test
    void scoringPreservesKnnOrderAndLexicalBaselineSearchesOutsideCandidates() {
        var ranker = new Bm25Ranker();
        var closest = new ChunkCandidate("1", "d", "a", 0, "向量检索", null, 0.99);
        var keyword = new ChunkCandidate("2", "d", "a", 1, "缓存", null, 0.2);
        var outside = new ChunkCandidate("3", "d", "a", 2, "缓存穿透", null, 0.01);
        var scores = ranker.scored("缓存穿透", List.of(closest, keyword));
        assertEquals(closest, scores.getFirst().chunk());
        assertEquals(keyword, ranker.select(scores, 1, 0.25).getFirst());
        assertEquals(outside, ranker.lexical("缓存穿透", List.of(closest, keyword, outside), 1).getFirst().chunk());
    }
}
