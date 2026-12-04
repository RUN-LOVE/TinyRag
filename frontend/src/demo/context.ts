import { createContext, useContext } from 'react'
import type { ChatMessage, Conversation, DemoSession, KnowledgeDocument, UserRole, Workspace } from '../types'

export interface DemoContextValue {
  session: DemoSession | null
  workspaces: Workspace[]
  documents: KnowledgeDocument[]
  conversations: Conversation[]
  login: (role: UserRole, name: string) => void
  logout: () => void
  createWorkspace: (name: string, description: string) => string
  uploadDocument: (workspaceId: string, file: File) => void
  retryDocument: (documentId: string) => void
  deleteDocument: (documentId: string) => void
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
