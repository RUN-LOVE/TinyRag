# TinyRag

TinyRag 是面向小型研发团队的文档问答系统。项目需求、数据模型与两周里程碑见 [需求文档](docs/requirements.md)。

当前本地开发版已接入真实的注册登录、工作区、文档上传和 Kafka 异步处理。上传成功后后端保存文件及投递记录；后台将文档任务发到单分区 Kafka Topic，消费者使用 Tika 提取文本、切片、向量化并写入 PostgreSQL/pgvector。问答和平台管理端页面仍使用前端演示逻辑，尚未接入后端。

## 启动登录和上传链路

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

后端启动时自动读取项目根目录的 `.env`，包括在 IDEA 中直接运行 `TinyRagApplication`。系统环境变量优先于 `.env`。`.env.example` 是可提交的无密钥模板，真实 `.env` 已被 Git 忽略。当前尚未实现用户在网页中配置个人 Key；这里的 Key 仅供后端文档向量化使用。

目前的 Compose Kafka 为开发用单 broker、单分区、单副本。`acks=all` 在该配置下不提供跨 broker 的副本保障。

详细页面和演示说明见 [前端 README](frontend/README.md)。
