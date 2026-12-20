package com.tinyrag.evaluation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tinyrag.auth.AuthService;
import com.tinyrag.chat.EvaluationEngine;
import com.tinyrag.db.*;
import com.tinyrag.evaluation.Evaluation.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

@Service
public class EvaluationService {
    private static final Logger log = LoggerFactory.getLogger(EvaluationService.class);
    private final EvaluationMapper runs;
    private final WorkspaceMapper workspaces;
    private final EvaluationEngine engine;
    private final ObjectMapper json;

    public EvaluationService(EvaluationMapper runs, WorkspaceMapper workspaces, EvaluationEngine engine, ObjectMapper json) {
        this.runs = runs;
        this.workspaces = workspaces;
        this.engine = engine;
        this.json = json;
    }

    @Transactional
    public String submit(String actor, Submission input) {
        WorkspaceRow workspace = workspaces.selectById(input.workspaceId());
        if (workspace == null || !actor.equals(workspace.ownerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只允许在自己拥有的工作区运行测评");
        }
        if (input.answers() && !engine.chatAvailable()) throw invalid("未配置聊天服务，请先运行检索测评");
        List<Document> docs = runs.snapshot(workspace.id, actor, engine.model());
        if (docs.isEmpty()) throw invalid("没有与当前模型匹配的已就绪文档");
        if (docs.size() > 100 || docs.stream().mapToInt(Document::chunks).sum() > 2000) {
            throw invalid("离线测评最多支持 100 份文档、2000 个分块，请使用专用工作区");
        }
        if (docs.stream().map(Document::dimensions).distinct().count() != 1
                || docs.stream().map(Document::name).distinct().count() != docs.size()) {
            throw invalid("测评文档名称必须唯一，向量维度须保持一致");
        }
        // 固定题集提交原始文件摘要，防止复用同名但已换过内容的工作区。
        var hashes = input.documentHashes();
        if (hashes != null && (hashes.size() != docs.size()
                || docs.stream().anyMatch(d -> !d.sha256().equals(hashes.get(d.name()))))) {
            throw invalid("参与文档内容与题集版本不一致，请核对工作区和向量模型");
        }
        var corpus = runs.corpus(workspace.id, actor, engine.model());
        validate(input.questions(), corpus);
        // 指纹排除运行名称、随机 ID 和时间，防止把不同题集或语料误作同一轮对照。
        String fingerprint = AuthService.sha256(encode(List.of(input.questions(),
                docs.stream().map(d -> List.of(d.name(), d.sha256())).toList())));
        Config config = engine.config(input, fingerprint, workspace.name, docs);
        String id = UUID.randomUUID().toString();
        if (runs.enqueue(id, actor, workspace.id, encode(config), encode(input.questions())) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "此工作区已有测评正在执行");
        }
        log.info("测评已排队 runId={} workspaceId={} count={} answers={}", id, workspace.id,
                input.questions().size(), input.answers());
        return id;
    }

    static void validate(List<Question> questions, List<ChunkCandidate> corpus) {
        var ids = new HashSet<String>();
        for (Question question : questions) {
            if (!ids.add(question.id())) throw invalid("题号重复");
            if (question.answerable() == question.evidence().isEmpty()) throw invalid("有答案题必须标注依据，拒答题不得标注依据");
            if (new HashSet<>(question.evidence()).size() != question.evidence().size()) throw invalid("同题证据重复");
            for (Evidence evidence : question.evidence()) {
                if (corpus.stream().noneMatch(evidence::matches)) {
                    throw invalid("题号 " + question.id() + " 的依据未匹配实际分块，请核对文件名和原文");
                }
            }
        }
    }

    public List<Report> list(int page) {
        if (page < 1) throw invalid("页码无效");
        return runs.list((page - 1L) * 30).stream().map(r -> report(r, List.of(), null)).toList();
    }

    @Transactional(readOnly = true)
    public Report detail(String id) {
        Run run = runs.get(id);
        if (run == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "测评记录不存在");
        Run prior = runs.previous(id);
        Previous previous = null;
        if (prior != null) {
            Config config = decode(prior.config(), Config.class);
            previous = new Previous(prior.id(), prior.finishedAt(), config.embedding(), config.chat(),
                    decode(prior.summary(), Summary.class));
        }
        return report(run, runs.results(id).stream().map(s -> decode(s, Result.class)).toList(), previous);
    }

    private Report report(Run run, List<Result> results, Previous previous) {
        return new Report(run.id(), run.workspaceId(), run.status(), run.createdAt(), run.finishedAt(),
                run.errorMessage(), decode(run.config(), Config.class), run.processed(),
                run.summary() == null ? null : decode(run.summary(), Summary.class), results, previous);
    }

    @Scheduled(fixedDelay = 30000)
    public void expire() {
        int expired = runs.expire();
        if (expired > 0) log.warn("过期测评已终止 count={}", expired);
    }

    // 一次领取一轮。模型调用期间不保持数据库事务，不重复发送执行中过期的请求。
    @Scheduled(fixedDelay = 1500)
    public void process() {
        String id = runs.claim();
        if (id == null) return;
        long start = System.nanoTime();
        List<Result> results = new ArrayList<>();
        try {
            Run run = runs.get(id);
            Config config = decode(run.config(), Config.class);
            List<Question> questions = json.readValue(run.questions(), new TypeReference<>() {});
            List<ChunkCandidate> corpus = runs.corpus(run.workspaceId(), run.actorId(), engine.model());
            if (corpus.size() != config.documents().stream().mapToInt(Document::chunks).sum()) {
                throw new IllegalStateException("语料变更");
            }
            for (Question question : questions) {
                if (!unchanged(run, config)) {
                    fail(id, results, "权限、模型或文档已改变，已停止本轮测评");
                    return;
                }
                Result result = engine.evaluate(run, config, corpus, question);
                if (runs.append(id, results.size(), encode(result)) != 1) return;
                results.add(result);
            }
            if (!unchanged(run, config)) {
                fail(id, results, "执行期间文档或权限发生变化，请重新测评");
                return;
            }
            Summary summary = EvaluationMetrics.summarize(results);
            String status = summary.errors() == 0 ? "COMPLETED" : summary.errors() == results.size() ? "FAILED" : "PARTIAL";
            runs.finish(id, status, encode(summary), summary.errors() == 0 ? null : "部分请求失败，详见逐题结果");
            log.info("测评结束 runId={} status={} count={} errors={} elapsedMs={}", id, status,
                    results.size(), summary.errors(), (System.nanoTime() - start) / 1_000_000);
        } catch (Exception e) {
            log.error("测评异常 runId={} processed={} errorType={}", id, results.size(), e.getClass().getSimpleName());
            fail(id, results, "测评执行中断，请检查语料、模型配置和服务状态");
        }
    }

    private boolean unchanged(Run run, Config config) {
        return engine.accepts(config) && config.documents().equals(
                runs.snapshot(run.workspaceId(), run.actorId(), config.embedding()));
    }

    private void fail(String id, List<Result> done, String message) {
        runs.finish(id, "FAILED", encode(EvaluationMetrics.summarize(done)), message);
        log.warn("测评已终止 runId={} processed={}", id, done.size());
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("无法编码评测数据");
        }
    }

    private <T> T decode(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("无法读取评测数据");
        }
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
