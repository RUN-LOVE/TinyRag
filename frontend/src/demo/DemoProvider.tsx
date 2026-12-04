import { useEffect, useState, type ReactNode } from 'react'
import { initialConversations, initialDocuments, initialWorkspaces } from './fixtures'
import type { ChatMessage, Conversation, DemoSession, KnowledgeDocument, UserRole, Workspace } from '../types'
import { DemoContext } from './context'

const STORAGE_PREFIX = 'tinyrag-demo-v1-'

function load<T>(key: string, fallback: T): T {
  try {
    const value = localStorage.getItem(STORAGE_PREFIX + key)
    return value ? JSON.parse(value) as T : fallback
  } catch {
    return fallback
  }
}

export function DemoProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<DemoSession | null>(() => load('session', null))
  const [workspaces, setWorkspaces] = useState<Workspace[]>(() => load('workspaces', initialWorkspaces))
  const [documents, setDocuments] = useState<KnowledgeDocument[]>(() => load('documents', initialDocuments))
  const [conversations, setConversations] = useState<Conversation[]>(() => load('conversations', initialConversations))

  useEffect(() => { localStorage.setItem(STORAGE_PREFIX + 'session', JSON.stringify(session)) }, [session])
  useEffect(() => { localStorage.setItem(STORAGE_PREFIX + 'workspaces', JSON.stringify(workspaces)) }, [workspaces])
  useEffect(() => { localStorage.setItem(STORAGE_PREFIX + 'documents', JSON.stringify(documents)) }, [documents])
  useEffect(() => { localStorage.setItem(STORAGE_PREFIX + 'conversations', JSON.stringify(conversations)) }, [conversations])

  function login(role: UserRole, name: string) {
    setSession({ role, name, email: role === 'admin' ? 'admin@tinyrag.dev' : 'demo@tinyrag.dev' })
  }

  function logout() { setSession(null) }

  function createWorkspace(name: string, description: string) {
    const id = crypto.randomUUID()
    setWorkspaces((current) => [{ id, name, description, memberCount: 1, updatedAt: '刚刚', accent: 'blue' }, ...current])
    return id
  }

  function finishDocument(documentId: string, chunkCount = 12) {
    window.setTimeout(() => {
      setDocuments((current) => current.map((document) => document.id === documentId ? { ...document, status: 'READY', chunks: chunkCount, description: '演示索引已就绪，真实解析将在后端接入后运行。' } : document))
    }, 2200)
  }

  function uploadDocument(workspaceId: string, file: File) {
    const kind = file.name.toLowerCase().endsWith('.pdf') ? 'PDF' : file.name.toLowerCase().endsWith('.md') ? 'MD' : 'TXT'
    const id = crypto.randomUUID()
    const document: KnowledgeDocument = {
      id, workspaceId, name: file.name, kind,
      size: file.size >= 1024 * 1024 ? (file.size / 1024 / 1024).toFixed(1) + ' MB' : Math.max(1, Math.ceil(file.size / 1024)) + ' KB',
      status: 'PROCESSING', chunks: 0, uploadedAt: '刚刚', description: '演示处理中，尚未调用真实解析和向量化服务。',
    }
    setDocuments((current) => [document, ...current])
    finishDocument(id, Math.max(4, Math.ceil(file.size / 5000)))
  }

  function retryDocument(documentId: string) {
    setDocuments((current) => current.map((document) => document.id === documentId ? { ...document, status: 'PROCESSING', description: '演示重新处理中。' } : document))
    finishDocument(documentId)
  }

  function deleteDocument(documentId: string) { setDocuments((current) => current.filter((document) => document.id !== documentId)) }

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

