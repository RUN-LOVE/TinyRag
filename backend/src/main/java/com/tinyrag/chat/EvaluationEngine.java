package com.tinyrag.chat;

import com.tinyrag.db.ChunkCandidate;
import com.tinyrag.evaluation.Evaluation.*;
import com.tinyrag.evaluation.EvaluationMetrics;
import com.tinyrag.ingest.DocumentVectorizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static com.tinyrag.chat.HybridSearchService.*;

@Service
public class EvaluationEngine {
    private static final Logger log = LoggerFactory.getLogger(EvaluationEngine.class);
    private static final Pattern REFUSAL = Pattern.compile(
            "^(?:根据|在)?(?:当前|现有|提供的|已知的)?(?:知识库|文档|资料|来源)(?:中|里)?"
            + "(?:没有|未找到|缺少|未提供)(?:足够的?|相关的?|明确的?|可靠的?)*"
            + "(?:依据|信息|资料|内容|说明|答案|证据)(?:，?无法(?:确定|回答)(?:这个问题)?)?[。.]?$");
    private final HybridSearchService search;
    private final Bm25Ranker ranker;
    private final RagChatService chat;
    private final DocumentVectorizer vectorizer;
    private final String chatName;

    public EvaluationEngine(HybridSearchService search, Bm25Ranker ranker, RagChatService chat,
                            DocumentVectorizer vectorizer, @Value("${spring.ai.openai.chat.options.model}") String chatName) {
        this.search = search;
        this.ranker = ranker;
        this.chat = chat;
        this.vectorizer = vectorizer;
        this.chatName = chatName;
    }

    public String model() {
        return vectorizer.modelId();
    }

    public boolean chatAvailable() {
        return chat.modelAvailable();
    }

    public boolean accepts(Config config) {
        // 排队后服务可能已经重启，不能用新模型继续写入旧模型的报告。
        return model().equals(config.embedding()) && (!config.answers() || chatAvailable() && chatName.equals(config.chat()))
                && config.topK() == ANSWER_LIMIT && config.recallLimit() == RECALL_LIMIT
                && config.minSimilarity() == MIN_SIMILARITY && config.vectorWeight() == Bm25Ranker.VECTOR_WEIGHT;
    }

    public Config config(Submission input, String fingerprint, String workspace, List<Document> documents) {
        return new Config(input.name(), input.dataset(), fingerprint, workspace, model(), input.answers() ? chatName : null,
                input.answers(), RECALL_LIMIT, ANSWER_LIMIT, MIN_SIMILARITY, Bm25Ranker.VECTOR_WEIGHT,
                input.questions().size(), documents);
    }

    public Result evaluate(Run run, Config config, List<ChunkCandidate> corpus, Question q) {
        Ranking lexical = EvaluationMetrics.rank(ranker.lexical(q.question(), corpus, ANSWER_LIMIT).stream()
                .map(r -> hit(q, r, true)).toList());
        long start = System.nanoTime();
        Trace trace;
        try {
            trace = search.trace(run.workspaceId(), run.actorId(), q.question());
        } catch (ChatRequestException e) {
            log.warn("评测查询向量化失败 runId={} errorType={}", run.id(), e.getClass().getSimpleName());
            return new Result(q, "ERROR", "查询向量化失败，仅完成 BM25", elapsed(start), lexical,
                    null, null, List.of(), null);
        }
        long latency = elapsed(start);
        if (trace.dimensions() != config.documents().getFirst().dimensions()) {
            throw new IllegalStateException("向量维度已改变");
        }
        Set<String> validIds = new HashSet<>();
        config.documents().forEach(d -> validIds.add(d.id()));
        List<Hit> candidates = trace.scores().stream().map(r -> hit(q, r, false)).toList();
        if (trace.scores().stream().anyMatch(s -> !validIds.contains(s.chunk().documentId()))) {
            throw new IllegalStateException("召回不在快照内的文档");
        }
        Ranking vector = EvaluationMetrics.rank(candidates.stream().limit(ANSWER_LIMIT).toList());
        Ranking hybrid = EvaluationMetrics.rank(trace.ranked().stream().map(c -> candidates.stream()
                .filter(h -> h.chunkId().equals(c.chunkId())).findFirst().orElseThrow()).toList());
        Answer answer = null;
        if (config.answers()) {
            try {
                answer = generate(q, trace.ranked(), hybrid);
            } catch (RuntimeException e) {
                log.warn("评测生成失败 runId={} errorType={}", run.id(), e.getClass().getSimpleName());
                return new Result(q, "ERROR", "回答生成失败，保留检索成绩", latency, lexical, vector, hybrid, candidates, null);
            }
        }

        String status = "FAIL";
        String note;
        if (!q.answerable()) {
            if (answer == null) {
                status = "SKIP";
                note = "仅测检索，未评估拒答";
            } else {
                if (answer.refused()) status = "PASS";
                note = answer.refused() ? "明确拒答且无引用" : "未满足严格拒答规则，请复核";
            }
        } else if (hybrid.covered() < q.evidence().size()) {
            int available = EvaluationMetrics.rank(candidates).covered();
            note = available < q.evidence().size() ? "向量候选缺少必要证据" : "重排前五未保留全部证据";
        } else if (answer != null && (answer.covered() < q.evidence().size()
                || answer.matchedCitations() != answer.citations().size())) {
            note = "引用缺失或与标注证据不匹配";
        } else {
            status = "PASS";
            note = answer == null ? "检索覆盖全部证据" : "检索和引用均匹配标注";
        }
        return new Result(q, status, note, latency, lexical, vector, hybrid, candidates, answer);
    }

    private Hit hit(Question question, Bm25Ranker.Ranked ranked, boolean lexical) {
        ChunkCandidate c = ranked.chunk();
        List<Integer> evidence = new ArrayList<>();
        for (int i = 0; i < question.evidence().size(); i++) {
            if (question.evidence().get(i).matches(c)) evidence.add(i + 1);
        }
        return new Hit(c.chunkId(), c.documentName(), c.chunkIndex() + 1, c.location(),
                lexical ? null : c.similarity(), ranked.bm25(), lexical ? ranked.bm25() : ranked.combinedScore(), evidence);
    }

    private Answer generate(Question question, List<ChunkCandidate> chunks, Ranking ranking) {
        long start = System.nanoTime();
        StringBuilder text = new StringBuilder();
        List<Integer> citations = new ArrayList<>();
        chat.evaluate(question.question(), chunks).doOnNext(event -> {
            if ("delta".equals(event.type())) text.append(event.text());
            if ("references".equals(event.type())) event.references().forEach(r -> citations.add(r.number()));
        }).blockLast(Duration.ofSeconds(60));
        if (text.toString().isBlank()) throw new IllegalStateException("模型无输出");
        Set<Integer> covered = new HashSet<>();
        int matched = 0;
        for (int number : citations) {
            List<Integer> matchedEvidence = ranking.hits().get(number - 1).evidence();
            if (!matchedEvidence.isEmpty()) matched++;
            covered.addAll(matchedEvidence);
        }
        String body = text.toString().strip();
        boolean refused = isRefusal(body, citations);
        return new Answer(body, citations, refused, matched, covered.size(), elapsed(start));
    }

    // 从严匹配整句。带引用或在“没有资料”后继续猜测的回答需人工复核。
    static boolean isRefusal(String body, List<Integer> citations) {
        return citations.isEmpty() && (body.equals(RagChatService.NO_EVIDENCE)
                || body.length() <= 80 && REFUSAL.matcher(body).matches());
    }

    private long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
