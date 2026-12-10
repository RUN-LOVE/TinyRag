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
CREATE INDEX IF NOT EXISTS ix_document_chunks_workspace_model ON document_chunks(workspace_id, embedding_model);

CREATE TABLE IF NOT EXISTS ingest_outbox (
  id varchar(36) PRIMARY KEY,
  document_id varchar(36) NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
  state varchar(20) NOT NULL DEFAULT 'PENDING',
  created_at timestamptz NOT NULL DEFAULT now(),
  published_at timestamptz
);
CREATE INDEX IF NOT EXISTS ix_ingest_outbox_pending ON ingest_outbox(state,created_at);
