import { useEffect, useState, type ReactNode } from 'react'
import { initialConversations } from './fixtures'
import { api, getToken, setToken } from '../api'
import type { ChatMessage, Conversation, DemoSession, KnowledgeDocument, Workspace } from '../types'
import { DemoContext } from './context'

type RemoteSession = DemoSession & { token: string }
type RemoteWorkspace = { id: string; name: string; description: string; memberCount: number }
type RemoteDocument = {
  id: string
  workspaceId: string
  name: string
  kind: KnowledgeDocument['kind']
  sizeBytes: number
  status: KnowledgeDocument['status']
  chunks: number
  errorMessage?: string
  uploadedAt: string
}

const SESSION_KEY = 'tinyrag-session'
const DOCUMENT_REFRESH_MS = 2000
const documentDescription = {
  PENDING: '等待异步处理',
  PROCESSING: '等待异步处理',
  READY: '解析与向量化已完成',
  FAILED: '处理失败',
}

function displayDocument(row: RemoteDocument): KnowledgeDocument {
  const size = row.sizeBytes >= 1024 * 1024
    ? `${(row.sizeBytes / 1024 / 1024).toFixed(1)} MB`
    : `${Math.max(1, Math.ceil(row.sizeBytes / 1024))} KB`
  const uploadedAt = row.uploadedAt === '刚刚' ? '刚刚' : new Date(row.uploadedAt).toLocaleString()

  return {
    id: row.id,
    workspaceId: row.workspaceId,
    name: row.name,
    kind: row.kind,
    size,
    status: row.status,
    chunks: row.chunks,
    uploadedAt,
    description: row.errorMessage || documentDescription[row.status],
  }
}

function displayWorkspace(row: RemoteWorkspace): Workspace {
  return { ...row, updatedAt: '最近', accent: 'blue' }
}

export function DemoProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<DemoSession | null>(() => {
    if (!getToken()) return null
    try {
      return JSON.parse(sessionStorage.getItem(SESSION_KEY) || 'null') as DemoSession | null
    } catch {
      return null
    }
  })
  const [workspaces, setWorkspaces] = useState<Workspace[]>([])
  const [documents, setDocuments] = useState<KnowledgeDocument[]>([])
  const [conversations, setConversations] = useState<Conversation[]>(initialConversations)

  async function refreshWorkspaceData() {
    const rows = await api<RemoteWorkspace[]>('/workspaces')
    setWorkspaces(rows.map(displayWorkspace))
    const groups = await Promise.all(
      rows.map((row) => api<RemoteDocument[]>(`/workspaces/${row.id}/documents`)),
    )
    setDocuments(groups.flat().map(displayDocument))
  }

  useEffect(() => {
    if (!session || !getToken()) return
    // 本地会话只用来恢复界面，后端会再次校验登录凭证。
    void api<DemoSession>('/auth/me')
      .then((user) => {
        setSession(user)
        return refreshWorkspaceData()
      })
      .catch(() => logout())

    // 保留上次加载的数据。短暂的轮询失败会在下一次刷新时重试。
    const timer = window.setInterval(() => {
      void refreshWorkspaceData().catch(() => undefined)
    }, DOCUMENT_REFRESH_MS)
    return () => window.clearInterval(timer)
    // 仅在登录用户变更时重新建立轮询。
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [session?.id])

  async function login(email: string, password: string, registerName?: string) {
    const authPath = registerName ? '/auth/register' : '/auth/login'
    const credentials = registerName ? { name: registerName, email, password } : { email, password }
    const result = await api<RemoteSession>(authPath, {
      method: 'POST',
      body: JSON.stringify(credentials),
    })
    setToken(result.token)
    const user: DemoSession = { id: result.id, name: result.name, email: result.email, role: result.role }
    sessionStorage.setItem(SESSION_KEY, JSON.stringify(user))
    setSession(user)
    await refreshWorkspaceData()
    return user
  }

  function logout() {
    // 先发出带凭证的撤销请求，本地会话即时清除。
    if (getToken()) {
      void api('/auth/logout', { method: 'POST' }).catch(() => undefined)
    }
    setToken(null)
    sessionStorage.removeItem(SESSION_KEY)
    setSession(null)
    setWorkspaces([])
    setDocuments([])
  }

  async function createWorkspace(name: string, description: string) {
    const row = await api<RemoteWorkspace>('/workspaces', { method: 'POST', body: JSON.stringify({ name, description }) })
    setWorkspaces((current) => [displayWorkspace(row), ...current])
    return row.id
  }

  async function uploadDocument(workspaceId: string, file: File) {
    const form = new FormData()
    form.append('file', file)
    const row = await api<RemoteDocument>(`/workspaces/${workspaceId}/documents`, {
      method: 'POST',
      body: form,
    })
    // 重复上传会返回已有文档，按 ID 替换当前列表项。
    setDocuments((current) => [displayDocument(row), ...current.filter((item) => item.id !== row.id)])
  }

  async function retryDocument(documentId: string) {
    const row = documents.find((item) => item.id === documentId)
    if (!row) return
    await api(`/workspaces/${row.workspaceId}/documents/${documentId}/retry`, { method: 'POST' })
    await refreshWorkspaceData()
  }

  async function deleteDocument(documentId: string) {
    const row = documents.find((item) => item.id === documentId)
    if (!row) return
    await api(`/workspaces/${row.workspaceId}/documents/${documentId}`, { method: 'DELETE' })
    setDocuments((current) => current.filter((document) => document.id !== documentId))
  }

  function createConversation(workspaceId: string) {
    const id = crypto.randomUUID()
    setConversations((current) => [{ id, workspaceId, title: '新对话', updatedAt: '刚刚', messages: [] }, ...current])
    return id
  }

  function appendMessage(conversationId: string, message: ChatMessage) {
    setConversations((current) => current.map((conversation) => conversation.id === conversationId ? {
      ...conversation,
      title: conversation.messages.length === 0 && message.role === 'user' ? message.content.slice(0, 20) : conversation.title,
      updatedAt: '刚刚', messages: [...conversation.messages, message],
    } : conversation))
  }

  function updateMessage(conversationId: string, messageId: string, content: string, references?: ChatMessage['references']) {
    setConversations((current) => current.map((conversation) => conversation.id === conversationId ? {
      ...conversation,
      updatedAt: '刚刚',
      messages: conversation.messages.map((message) => message.id === messageId ? { ...message, content, ...(references ? { references } : {}) } : message),
    } : conversation))
  }

  return <DemoContext.Provider value={{ session, workspaces, documents, conversations, login, logout, createWorkspace, uploadDocument, retryDocument, deleteDocument, createConversation, appendMessage, updateMessage }}>{children}</DemoContext.Provider>
}

