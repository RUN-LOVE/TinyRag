# TinyRag

TinyRag 是面向小型研发团队的文档问答系统。项目需求、数据模型与两周里程碑见 [需求文档](docs/requirements.md)。

TinyRag 支持注册登录、工作区、文档上传和 Kafka 异步处理。消费者使用 Tika 解析文档，再将分块和向量写入 PostgreSQL/pgvector。用户可以通过 WebSocket 提问并查看分块引用。平台管理端测评目前为演示页面。

## 本地启动

需要 Java 21+、Maven、Docker 和 pnpm。首次使用时，在项目根目录 `D:\CODE\paismart\TinyRag` 复制配置模板：

```powershell
Copy-Item .env.example .env
```

编辑 `.env`，填写本机配置。随后在项目根目录执行：

```powershell
docker compose up -d
mvn '-Dmaven.repo.local=.\.m2' -f .\backend\pom.xml spring-boot:run
```

项目根目录没有 `pom.xml`，因此运行 Maven 时必须用 `-f` 指向 `backend/pom.xml`。上面的命令使用项目内 `.m2` 缓存，避免本机默认 Maven 仓库缺少依赖；首次在其他电脑运行时，Maven 会下载依赖。

另开终端，在项目根目录执行：

```powershell
pnpm --dir .\frontend install
pnpm --dir .\frontend dev
```

打开前端地址，注册账号后会自动创建「我的知识库」，上传 TXT、Markdown 或文本型 PDF。文档先显示 `PENDING`，再变为 `PROCESSING` 和 `READY`；失败时显示原因并可重试。单文件上限 10 MB，扫描 PDF 的 OCR 尚未实现。

## 文档向量化

默认 `TINYRAG_EMBEDDING_PROVIDER=local` 生成 64 维测试向量，只用来验证异步处理链路。接真实 OpenAI 兼容服务时，在 `.env` 中将 `TINYRAG_EMBEDDING_PROVIDER` 和 `TINYRAG_SPRING_AI_EMBEDDING` 都改为 `openai`，填入 `TINYRAG_EMBEDDING_API_KEY`。使用其他兼容服务时，填写对应的 `TINYRAG_EMBEDDING_BASE_URL`、`TINYRAG_EMBEDDING_PATH`、`TINYRAG_EMBEDDING_MODEL` 和 `TINYRAG_EMBEDDING_REQUEST_DIMENSIONS`。`TINYRAG_EMBEDDING_DIMENSIONS` 用于校验返回向量的维度，设为 `0` 可自动识别。重启后端后生效。

后端默认每批发送 16 个分块，可通过 `TINYRAG_EMBEDDING_BATCH_SIZE` 调整。`TINYRAG_EMBEDDING_DIMENSIONS` 大于 0 时校验固定维度。设为 0 时按每篇文档首条向量的维度校验后续分块。此配置只做校验。

分块原文、文档与工作区 ID、序号、模型标识和 `vector` 类型的向量存于 PostgreSQL 的 `document_chunks`。可用 `vector_dims(embedding)` 查看实际维度。所有分块写入成功后，文档才更新为 `READY`。已有分块的模型标识保留为空，切换模型只影响新任务。已处理的旧文档需要删除并重新上传，才能用当前模型重新生成向量。

后端启动时自动读取项目根目录的 `.env`，包括在 IDEA 中直接运行 `TinyRagApplication`。系统环境变量优先于 `.env`。`.env.example` 是可提交的无密钥模板，真实 `.env` 已被 Git 忽略。

## 知识库问答

在 `.env` 设置 `TINYRAG_CHAT_PROVIDER=openai`，填写供应商支持的 `TINYRAG_CHAT_MODEL`，再重启后端。聊天与 Embedding 可共用 Key 和 Base URL。两者分开时配置 `TINYRAG_CHAT_API_KEY` 和 `TINYRAG_CHAT_BASE_URL`。如果 Base URL 已包含 `/v1`，将 `TINYRAG_CHAT_PATH` 改成 `/chat/completions`。

- **召回**。pgvector 按余弦距离精确取前 30 个候选，只搜索当前工作区已就绪且与问题向量模型、维度一致的分块。
- **重排**。对候选计算 BM25，保留小部分向量相似度作为排序信号，最多交给模型 5 段原文。没有合格候选时直接返回资料不足。
- **流式回答**。`/ws/chat` 首帧接收 `token`、`workspaceId` 和 `question`。服务端发送 `delta`、`references`、`done` 或 `error`。关闭连接可以停止生成。引用返回真实分块及其顺序号。

问答页会话当前保存在前端内存。采用真实语义检索前，需用相同的真实 Embedding 模型重新处理旧的本地测试文档。开发代理默认连 `http://localhost:8083`。使用其他端口时，可设 `TINYRAG_DEV_BACKEND` 并将前端地址加入 `TINYRAG_CHAT_ALLOWED_ORIGINS`。

目前的 Compose Kafka 为开发用单 broker、单分区、单副本。`acks=all` 在该配置下不提供跨 broker 的副本保障。

详细页面和演示说明见 [前端 README](frontend/README.md)。
