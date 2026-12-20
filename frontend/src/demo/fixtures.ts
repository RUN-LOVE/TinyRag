import type { KnowledgeDocument, Workspace } from '../types'

export const initialWorkspaces: Workspace[] = [
  { id: 'product', name: '产品研发知识库', description: '产品规范、接口文档与研发流程集中管理', memberCount: 8, role: 'owner', updatedAt: '今天 10:42', accent: 'blue' },
  { id: 'platform', name: '平台工程', description: '基础设施、架构设计与运维手册', memberCount: 5, role: 'member', updatedAt: '昨天 16:18', accent: 'violet' },
  { id: 'design', name: '设计协作空间', description: '设计系统、交互规范和组件说明', memberCount: 4, role: 'member', updatedAt: '12 月 1 日', accent: 'amber' },
]

export const initialDocuments: KnowledgeDocument[] = [
  { id: 'doc-1', workspaceId: 'product', name: 'TinyRag 产品需求文档.pdf', kind: 'PDF', size: '2.4 MB', status: 'READY', chunks: 48, uploadedAt: '今天 10:24', description: '覆盖工作区、文档处理、检索问答与验收标准。' },
  { id: 'doc-2', workspaceId: 'product', name: '接口设计规范.md', kind: 'MD', size: '186 KB', status: 'READY', chunks: 32, uploadedAt: '昨天 17:36', description: '接口命名、错误码和鉴权规则。' },
  { id: 'doc-3', workspaceId: 'product', name: '检索策略说明.txt', kind: 'TXT', size: '92 KB', status: 'READY', chunks: 16, uploadedAt: '12 月 2 日', description: '向量检索和引用返回的设计说明。' },
  { id: 'doc-4', workspaceId: 'product', name: '系统部署手册.pdf', kind: 'PDF', size: '3.1 MB', status: 'PROCESSING', chunks: 0, uploadedAt: '今天 11:08', description: '正在生成演示索引。' },
  { id: 'doc-5', workspaceId: 'platform', name: '服务部署清单.md', kind: 'MD', size: '74 KB', status: 'READY', chunks: 12, uploadedAt: '昨天 14:20', description: '平台服务的部署前检查项。' },
  { id: 'doc-6', workspaceId: 'design', name: '设计系统组件说明.pdf', kind: 'PDF', size: '1.8 MB', status: 'READY', chunks: 26, uploadedAt: '12 月 1 日', description: '设计 token 与组件使用规范。' },
]
