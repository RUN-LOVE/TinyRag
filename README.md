# TinyRag

TinyRag 是面向小型研发团队的文档问答系统。项目需求、数据模型与两周里程碑见 [需求文档](docs/requirements.md)。

TinyRag 支持工作区协作、文档异步入库、带引用的多轮问答、会话恢复和[自动化测评](docs/evaluation.md)。可查看[核心业务测试说明](tests/README.md)和[核心业务验收记录](docs/core-verification.md)。

## 自动化测评

启动服务后，在项目根目录运行 `.\tests\evaluate.ps1 -Check`，按提示登录本机平台管理员账号。脚本会创建独立工作区，上传测试语料，等待异步入库，逐题测评并导出 JSON。管理端 `/admin/evaluations` 可追查逐题排名、证据和历史文档快照。使用云端向量时，入库和问题向量化会消耗额度。仅显式加 `-Answers` 才调用聊天模型。

以下为 **本地 64 维字符哈希向量** 配合 PostgreSQL 和 pgvector 的回归结果。固定 50 题中 44 题有依据，另 6 题在检索模式跳过拒答判定。扩展语料加入 33 个干扰分块。在同一扩展语料上，向量取前 5 与先取 30 再重排相比，有 8 题的证据从前 5 之外进入前 5。

| 语料 | 检索方式 | Hit@5 | MRR@5 | 证据齐全题数 | 证据覆盖 |
| --- | --- | --- | --- | --- | --- |
| 6 块 | 全量 BM25 | 44/44 | 0.962 | 44/44 | 64/64 |
| 6 块 | 纯向量 | 44/44 | 0.708 | 42/44 | 62/64 |
| 6 块 | 混合检索 | 44/44 | 0.970 | 44/44 | 64/64 |
| 39 块 | 全量 BM25 | 44/44 | 0.962 | 44/44 | 64/64 |
| 39 块 | 纯向量 | 36/44 | 0.521 | 34/44 | 50/64 |
| 39 块 | 混合检索 | 44/44 | 0.977 | 44/44 | 64/64 |

小样本里全量 BM25 同样命中全部 44 题。此结果仅用于代码回归，无法推断线上检索表现或回答准确率。真实模型的拒答与引用质量尚待验收。详见[运行方法、指标定义和局限](docs/evaluation.md)。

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

拥有者在工作区总览的「成员管理」中输入已注册的用户名或邮箱。遇到同名用户时可改用邮箱。成员能查看文档、提问和查看自己的对话。只有拥有者可以添加或移除成员、上传、重试和删除文档。

## 分片上传和断点续传

本地 Compose 增加了 Redis 7.2（6381）和 MinIO（API 9010、控制台 9011），服务只绑定本机回环地址。已有环境在项目根目录执行 `docker compose up -d`，重新加载 Maven 依赖后重启后端。开发环境的默认值见 [.env.example](.env.example)，部署到共享环境时应配置独立的凭据和受限存储权限。

- 浏览器对不超过 512 KiB 的文件保留本地直传。更大的文件用 Web Crypto 计算 SHA-256，在 localhost 或 HTTPS 下按 512 KiB 分片，最多并发 4 个请求。整文件仍限制 10 MiB。
- 传输中可以暂停并继续。刷新页面或网络中断后，在同一账号、同一工作区重新选择原文件。服务器返回已保存的分片，只补传缺片。未完成会话从创建起保留 24 小时。Redis 位图丢失时需要重传，已登记的文档不受影响。
- PostgreSQL 保存上传会话，MinIO 保存临时分片和合并后的原文。每片校验大小与摘要，写入成功后才设置 Redis 位图。合并时锁定会话，按序读取，校验整文件大小、摘要和类型，再将文档与待投递记录一起提交。重复合并会返回已有文档。已完成会话保留 15 分钟供请求重试，后台每分钟分批清理过期分片。
- 文件传输分片与 RAG 文本切块彼此独立。当前合并在内存中完成，若调高 10 MiB 限制，需先改造流式合并、内容校验与解析流程。

## 解析和失败恢复

Kafka 消费者使用 PDFBox 按页提取 PDF，用 Markdown 的井号标题划分小节，用 Tika 解析 TXT。每块最多 800 个字符，同一页或小节内重叠 100 个字符。引用优先显示页码或标题。TXT 和没有位置的旧分块显示序号。

临时服务故障最多自动重试 2 次，分别延迟 2 秒、4 秒重新投递。超时任务与临时故障共用这个次数上限。默认每 30 秒扫描一次处理超过 900 秒的任务，可用 `TINYRAG_INGEST_SCAN_MS` 和 `TINYRAG_INGEST_TIMEOUT_SECONDS` 修改。过期消费者不能覆盖新结果。额度耗尽、无效向量、文件无正文等情况直接显示失败，修复原因后可以在文档列表点击「重试」。

### 平台管理员处理失败任务

文档进入 `FAILED` 时，同一事务记录失败阶段、原因、处理序号、自动重试次数、来源主题、分区和偏移量，并登记死信投递任务。Outbox 将文档 ID 和失败记录 ID 发到 `<业务主题>.DLT` 的原分区。浏览器查询 PostgreSQL 里的失败记录，投递确认后显示「死信已投递」。管理端回放依据数据库的失败记录，直接重读 Kafka 死信不会触发重试。旧版失败文档没有原消息坐标，标记为历史任务。

在管理端进入「失败任务」或打开 `/admin/failures`，查看待处理记录及全部历史。先排除故障，再点击「重新处理」。接口仅允许平台管理员访问。拥有者仍可在文档列表重试自己的失败文档。两条路径共用同一个处理序号和状态检查，避免重复排队。删除文档会级联清除相关失败记录。Kafka 仍为单 broker，主主题与死信主题各一个分区。扩容时死信主题应覆盖所有来源分区。

注册账号默认只有工作区权限。若需在自己的开发环境指定管理员，先注册并核对账号，再在 TinyRag 数据库对指定用户执行以下 SQL 并重新登录。不要给未经确认的账号授权。

```sql
UPDATE app_users SET role = 'admin' WHERE id = '<已核对的用户 ID>';
```

复现实验见 [续传与死信测试](tests/README.md#分片上传和失败回放)。工作区账号无权访问管理接口，重新处理可能再次产生模型用量。

## 文档向量化

默认 `TINYRAG_EMBEDDING_PROVIDER=local` 生成 64 维测试向量，只用来验证异步处理链路。接真实 OpenAI 兼容服务时，在 `.env` 中将 `TINYRAG_EMBEDDING_PROVIDER` 和 `TINYRAG_SPRING_AI_EMBEDDING` 都改为 `openai`，填入 `TINYRAG_EMBEDDING_API_KEY`。使用其他兼容服务时，填写对应的 `TINYRAG_EMBEDDING_BASE_URL`、`TINYRAG_EMBEDDING_PATH`、`TINYRAG_EMBEDDING_MODEL` 和 `TINYRAG_EMBEDDING_REQUEST_DIMENSIONS`。`TINYRAG_EMBEDDING_DIMENSIONS` 用于校验返回向量的维度，设为 `0` 可自动识别。重启后端后生效。

后端默认每批发送 16 个分块，可通过 `TINYRAG_EMBEDDING_BATCH_SIZE` 调整。`TINYRAG_EMBEDDING_DIMENSIONS` 大于 0 时校验固定维度。设为 0 时按每篇文档首条向量的维度校验后续分块。此配置只做校验。

分块原文、文档与工作区 ID、序号、模型标识和 `vector` 类型的向量存于 PostgreSQL 的 `document_chunks`。可用 `vector_dims(embedding)` 查看实际维度。所有分块写入成功后，文档才更新为 `READY`。已有分块的模型标识保留为空，切换模型只影响新任务。已处理的旧文档需要删除并重新上传，才能用当前模型重新生成向量。

后端启动时自动读取项目根目录的 `.env`，包括在 IDEA 中直接运行 `TinyRagApplication`。系统环境变量优先于 `.env`。`.env.example` 是可提交的无密钥模板，真实 `.env` 已被 Git 忽略。

### 火山方舟纯文本向量

在北京地域的方舟控制台进入「开通管理 → 模型 → 向量模型」，确认 Doubao-embedding-vision 251215 已开通。参见[方舟模型开通指南](https://docs.volcengine.com/docs/mongodb/getting-ark-api-key?lang=zh)。查询模型列表成功并不代表已开通推理服务。

在本机 `.env` 替换同名设置，并将 `TINYRAG_EMBEDDING_API_KEY` 设置为方舟密钥。聊天模型仍使用独立的聊天配置。

```dotenv
TINYRAG_EMBEDDING_PROVIDER=ark
TINYRAG_SPRING_AI_EMBEDDING=none
TINYRAG_EMBEDDING_BASE_URL=https://ark.cn-beijing.volces.com
TINYRAG_EMBEDDING_PATH=/api/v3/embeddings/multimodal
TINYRAG_EMBEDDING_MODEL=doubao-embedding-vision-251215
TINYRAG_EMBEDDING_REQUEST_DIMENSIONS=2048
TINYRAG_EMBEDDING_DIMENSIONS=2048
```

TinyRag 按[方舟多模态向量接口](https://docs.volcengine.com/docs/ark/multimodal-vectorization-api?lang=zh)提交纯文本，每个分块单独调用一次，使用 `data.embedding` 的稠密向量。文档与问题采用[不同的检索指令](https://docs.volcengine.com/docs/ark/vectorization?lang=zh)。如果收到 `ModelNotOpen`，请检查当前账号和模型开通状态。如果旧文本接口返回 `InvalidEndpointOrModel.NotFound`，请核对旧模型访问权限和已有推理接入点 ID。切换到新模型后需要重新向量化旧文档，即使维度相同也不能混用。

## 知识库问答

聊天与向量服务分别配置密钥。使用 DeepSeek 时，将以下设置放在根目录 `.env` 中，填入自己的聊天密钥并重启后端。已有项目从旧配置升级时也需显式填写 `TINYRAG_CHAT_API_KEY`。请勿将真实密钥提交到仓库。

```dotenv
TINYRAG_CHAT_PROVIDER=openai
TINYRAG_CHAT_MODEL=deepseek-v4-flash
TINYRAG_CHAT_BASE_URL=https://api.deepseek.com
TINYRAG_CHAT_PATH=/chat/completions
TINYRAG_CHAT_API_KEY=unused
SPRING_AI_OPENAI_CHAT_OPTIONS_REASONING_EFFORT=none
```

使用阿里云百炼 GLM 时，可将上面整组聊天设置替换成下列参数。此处是实测可用的北京地域兼容接口。将 `unused` 替换为本机密钥，保留 `TINYRAG_CHAT_PROVIDER=openai` 以启用兼容客户端。

```dotenv
TINYRAG_CHAT_PROVIDER=openai
TINYRAG_CHAT_MODEL=glm-5.2
TINYRAG_CHAT_BASE_URL=https://dashscope.aliyuncs.com
TINYRAG_CHAT_PATH=/compatible-mode/v1/chat/completions
TINYRAG_CHAT_API_KEY=unused
SPRING_APPLICATION_JSON={"spring.ai.openai.chat.options.extra-body":{"[enable_thinking]":false}}
```

[百炼 GLM-5.2](https://help.aliyun.com/zh/model-studio/glm) 默认开启思考。上面的配置通过 Spring AI 发送布尔参数 `enable_thinking=false`，让追问改写和流式回答直接输出正文。切换到 GLM 时请移除 DeepSeek 的 `SPRING_AI_OPENAI_CHAT_OPTIONS_REASONING_EFFORT`。若已有 `SPRING_APPLICATION_JSON`，将该字段合并到现有 JSON 中。

百炼按模型分别计算免费额度。GLM 可用时，向量模型仍有可能返回 `AllocationQuota.FreeTierOnly`。可在[百炼免费额度说明](https://help.aliyun.com/zh/model-studio/new-free-quota)查看额度查询与用完即停的设置方法。

本机暂时无法使用云端向量模型时，可在测试环境把 `TINYRAG_EMBEDDING_PROVIDER`、`TINYRAG_SPRING_AI_EMBEDDING` 和 `TINYRAG_EMBEDDING_DIMENSIONS` 分别设为 `local`、`none` 和 `0`。该模式只用于验证流程。不同模型的向量不能混用。

- **追问**。首轮直接检索。已有历史时，取当前私人会话最近 3 轮已完成的问答，每轮最多取问题 500 字和回答 800 字。模型额外调用一次，将追问改写为独立的检索问题。改写超时、空白或格式异常时回退到原问题。会话保存原始提问，历史回答仅用于理解指代。
- **召回**。pgvector 按余弦距离精确取前 30 个候选，只搜索当前工作区已就绪且与问题向量模型、维度一致的分块。
- **重排**。对候选计算 BM25，保留小部分向量相似度作为排序信号，最多交给模型 5 段原文。没有合格候选时直接返回资料不足。
- **流式回答**。`/ws/chat` 首帧接收 `token`、`workspaceId`、可选的 `conversationId` 和 `question`。服务端保存问题后发送 `accepted`，再逐步发送 `delta`。完整回答和引用写入后发送 `references` 与 `done`，失败时发送 `error`。关闭连接可以停止生成。
- **会话历史**。会话、消息和每条回答所用的引用快照保存在 PostgreSQL。刷新后，问答页通过 HTTP 读取当前用户在工作区创建的会话和消息。失败或停止时保留提问和状态。

采用真实语义检索前，需用相同的真实 Embedding 模型重新处理旧的本地测试文档。开发代理默认连 `http://localhost:8083`。使用其他端口时，可设 `TINYRAG_DEV_BACKEND` 并将前端地址加入 `TINYRAG_CHAT_ALLOWED_ORIGINS`。

目前的 Compose Kafka 为开发用单 broker、单分区、单副本。`acks=all` 在该配置下不提供跨 broker 的副本保障。

详细页面和演示说明见 [前端 README](frontend/README.md)。
