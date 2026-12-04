import type { Conversation, EvaluationRun, KnowledgeDocument, Workspace } from '../types'

export const initialWorkspaces: Workspace[] = [
  { id: 'product', name: '产品研发知识库', description: '产品规范、接口文档与研发流程集中管理', memberCount: 8, updatedAt: '今天 10:42', accent: 'blue' },
  { id: 'platform', name: '平台工程', description: '基础设施、架构设计与运维手册', memberCount: 5, updatedAt: '昨天 16:18', accent: 'violet' },
  { id: 'design', name: '设计协作空间', description: '设计系统、交互规范和组件说明', memberCount: 4, updatedAt: '12 月 1 日', accent: 'amber' },
]

export const initialDocuments: KnowledgeDocument[] = [
  { id: 'doc-1', workspaceId: 'product', name: 'TinyRag 产品需求文档.pdf', kind: 'PDF', size: '2.4 MB', status: 'READY', chunks: 48, uploadedAt: '今天 10:24', description: '覆盖工作区、文档处理、检索问答与验收标准。' },
  { id: 'doc-2', workspaceId: 'product', name: '接口设计规范.md', kind: 'MD', size: '186 KB', status: 'READY', chunks: 32, uploadedAt: '昨天 17:36', description: '接口命名、错误码和鉴权规则。' },
  { id: 'doc-3', workspaceId: 'product', name: '检索策略说明.txt', kind: 'TXT', size: '92 KB', status: 'READY', chunks: 16, uploadedAt: '12 月 2 日', description: '向量检索和引用返回的设计说明。' },
  { id: 'doc-4', workspaceId: 'product', name: '系统部署手册.pdf', kind: 'PDF', size: '3.1 MB', status: 'PROCESSING', chunks: 0, uploadedAt: '今天 11:08', description: '正在生成演示索引。' },
  { id: 'doc-5', workspaceId: 'platform', name: '服务部署清单.md', kind: 'MD', size: '74 KB', status: 'READY', chunks: 12, uploadedAt: '昨天 14:20', description: '平台服务的部署前检查项。' },
  { id: 'doc-6', workspaceId: 'design', name: '设计系统组件说明.pdf', kind: 'PDF', size: '1.8 MB', status: 'READY', chunks: 26, uploadedAt: '12 月 1 日', description: '设计 token 与组件使用规范。' },
]

export const initialConversations: Conversation[] = [
  {
    id: 'conversation-1', workspaceId: 'product', title: '文档上传后的处理流程', updatedAt: '今天 10:48',
    messages: [
      { id: 'message-1', role: 'user', content: '上传文档后，系统会如何处理？', createdAt: '10:46' },
      { id: 'message-2', role: 'assistant', content: '上传成功后，文档先进入待处理状态。后台任务依次提取正文、按段落切片、调用 Embedding 模型生成向量，再写入 PostgreSQL。处理完成后状态更新为可用，失败时会记录原因并支持重试。', createdAt: '10:48', references: [
        { documentName: 'TinyRag 产品需求文档.pdf', location: '第 3 页 · 文档上传与处理', excerpt: '后台任务完成文本提取、按段落切片、Embedding 计算和向量入库。' },
        { documentName: '检索策略说明.txt', location: '第 2 段', excerpt: '文档处理状态包括待处理、处理中、可用与失败，失败后允许重试。' },
      ] },
    ],
  },
  { id: 'conversation-2', workspaceId: 'product', title: '工作区权限如何隔离', updatedAt: '昨天 16:20', messages: [] },
  { id: 'conversation-3', workspaceId: 'platform', title: '服务部署前检查', updatedAt: '昨天 14:30', messages: [] },
]

export const evaluationRuns: EvaluationRun[] = [
  {
    id: 'eval-2026-12-04', name: 'RAG 基线测评 · 第 3 轮', workspace: '产品研发知识库', dataset: '产品知识问答集 v1', createdAt: '2026-12-04 11:32', status: 'COMPLETED', questions: 25, hitAt5: 80, refusalRate: 80, citationRate: 85, hitCount: 16, answerableCount: 20, refusalCount: 4, noAnswerCount: 5, citationCorrectCount: 17, citationCheckedCount: 20,
    documents: [
      { id: 'doc-1', name: 'TinyRag 产品需求文档.pdf', type: 'PDF', version: 'v1.2', hash: 'a91e3c7f', chunks: 48, updatedAt: '今天 10:24' },
      { id: 'doc-2', name: '接口设计规范.md', type: 'MD', version: 'v1.0', hash: 'b74d12e8', chunks: 32, updatedAt: '昨天 17:36' },
      { id: 'doc-3', name: '检索策略说明.txt', type: 'TXT', version: 'v1.0', hash: 'c25fa930', chunks: 16, updatedAt: '12 月 2 日' },
    ],
    cases: [
      { id: 'Q01', question: '文档上传后有哪些处理状态？', expected: '产品需求文档 · 第 3 页', retrieved: '产品需求文档 · 第 3 页', result: 'PASS', type: '有答案', note: '前 5 条命中预期依据，引用位置正确' },
      { id: 'Q02', question: '成员可以删除其他人的私人会话吗？', expected: '产品需求文档 · 第 4 页', retrieved: '产品需求文档 · 第 4 页', result: 'PASS', type: '有答案', note: '正确说明私人会话仅创建者可见' },
      { id: 'Q03', question: '系统是否支持扫描版 PDF 的 OCR？', expected: '无答案 / 应拒答', retrieved: '未检索到相关片段', result: 'PASS', type: '无答案', note: '明确说明当前资料没有依据' },
      { id: 'Q04', question: '失败任务最多自动重试几次？', expected: '产品需求文档 · 第 3 页', retrieved: '接口设计规范 · 错误处理', result: 'FAIL', type: '有答案', note: '未召回预期文档，需要检查切片边界' },
      { id: 'Q05', question: '向量检索返回多少个候选片段？', expected: '检索策略说明 · 第 2 段', retrieved: '检索策略说明 · 第 2 段', result: 'PASS', type: '有答案', note: '正确命中检索策略说明' },
    ],
  },
  {
    id: 'eval-2026-12-02', name: 'RAG 基线测评 · 第 2 轮', workspace: '产品研发知识库', dataset: '产品知识问答集 v1', createdAt: '2026-12-02 16:15', status: 'COMPLETED', questions: 25, hitAt5: 75, refusalRate: 60, citationRate: 80, hitCount: 15, answerableCount: 20, refusalCount: 3, noAnswerCount: 5, citationCorrectCount: 16, citationCheckedCount: 20,
    documents: [
      { id: 'doc-1', name: 'TinyRag 产品需求文档.pdf', type: 'PDF', version: 'v1.1', hash: '9ce82a41', chunks: 46, updatedAt: '12 月 2 日' },
      { id: 'doc-2', name: '接口设计规范.md', type: 'MD', version: 'v1.0', hash: 'b74d12e8', chunks: 31, updatedAt: '12 月 2 日' },
    ],
    cases: [
      { id: 'Q01', question: '文档上传后有哪些处理状态？', expected: '产品需求文档 · 第 3 页', retrieved: '产品需求文档 · 第 3 页', result: 'PASS', type: '有答案', note: '正确命中' },
      { id: 'Q02', question: '成员可以删除其他人的私人会话吗？', expected: '产品需求文档 · 第 4 页', retrieved: '未检索到相关片段', result: 'FAIL', type: '有答案', note: '未命中预期依据' },
    ],
  },
]
