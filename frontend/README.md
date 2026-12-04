# TinyRag 前端

React + TypeScript + Vite 构建的 TinyRag 页面骨架。当前阶段使用本地模拟数据展示页面与交互，尚未连接认证、文档处理、RAG 问答或测评后端。

## 本地运行

需要 Node.js 和 pnpm。

```bash
pnpm install
pnpm dev
```

访问终端显示的本地地址。`pnpm build` 执行 TypeScript 检查并生成生产包；`pnpm lint` 检查代码风格。

## 页面

| 路由 | 内容 |
| --- | --- |
| `/login`、`/register` | 演示登录和注册表单 |
| `/workspaces` | 工作区列表与新建 |
| `/workspaces/:workspaceId/documents` | 文档列表、上传、状态、详情、删除 |
| `/workspaces/:workspaceId/chat` | 会话、模拟流式回答和引用预览 |
| `/admin/evaluations` | 平台管理员测评记录、指标、逐题结果、参与文档 |

登录页提供团队账号和平台管理员两个演示入口。模拟数据保存在浏览器 `localStorage`，可以清除站点数据恢复初始状态。演示登录仅供页面验证，不能作为真实鉴权；后端接入时服务端必须校验平台管理员和工作区权限。

## 目录

- `src/pages/`：各业务页面
- `src/demo/fixtures.ts`：初始演示数据
- `src/demo/DemoProvider.tsx`：演示状态和交互
- `src/types.ts`：前端数据类型
- `src/App.tsx`：路由、普通工作台布局和管理端布局
- `src/index.css`：页面样式与响应式规则

后端接入时，以统一 API 层替换 `src/demo/` 中的数据操作。测评接口和历史文档快照的约定见 [需求文档](../docs/requirements.md)。
