export type UserRole = 'admin' | 'owner' | 'member'

export interface DemoSession {
  id?: string
  name: string
  email: string
  role: UserRole
}

export interface Workspace {
  id: string
  name: string
  description: string
  memberCount: number
  role: 'owner' | 'member'
  updatedAt: string
  accent: string
}

export interface WorkspaceMember {
  id: string
  name: string
  emailHint: string
  role: Workspace['role']
}

export type DocumentStatus = 'PENDING' | 'READY' | 'PROCESSING' | 'FAILED'

export interface KnowledgeDocument {
  id: string
  workspaceId: string
  name: string
  kind: 'PDF' | 'MD' | 'TXT'
  size: string
  status: DocumentStatus
  chunks: number
  uploadedAt: string
  description: string
}

export interface ChatReference {
  number: number
  documentId: string
  documentName: string
  location: string
  excerpt: string
}

export interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  createdAt: string
  status: 'COMPLETE' | 'GENERATING' | 'FAILED' | 'STOPPED'
  statusMessage: string | null
  references: ChatReference[]
}

export interface Conversation {
  id: string
  workspaceId: string
  title: string
  createdAt: string
  updatedAt: string
}
