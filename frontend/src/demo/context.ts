import { createContext, useContext } from 'react'
import type { ChatMessage, Conversation, DemoSession, KnowledgeDocument, Workspace } from '../types'

export interface DemoContextValue {
  session: DemoSession | null
  workspaces: Workspace[]
  documents: KnowledgeDocument[]
  conversations: Conversation[]
  login: (email: string, password: string, registerName?: string) => Promise<DemoSession>
  logout: () => void
  createWorkspace: (name: string, description: string) => Promise<string>
  uploadDocument: (workspaceId: string, file: File) => Promise<void>
  retryDocument: (documentId: string) => Promise<void>
  deleteDocument: (documentId: string) => Promise<void>
  createConversation: (workspaceId: string) => string
  appendMessage: (conversationId: string, message: ChatMessage) => void
  updateMessage: (conversationId: string, messageId: string, content: string, references?: ChatMessage['references']) => void
}

export const DemoContext = createContext<DemoContextValue | null>(null)

export function useDemo() {
  const context = useContext(DemoContext)
  if (!context) throw new Error('useDemo must be used within DemoProvider')
  return context
}
