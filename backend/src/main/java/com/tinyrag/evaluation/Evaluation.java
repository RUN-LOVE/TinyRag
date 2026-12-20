package com.tinyrag.evaluation;

import com.tinyrag.db.ChunkCandidate;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public final class Evaluation {
    private Evaluation() {}

    public record Submission(@NotBlank @Size(max=36) String workspaceId,
                             @NotBlank @Size(max=100) String name,
                             @NotBlank @Size(max=120) String dataset,
                             boolean answers,
                             @Size(max=100) Map<@NotBlank @Size(max=255) String, @NotBlank @Pattern(regexp="[a-f0-9]{64}") String> documentHashes,
                             @NotEmpty @Size(max=100) List<@NotNull @Valid Question> questions) {}

    public record Evidence(@NotBlank @Size(max=255) String document, @NotBlank @Size(max=500) String quote) {
        public boolean matches(ChunkCandidate chunk) {
            return document.equals(chunk.documentName()) && chunk.content().contains(quote);
        }
    }

    public record Question(@NotBlank @Size(max=40) String id, @NotBlank @Size(max=40) String scene,
                           @NotBlank @Size(max=1000) String question, @NotNull Boolean answerable,
                           @NotNull @Size(max=10) List<@NotNull @Valid Evidence> evidence) {}

    public record Document(String id, String name, String kind, String sha256, int chunks, long attempt,
                           OffsetDateTime indexedAt, int dimensions) {}
    public record Config(String name, String dataset, String fingerprint, String workspace, String embedding,
                         String chat, boolean answers, int recallLimit, int topK, double minSimilarity,
                         double vectorWeight, int questionCount, List<Document> documents) {}

    // 快照只保存可复核的排位与分数，报告不复制整份文档或向量。
    public record Hit(String chunkId, String document, int chunk, String location, Double similarity,
                      Double bm25, Double score, List<Integer> evidence) {}
    public record Ranking(int firstRank, int covered, List<Hit> hits) {}
    public record Answer(String text, List<Integer> citations, boolean refused, int matchedCitations,
                         int covered, long elapsedMs) {}
    public record Result(Question input, String status, String note, long retrievalMs, Ranking lexical,
                         Ranking vector, Ranking hybrid, List<Hit> candidates, Answer answer) {}
    public record Score(int hits, int total, double mrr, int covered, int required, int complete) {}
    public record Summary(Score lexical, Score vector, Score hybrid, int errors, int skipped,
                          int refused, int refusalTotal, int matchedCitations, int citations,
                          int answersWithEvidence, int answersChecked, long retrievalP95Ms) {}
    public record Run(String id, String actorId, String workspaceId, String status, OffsetDateTime createdAt,
                      OffsetDateTime finishedAt, String errorMessage, String config, String questions, String summary,
                      int processed) {}
    public record Previous(String id, OffsetDateTime finishedAt, String embedding, String chat, Summary summary) {}
    public record Report(String id, String workspaceId, String status, OffsetDateTime createdAt,
                         OffsetDateTime finishedAt, String error, Config config, int processed,
                         Summary summary, List<Result> results, Previous previous) {}
}
