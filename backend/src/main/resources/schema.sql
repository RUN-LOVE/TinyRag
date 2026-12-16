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

CREATE TABLE IF NOT EXISTS ingest_outbox (
  id varchar(36) PRIMARY KEY,
  document_id varchar(36) NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
  state varchar(20) NOT NULL DEFAULT 'PENDING',
  created_at timestamptz NOT NULL DEFAULT now(),
  published_at timestamptz
);
CREATE INDEX IF NOT EXISTS ix_ingest_outbox_pending ON ingest_outbox(state,created_at);
ALTER TABLE ingest_outbox ADD COLUMN IF NOT EXISTS available_at timestamptz NOT NULL DEFAULT now();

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
