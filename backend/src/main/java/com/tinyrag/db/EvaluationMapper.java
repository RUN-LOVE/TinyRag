package com.tinyrag.db;

import com.tinyrag.evaluation.Evaluation.Document;
import com.tinyrag.evaluation.Evaluation.Run;
import org.apache.ibatis.annotations.*;

import java.util.List;

public interface EvaluationMapper {
    // 只允许评测管理员自己拥有的测试库。所有读分块路径都要保留权限、状态和模型过滤。
    String SCOPE = """
            FROM documents d
            JOIN document_chunks c ON c.document_id=d.id AND c.workspace_id=d.workspace_id
            JOIN workspaces w ON w.id=d.workspace_id AND w.owner_id=#{actor}
            JOIN workspace_members m ON m.workspace_id=w.id AND m.user_id=w.owner_id
            JOIN app_users a ON a.id=w.owner_id AND a.role='admin'
            WHERE w.id=#{workspaceId} AND d.status='READY' AND c.embedding_model=#{model}
            """;

    @Select("""
            SELECT d.id,d.name,d.kind,d.sha256,count(*)::int AS chunks,d.processing_attempt AS attempt,
                   d.indexed_at, vector_dims(c.embedding) AS dimensions
            """ + SCOPE + """
            GROUP BY d.id, vector_dims(c.embedding) ORDER BY d.name,d.id LIMIT 101
            """)
    List<Document> snapshot(String workspaceId, String actor, String model);

    @Select("""
            SELECT c.id AS chunk_id, d.id AS document_id,d.name AS document_name,c.chunk_index,c.content,
                   c.location,0.0::float8 AS similarity
            """ + SCOPE + " ORDER BY d.name,c.chunk_index LIMIT 2001")
    List<ChunkCandidate> corpus(String workspaceId, String actor, String model);

    @Insert("""
            INSERT INTO evaluation_runs(id,actor_id,workspace_id,status,config,questions)
            VALUES (#{id},#{actor},#{workspaceId},'QUEUED',CAST(#{config} AS jsonb),CAST(#{questions} AS jsonb))
            ON CONFLICT DO NOTHING
            """)
    int enqueue(String id, String actor, String workspaceId, String config, String questions);

    String METADATA = """
            SELECT r.id,r.actor_id,r.workspace_id,r.status,r.created_at,r.finished_at,r.error_message,
                   r.config::text,
            """;
    String COUNTS = """
            r.summary::text,(SELECT count(*)::int FROM evaluation_results e WHERE e.run_id=r.id) AS processed
            FROM evaluation_runs r
            """;
    @Select(METADATA + " NULL::text AS questions, " + COUNTS + " ORDER BY created_at DESC, id LIMIT 30 OFFSET #{offset}")
    List<Run> list(long offset);

    @Select(METADATA + " r.questions::text, " + COUNTS + " WHERE r.id=#{id}")
    Run get(String id);

    // 同题集、同文件内容、同测评模式才可比较。查询不受历史列表分页限制。
    @Select(METADATA + " NULL::text AS questions, " + COUNTS + """
            JOIN evaluation_runs current_run ON current_run.id=#{id}
            WHERE r.status='COMPLETED' AND r.finished_at <= current_run.created_at
              AND r.id <> current_run.id
              AND r.config->>'fingerprint'=current_run.config->>'fingerprint'
              AND r.config->>'answers'=current_run.config->>'answers'
            ORDER BY r.finished_at DESC, r.id LIMIT 1
            """)
    Run previous(String id);

    @Select("SELECT result::text FROM evaluation_results WHERE run_id=#{id} ORDER BY position")
    List<String> results(String id);

    @Select(value = """
            UPDATE evaluation_runs SET status='RUNNING',updated_at=now()
            WHERE id=(SELECT id FROM evaluation_runs WHERE status='QUEUED'
                      ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED)
            RETURNING id
            """, affectData=true)
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    String claim();

    // 单题和进度原子提交。进程中断后保留已测结果，避免自动重发付费请求。
    @Insert("""
            WITH active AS (
                UPDATE evaluation_runs SET updated_at=now() WHERE id=#{id} AND status='RUNNING' RETURNING id
            )
            INSERT INTO evaluation_results(run_id,position,result)
            SELECT id,#{position},CAST(#{result} AS jsonb) FROM active
            """)
    int append(String id, int position, String result);

    @Update("""
            UPDATE evaluation_runs SET status=#{status},summary=CAST(#{summary} AS jsonb),error_message=#{error},
                   finished_at=now(),updated_at=now()
            WHERE id=#{id} AND status='RUNNING'
            """)
    int finish(String id, String status, String summary, String error);

    @Update("""
            UPDATE evaluation_runs SET status='FAILED',error_message='任务中断或超时，保留已完成题目，请重新发起',
                   finished_at=now(),updated_at=now()
            WHERE status='RUNNING' AND updated_at < now()-interval '10 minutes'
            """)
    int expire();
}
