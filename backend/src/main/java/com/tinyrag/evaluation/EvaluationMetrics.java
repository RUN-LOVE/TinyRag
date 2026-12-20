package com.tinyrag.evaluation;

import com.tinyrag.evaluation.Evaluation.*;
import java.util.List;
import java.util.function.Function;

public final class EvaluationMetrics {
    private EvaluationMetrics() {}

    // 一道题可要求多条证据。相邻分块的重叠原文不能将同一证据计两次。
    public static Ranking rank(List<Hit> hits) {
        int first = 0;
        for (int i = 0; i < hits.size(); i++) {
            if (!hits.get(i).evidence().isEmpty()) {
                first = i + 1;
                break;
            }
        }
        int distinct = (int) hits.stream().flatMap(h -> h.evidence().stream()).distinct().count();
        return new Ranking(first, distinct, hits);
    }

    public static Summary summarize(List<Result> results) {
        int errors = 0, skipped = 0, refusal = 0, noAnswer = 0, cited = 0, matched = 0, checked = 0, complete = 0;
        for (Result result : results) {
            if ("ERROR".equals(result.status())) errors++;
            if ("SKIP".equals(result.status())) skipped++;
            Answer answer = result.answer();
            if (answer == null) continue;
            cited += answer.citations().size();
            matched += answer.matchedCitations();
            if (!result.input().answerable()) {
                noAnswer++;
                if (answer.refused()) refusal++;
            } else {
                checked++;
                if (answer.covered() == result.input().evidence().size()) complete++;
            }
        }
        long[] times = results.stream().filter(r -> r.hybrid() != null).mapToLong(Result::retrievalMs).sorted().toArray();
        long p95 = times.length == 0 ? 0 : times[(int) Math.ceil(times.length * 0.95) - 1];
        return new Summary(score(results, Result::lexical), score(results, Result::vector), score(results, Result::hybrid),
                errors, skipped, refusal, noAnswer, matched, cited, complete, checked, p95);
    }

    private static Score score(List<Result> results, Function<Result, Ranking> read) {
        int total = 0, hits = 0, covered = 0, required = 0, complete = 0;
        double reciprocal = 0;
        for (Result result : results) {
            Ranking ranking = read.apply(result);
            if (!result.input().answerable() || ranking == null) continue;
            total++;
            int needed = result.input().evidence().size();
            required += needed;
            covered += ranking.covered();
            if (ranking.covered() == needed) complete++;
            if (ranking.firstRank() > 0) {
                hits++;
                reciprocal += 1.0 / ranking.firstRank();
            }
        }
        return new Score(hits, total, total == 0 ? 0 : reciprocal / total, covered, required, complete);
    }
}
