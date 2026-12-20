package com.tinyrag.evaluation;

import com.tinyrag.db.ChunkCandidate;
import com.tinyrag.evaluation.Evaluation.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static com.tinyrag.evaluation.EvaluationMetrics.*;
import static org.junit.jupiter.api.Assertions.*;

class EvaluationMetricsTest {
    private final Evidence first = new Evidence("a.txt", "甲");
    private final Evidence second = new Evidence("a.txt", "乙");
    private final Question known = new Question("1", "综合", "甲与乙", true, List.of(first, second));
    private final Question unknown = new Question("2", "拒答", "丙", false, List.of());
    private final Ranking miss = rank(List.of());

    private Hit hit(String id, Integer... indices) {
        return new Hit(id, "a.txt", 1, null, 0.9, 1.0, 1.0, List.of(indices));
    }

    @Test
    void overlappingChunksCountOnceAndMissesReduceReciprocalRank() {
        Ranking partial = rank(List.of(hit("a"), hit("b", 1), hit("c", 1)));
        assertEquals(2, partial.firstRank());
        assertEquals(1, partial.covered());
        Ranking both = rank(List.of(hit("d", 1, 2)));
        Summary summary = summarize(List.of(
                new Result(known, "FAIL", "", 13, both, miss, partial, List.of(), null),
                new Result(known, "FAIL", "", 5, miss, miss, miss, List.of(), null),
                new Result(unknown, "SKIP", "", 3, miss, miss, miss, List.of(), null)));
        assertEquals(new Score(1, 2, 0.25, 1, 4, 0), summary.hybrid());
        assertEquals(1, summary.lexical().complete());
        assertEquals(13, summary.retrievalP95Ms());
        assertEquals(1, summary.skipped());
        assertEquals(0, summary.refusalTotal());
    }

    @Test
    void failuresKeepOnlyCompletedStagesAndNeverCountAsRefusal() {
        Answer refusal = new Answer("无资料", List.of(), true, 0, 0, 5);
        Answer cited = new Answer("甲[1]", List.of(1), false, 1, 1, 8);
        Ranking partial = rank(List.of(hit("a", 1)));
        Summary s = summarize(List.of(
                new Result(unknown, "PASS", "", 1, miss, miss, miss, List.of(), refusal),
                new Result(unknown, "ERROR", "", 2, miss, miss, miss, List.of(), null),
                new Result(known, "ERROR", "", 90, miss, null, null, List.of(), null),
                new Result(known, "FAIL", "", 3, miss, partial, partial, List.of(), cited)));
        assertEquals(2, s.errors());
        assertEquals(2, s.lexical().total());
        assertEquals(1, s.hybrid().total());
        assertEquals(1, s.refused());
        assertEquals(1, s.refusalTotal());
        assertEquals(1, s.matchedCitations());
        assertEquals(0, s.answersWithEvidence());
        assertEquals(1, s.answersChecked());
        assertEquals(3, s.retrievalP95Ms());
        assertEquals(0, summarize(List.of()).hybrid().mrr());
    }

    @Test
    void goldEvidenceMustBeUniqueAndFoundInTheRightDocument() {
        var corpus = List.of(new ChunkCandidate("1", "2", "a.txt", 0, "甲和乙", null, 0));
        EvaluationService.validate(List.of(known, unknown), corpus);
        assertThrows(ResponseStatusException.class, () -> EvaluationService.validate(List.of(known, known), corpus));
        for (Question bad : List.of(
                new Question("a", "test", "q", true, List.of()),
                new Question("b", "test", "q", false, List.of(first)),
                new Question("c", "test", "q", true, List.of(first, first)),
                new Question("d", "test", "q", true, List.of(new Evidence("b.txt", "甲"))),
                new Question("e", "test", "q", true, List.of(new Evidence("a.txt", "丙"))))) {
            assertThrows(ResponseStatusException.class, () -> EvaluationService.validate(List.of(bad), corpus));
        }
    }
}
