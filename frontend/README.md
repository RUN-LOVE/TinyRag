# TinyRag 前端

React + TypeScript + Vite 构建的 TinyRag 工作台。注册登录、工作区和文档管理已接入后端 API，知识问答使用 WebSocket。管理端测评目前为演示页面。

## 本地运行

先按照[项目 README](../README.md)启动 PostgreSQL、Kafka 和后端，再执行：

```bash
pnpm install
pnpm dev
```

Vite 将 `/api` 请求代理到 `http://localhost:8083`。访问终端显示的本地地址，注册账号后即可上传文档。`pnpm build` 会执行 TypeScript 检查并生成生产包。

## 页面

| 路由 | 当前实现 |
| --- | --- |
| `/login`、`/register` | 后端注册、登录和退出 |
| `/workspaces` | 读取和新建工作区，拥有者按用户名或注册邮箱管理成员 |
| `/workspaces/:workspaceId/documents` | 上传、状态轮询、失败重试和删除 |
| `/workspaces/:workspaceId/chat` | 混合检索、多轮追问、流式问答和分块引用。刷新后可恢复会话，点击引用查看原文及页码、标题或分块序号 |
| `/admin/evaluations` | 演示页面，尚未连接管理端接口 |

登录令牌保存在浏览器 `sessionStorage`；关闭浏览器会清除本地令牌。文档列表每 2 秒刷新一次，用于显示异步处理状态。
