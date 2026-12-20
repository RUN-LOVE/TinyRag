# 核心业务集成测试

要求 Node.js 24、Java 21+、Maven、Docker Compose。在项目根目录打开三个 PowerShell 终端。测试使用真实的 PostgreSQL、pgvector、Kafka、HTTP 客户端和 WebSocket。本机模拟模型为 OpenAI 兼容接口返回固定 8 维向量，为方舟接口返回固定 2048 维向量。这些数据只用于验证业务流程和故障恢复，无法据此衡量召回质量。

## 1. 启动模拟模型

在第一个终端运行 `node tests/mock-model.mjs`，监听 `127.0.0.1:18139`。无需配置真实密钥。

## 2. 启动隔离的测试后端

在第二个终端执行以下命令。每次启动生成独立的测试库、上传目录、Kafka 主题和消费组。后端工作目录设为构建目录，避免加载项目根目录的 `.env`。

```powershell
docker compose up -d --wait
$testId = 'tinyrag_test_' + [Guid]::NewGuid().ToString('N').Substring(0, 12)
docker compose exec -T postgres createdb -U tinyrag $testId
if ($LASTEXITCODE -ne 0) { throw '未能创建隔离库' }
Write-Output "本轮独立数据库及 Kafka 主题为 $testId"
$env:SERVER_ADDRESS = '127.0.0.1'
$env:SERVER_PORT = '18138'
$env:SERVER_SERVER_HEADER = 'TinyRag-E2E'
$env:TINYRAG_DB_URL = "jdbc:postgresql://127.0.0.1:5433/$testId"
$env:TINYRAG_TOPIC = $testId
$env:TINYRAG_MINIO_BUCKET = $testId.Replace('_', '-')
$env:SPRING_KAFKA_CONSUMER_GROUP_ID = $testId
$env:TINYRAG_STORAGE_PATH = "./$testId"
$env:TINYRAG_INGEST_TIMEOUT_SECONDS = '8'
$env:TINYRAG_INGEST_SCAN_MS = '1000'
$env:SPRING_AI_RETRY_MAX_ATTEMPTS = '1'
$env:TINYRAG_EMBEDDING_PROVIDER = 'openai'
$env:TINYRAG_SPRING_AI_EMBEDDING = 'openai'
$env:TINYRAG_CHAT_PROVIDER = 'openai'
$env:TINYRAG_EMBEDDING_BASE_URL = 'http://127.0.0.1:18139'
$env:TINYRAG_EMBEDDING_PATH = '/v1/embeddings'
$env:TINYRAG_CHAT_BASE_URL = $env:TINYRAG_EMBEDDING_BASE_URL
$env:TINYRAG_CHAT_PATH = '/v1/chat/completions'
$env:TINYRAG_EMBEDDING_API_KEY = 'test-only'
$env:TINYRAG_CHAT_API_KEY = 'test-only'
$env:TINYRAG_EMBEDDING_MODEL = 'mock-embedding'
$env:TINYRAG_CHAT_MODEL = 'mock-chat'
$env:TINYRAG_EMBEDDING_DIMENSIONS = '8'
$env:TINYRAG_EMBEDDING_REQUEST_DIMENSIONS = '8'
$env:TINYRAG_CHAT_ALLOWED_ORIGINS = 'http://127.0.0.1:15183'
```

默认测试 OpenAI 兼容接口。若要测试方舟 251215 纯文本向量化，先在同一终端执行以下覆盖配置。保留上面设置的本机地址和测试密钥。

```powershell
$env:TINYRAG_EMBEDDING_PROVIDER = 'ark'
$env:TINYRAG_SPRING_AI_EMBEDDING = 'none'
$env:TINYRAG_EMBEDDING_PATH = '/api/v3/embeddings/multimodal'
$env:TINYRAG_EMBEDDING_MODEL = 'doubao-embedding-vision-251215'
$env:TINYRAG_EMBEDDING_REQUEST_DIMENSIONS = '2048'
$env:TINYRAG_EMBEDDING_DIMENSIONS = '2048'
```

两种模式使用同一条启动命令。方舟模拟接口检查每次请求只带一条文本，并根据测试标记区分文档和问题的检索指令。两种模式共用请求计数与故障注入。

```powershell
$target = (New-Item -ItemType Directory -Force .\backend\target).FullName
mvn '-Dmaven.repo.local=.\.m2' -f .\backend\pom.xml "-Dspring-boot.run.workingDirectory=$target" spring-boot:run
```

## 3. 跑通业务

后端启动完成后，在第三个终端运行 `node tests/core-e2e.mjs`。脚本先检查本机模拟模型和测试后端的响应头，再使用两名新注册用户执行以下操作。

- 退出、登录、空知识库拒答、重复上传和异步向量入库。
- 流式回答、引用编号校验、追问改写、改写异常回退、按改写结果检索、重新读取消息及引用。只将最近 3 轮已完成的问答发给模型。
- 添加工作区成员、拒绝越权读写、撤销成员、删除文档后查看历史快照。
- 分别模拟一次 HTTP 503、连续三次 HTTP 503、首次响应延迟 12.5 秒。检查自动恢复、耗尽后手动重试及旧任务超时后的再次处理。

测试只删除本轮上传的文档并注销登录令牌。账号和问答记录仍在隔离库中，便于排查。可以在本轮环境重复运行测试。结束时停止测试后端和模拟进程，按第二步输出的测试标识清理专用测试库、主题和上传目录，保留正常业务库和 Docker 卷。

## 自动化测评回归

第二步使用默认的本机 OpenAI 模拟服务。将第二步输出的独立库名传给第三个终端中的脚本。

```powershell
$env:TINYRAG_TEST_DB = '<实际测试库名>'
node tests/evaluation-e2e.mjs
```

脚本在独立库内创建临时账号，验证管理员权限、工作区隔离、标注校验、引用与拒答、无效引用导致的生成失败和删除后历史快照回读。预期的 `PARTIAL` 由故障注入产生。固定 50 题的检索对照请按[测评说明](../docs/evaluation.md)另行运行，避免用统一的模拟向量比较检索效果。

## 分片上传和失败回放

保持上述测试服务运行，在项目根目录的新终端粘贴第二步实际生成的测试标识。测试将通过 Docker Compose 在该独立库中为临时合成账号授权，要求主主题与测试库同名，使用默认的本地 MinIO 和 Redis。

```powershell
$env:TINYRAG_TEST_DB = '<第二步输出的 tinyrag_test_ 开头的实际库名>'
node tests/upload-failure-e2e.mjs
```

脚本校验 9 片文件在中断后只传缺片、乱序与重复提交、摘要不一致、无权访问、过期会话和并发合并。随后让模拟服务连续 3 次返回 503，检查死信投递确认与原始分区，再发起两个并发回放，核对只有一次成功且只有一份有效分块。最后通过仅含空白的 TXT 检查永久失败与旧回放失效。

隔离环境清理时还要处理同名主题的 `.DLT` 和测试专属 MinIO 桶。请勿使用 `docker compose down -v` 清理测试数据，以免删除业务卷。
