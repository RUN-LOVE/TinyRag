package com.tinyrag.chat;

import com.tinyrag.db.ChunkCandidate;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
class Bm25Ranker {
    private static final Pattern TERM_RUN = Pattern.compile("\\p{IsHan}+|[\\p{L}\\p{Nd}&&[^\\p{IsHan}]]+");
    private static final double K1 = 1.2;
    private static final double LENGTH_WEIGHT = 0.75;
    static final double VECTOR_WEIGHT = 0.2;

    List<ChunkCandidate> rerank(
            String question, List<ChunkCandidate> candidates, int topK, double minSimilarity) {
        return select(scored(question, candidates), topK, minSimilarity);
    }

    List<ChunkCandidate> select(List<Ranked> scores, int topK, double minSimilarity) {
        return scores.stream()
                .filter(candidate -> candidate.bm25() > 0 || candidate.chunk().similarity() >= minSimilarity)
                .sorted(Comparator.comparingDouble(Ranked::combinedScore).reversed())
                .limit(topK)
                .map(Ranked::chunk)
                .toList();
    }

    // 评测基线用工作区内全部合格分块计算 IDF，不借用向量召回结果。
    List<Ranked> lexical(String question, List<ChunkCandidate> corpus, int topK) {
        return scored(question, corpus).stream()
                .filter(row -> row.bm25() > 0)
                .sorted(Comparator.comparingDouble(Ranked::bm25).reversed())
                .limit(topK).toList();
    }

    List<Ranked> scored(String question, List<ChunkCandidate> candidates) {
        if (candidates.isEmpty()) {
            return List.of();
        }

        Set<String> queryTerms = new HashSet<>(tokenize(question));
        List<CandidateTerms> analyzed = candidates.stream().map(this::analyze).toList();
        double averageLength = Math.max(1, analyzed.stream().mapToInt(CandidateTerms::length).average().orElse(1));
        Map<String, Double> inverseFrequency = idf(queryTerms, analyzed);

        // IDF 按传入集合计算。线上传 KNN 候选，词法基线传全库分块。
        return analyzed.stream()
                .map(candidate -> new Ranked(candidate.chunk(), score(candidate, inverseFrequency, averageLength)))
                .toList();
    }

    private CandidateTerms analyze(ChunkCandidate candidate) {
        List<String> tokens = tokenize(candidate.content());
        Map<String, Integer> counts = new HashMap<>();
        tokens.forEach(token -> counts.merge(token, 1, Integer::sum));
        return new CandidateTerms(candidate, counts, tokens.size());
    }

    private static Map<String, Double> idf(Set<String> terms, List<CandidateTerms> candidates) {
        Map<String, Double> idf = new HashMap<>();
        for (String term : terms) {
            long documentFrequency = candidates.stream().filter(item -> item.counts().containsKey(term)).count();
            double weight = Math.log1p((candidates.size() - documentFrequency + 0.5) / (documentFrequency + 0.5));
            idf.put(term, weight);
        }
        return idf;
    }

    private static double score(CandidateTerms candidate, Map<String, Double> idf, double averageLength) {
        double lengthFactor = K1 * (1 - LENGTH_WEIGHT + LENGTH_WEIGHT * candidate.length() / averageLength);
        double score = 0;
        for (var term : idf.entrySet()) {
            int frequency = candidate.counts().getOrDefault(term.getKey(), 0);
            score += term.getValue() * frequency * (K1 + 1) / (frequency + lengthFactor);
        }
        return score;
    }

    private static List<String> tokenize(String text) {
        return TERM_RUN.matcher(text.toLowerCase(Locale.ROOT)).results().flatMap(match -> {
            String term = match.group();
            if (Character.UnicodeScript.of(term.codePointAt(0)) != Character.UnicodeScript.HAN) {
                return java.util.stream.Stream.of(term);
            }
            // 中文按相邻汉字拆词，同时保留单字查询能命中的词项。
            int[] letters = term.codePoints().toArray();
            return java.util.stream.IntStream.range(0, letters.length).boxed().flatMap(index -> {
                String letter = new String(letters, index, 1);
                return index + 1 < letters.length
                        ? java.util.stream.Stream.of(letter, new String(letters, index, 2))
                        : java.util.stream.Stream.of(letter);
            });
        }).toList();
    }

    private record CandidateTerms(ChunkCandidate chunk, Map<String, Integer> counts, int length) {
    }

    record Ranked(ChunkCandidate chunk, double bm25) {
        double combinedScore() {
            return bm25 / (1 + bm25) + VECTOR_WEIGHT * Math.max(0, chunk.similarity());
        }
    }
}
