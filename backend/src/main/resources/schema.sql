CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS app_users (
  id varchar(36) PRIMARY KEY,
  name varchar(80) NOT NULL,
  email varchar(190) NOT NULL UNIQUE,
  password_hash varchar(100) NOT NULL,
  role varchar(20) NOT NULL DEFAULT 'owner',
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS auth_tokens (
  token_hash varchar(64) PRIMARY KEY,
  user_id varchar(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  expires_at timestamptz NOT NULL
);

CREATE TABLE IF NOT EXISTS workspaces (
  id varchar(36) PRIMARY KEY,
  owner_id varchar(36) NOT NULL REFERENCES app_users(id),
  name varchar(100) NOT NULL,
  description text NOT NULL DEFAULT '',
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS workspace_members (
  workspace_id varchar(36) NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
  user_id varchar(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  role varchar(20) NOT NULL,
  PRIMARY KEY (workspace_id,user_id)
);

CREATE TABLE IF NOT EXISTS documents (
  id varchar(36) PRIMARY KEY,
  workspace_id varchar(36) NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
  uploader_id varchar(36) NOT NULL REFERENCES app_users(id),
  name varchar(255) NOT NULL,
  kind varchar(8) NOT NULL,
  size_bytes bigint NOT NULL,
  sha256 varchar(64) NOT NULL,
  storage_path text NOT NULL,
  status varchar(20) NOT NULL,
  chunk_count int NOT NULL DEFAULT 0,
  error_message text,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (workspace_id,sha256)
);

-- 手动重试重置自动重试次数，但领取序号始终递增，避免旧消费者覆盖新任务。
ALTER TABLE documents ADD COLUMN IF NOT EXISTS processing_attempt bigint NOT NULL DEFAULT 0;
ALTER TABLE documents ADD COLUMN IF NOT EXISTS processing_started_at timestamptz;
ALTER TABLE documents ADD COLUMN IF NOT EXISTS retry_count int NOT NULL DEFAULT 0;
CREATE INDEX IF NOT EXISTS ix_documents_processing ON documents(processing_started_at)
  WHERE status = 'PROCESSING';

CREATE TABLE IF NOT EXISTS document_chunks (
  id varchar(80) PRIMARY KEY,
  document_id varchar(36) NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
  workspace_id varchar(36) NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
  chunk_index int NOT NULL,
  content text NOT NULL,
  embedding vector NOT NULL,
  UNIQUE (document_id,chunk_index)
);

-- 新旧库统一增加模型标识。旧记录没有来源信息，保留 NULL。
ALTER TABLE document_chunks ADD COLUMN IF NOT EXISTS embedding_model text;
ALTER TABLE document_chunks ADD COLUMN IF NOT EXISTS location text;
CREATE INDEX IF NOT EXISTS ix_document_chunks_workspace_model ON document_chunks(workspace_id, embedding_model);
ALTER TABLE documents ADD COLUMN IF NOT EXISTS indexed_at timestamptz;

-- 评测保留当时的题集、配置和文档快照。删除或重新索引原文档不会改变历史成绩。
CREATE TABLE IF NOT EXISTS evaluation_runs (
  id varchar(36) PRIMARY KEY,
  actor_id varchar(36) NOT NULL,
  workspace_id varchar(36) NOT NULL,
  status varchar(12) NOT NULL CHECK (status IN ('QUEUED','RUNNING','COMPLETED','PARTIAL','FAILED')),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  finished_at timestamptz,
  error_message text,
  config jsonb NOT NULL,
  questions jsonb NOT NULL,
  summary jsonb
);
CREATE INDEX IF NOT EXISTS ix_evaluation_created ON evaluation_runs(created_at DESC);
CREATE UNIQUE INDEX IF NOT EXISTS ix_evaluation_active ON evaluation_runs(workspace_id)
  WHERE status IN ('QUEUED','RUNNING');
CREATE TABLE IF NOT EXISTS evaluation_results (
  run_id varchar(36) REFERENCES evaluation_runs(id) ON DELETE CASCADE,
  position int NOT NULL,
  result jsonb NOT NULL,
  PRIMARY KEY (run_id, position)
);

CREATE TABLE IF NOT EXISTS ingest_outbox (
  id varchar(36) PRIMARY KEY,
  document_id varchar(36) NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
  state varchar(20) NOT NULL DEFAULT 'PENDING',
  created_at timestamptz NOT NULL DEFAULT now(),
  published_at timestamptz
);
CREATE INDEX IF NOT EXISTS ix_ingest_outbox_pending ON ingest_outbox(state,created_at);
ALTER TABLE ingest_outbox ADD COLUMN IF NOT EXISTS available_at timestamptz NOT NULL DEFAULT now();

-- 分片只写入 MinIO。会话绑定工作区、上传人和文件摘要，位图不能用作授权凭据。
CREATE TABLE IF NOT EXISTS upload_sessions (
  id varchar(36) PRIMARY KEY,
  workspace_id varchar(36) NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
  uploader_id varchar(36) NOT NULL REFERENCES app_users(id),
  sha256 varchar(64) NOT NULL,
  name varchar(255) NOT NULL,
  size_bytes bigint NOT NULL,
  document_id varchar(36),
  expires_at timestamptz NOT NULL DEFAULT now() + interval '24 hours',
  UNIQUE(workspace_id, uploader_id, sha256)
);
CREATE INDEX IF NOT EXISTS ix_upload_expiry ON upload_sessions(expires_at);

-- 保存真实领取的 Kafka 坐标，超时回收时也可以追踪至原消息。
ALTER TABLE documents ADD COLUMN IF NOT EXISTS source_topic text;
ALTER TABLE documents ADD COLUMN IF NOT EXISTS source_partition int;
ALTER TABLE documents ADD COLUMN IF NOT EXISTS source_offset bigint;
CREATE TABLE IF NOT EXISTS ingest_failures (
  id varchar(36) PRIMARY KEY,
  document_id varchar(36) NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
  attempt bigint NOT NULL,
  retry_count int NOT NULL,
  stage text NOT NULL,
  reason text NOT NULL,
  source_topic text,
  source_partition int,
  source_offset bigint,
  failed_at timestamptz NOT NULL DEFAULT now(),
  replayed_at timestamptz,
  replayed_by varchar(36),
  UNIQUE(document_id, attempt)
);
CREATE INDEX IF NOT EXISTS ix_ingest_failures_time ON ingest_failures(failed_at DESC);
-- 旧版已失败的文档也允许从管理端重试。历史任务没有原始 Kafka 坐标，不伪造死信。
INSERT INTO ingest_failures(id, document_id, attempt, retry_count, stage, reason)
SELECT gen_random_uuid()::text, id, processing_attempt, retry_count, '历史任务',
       coalesce(error_message, '旧版文档处理失败')
FROM documents WHERE status='FAILED' AND source_topic IS NULL
ON CONFLICT (document_id, attempt) DO NOTHING;
ALTER TABLE ingest_outbox ADD COLUMN IF NOT EXISTS failure_id varchar(36) REFERENCES ingest_failures(id) ON DELETE CASCADE;
ALTER TABLE ingest_outbox ADD COLUMN IF NOT EXISTS expected_attempt bigint;
CREATE UNIQUE INDEX IF NOT EXISTS ix_failure_event ON ingest_outbox(failure_id) WHERE failure_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS chat_conversations (
  id varchar(36) PRIMARY KEY,
  workspace_id varchar(36) NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
  owner_id varchar(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  title varchar(100) NOT NULL,
  created_at timestamptz NOT NULL,
  updated_at timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_chat_conversations_owner
  ON chat_conversations (workspace_id, owner_id, updated_at DESC, id);

CREATE TABLE IF NOT EXISTS chat_messages (
  id varchar(36) PRIMARY KEY,
  conversation_id varchar(36) NOT NULL REFERENCES chat_conversations(id) ON DELETE CASCADE,
  sequence bigint GENERATED ALWAYS AS IDENTITY,
  role varchar(12) NOT NULL CHECK (role IN ('user', 'assistant')),
  status varchar(12) NOT NULL CHECK (status IN ('COMPLETE', 'GENERATING', 'FAILED', 'STOPPED')),
  content text NOT NULL DEFAULT '',
  status_message text,
  created_at timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_chat_messages_sequence ON chat_messages (conversation_id, sequence);

-- 引用保存当时使用的原文快照，文档被删除或重新切片后仍可核对历史回答。
CREATE TABLE IF NOT EXISTS chat_message_references (
  message_id varchar(36) NOT NULL REFERENCES chat_messages(id) ON DELETE CASCADE,
  citation_number integer NOT NULL CHECK (citation_number > 0),
  display_order integer NOT NULL,
  document_id varchar(36) NOT NULL,
  document_name varchar(255) NOT NULL,
  location text NOT NULL,
  excerpt text NOT NULL,
  PRIMARY KEY (message_id, citation_number)
);
