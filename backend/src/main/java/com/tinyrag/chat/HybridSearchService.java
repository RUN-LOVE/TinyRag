package com.tinyrag.chat;

import com.tinyrag.db.ChunkCandidate;
import com.tinyrag.db.ChunkMapper;
import com.tinyrag.db.WorkspaceMapper;
import com.tinyrag.ingest.DocumentVectorizer;
import com.tinyrag.ingest.DocumentVectorizer.VectorizedDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
class HybridSearchService {
    private static final Logger log = LoggerFactory.getLogger(HybridSearchService.class);
    static final int RECALL_LIMIT = 30;
    static final int ANSWER_LIMIT = 5;
    static final double MIN_SIMILARITY = 0.25;

    private final WorkspaceMapper workspaces;
    private final ChunkMapper chunks;
    private final DocumentVectorizer vectorizer;
    private final Bm25Ranker ranker;

    HybridSearchService(
            WorkspaceMapper workspaces, ChunkMapper chunks, DocumentVectorizer vectorizer, Bm25Ranker ranker) {
        this.workspaces = workspaces;
        this.chunks = chunks;
        this.vectorizer = vectorizer;
        this.ranker = ranker;
    }

    boolean hasSources(String workspaceId, String userId) {
        // 先验权限，再向外部模型发送提问。SQL 召回时再次验证成员关系。
        if (workspaces.memberCount(workspaceId, userId) == 0) {
            throw new ChatRequestException("工作区不存在或没有访问权限。");
        }
        return chunks.hasSearchableChunks(workspaceId, vectorizer.modelId());
    }

    List<ChunkCandidate> search(String workspaceId, String userId, String question) {
        return trace(workspaceId, userId, question).ranked();
    }

    record Trace(List<Bm25Ranker.Ranked> scores, List<ChunkCandidate> ranked, int dimensions) {}

    // 同一次向量请求同时给出初排和线上重排，避免因重复请求引入差异。
    Trace trace(String workspaceId, String userId, String question) {
        long startedAt = System.nanoTime();
        VectorizedDocument query;
        try {
            query = vectorizer.vectorizeQuery(question);
        } catch (RuntimeException exception) {
            log.warn("问题向量化失败 workspaceId={} model={} errorType={}",
                    workspaceId, vectorizer.modelId(), exception.getClass().getSimpleName());
            throw new ChatRequestException("生成问题向量失败，请检查 Embedding 模型配置和额度。");
        }

        List<ChunkCandidate> nearest = chunks.nearest(
                workspaceId, userId, query.modelId(), query.dimensions(), query.chunks().getFirst().vector(), RECALL_LIMIT);
        List<Bm25Ranker.Ranked> scores = ranker.scored(question, nearest);
        List<ChunkCandidate> ranked = ranker.select(scores, ANSWER_LIMIT, MIN_SIMILARITY);
        log.info("混合检索完成 workspaceId={} knnCount={} resultCount={} elapsedMs={}",
                workspaceId, nearest.size(), ranked.size(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt));
        return new Trace(scores, ranked, query.dimensions());
    }
}
