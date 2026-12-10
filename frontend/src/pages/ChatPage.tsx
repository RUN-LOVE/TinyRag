import { useEffect, useRef, useState, type KeyboardEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import {
  ArrowUp, BookOpenText, ChevronRight, CircleStop, FileText,
  MessageSquareText, Plus, Quote, Search, Sparkles, X,
} from 'lucide-react'
import { streamAnswer } from '../chatSocket'
import { useDemo } from '../demo/context'
import type { ChatMessage, ChatReference, Workspace } from '../types'

type OpenReference = (reference: ChatReference) => void

export function ChatPage() {
  const { workspaceId = '' } = useParams()
  const { workspaces } = useDemo()
  const workspace = workspaces.find((item) => item.id === workspaceId)
  if (!workspace) {
    return <div className="page-container empty-page"><h1>工作区不存在</h1><Link to="/workspaces">返回工作区</Link></div>
  }
  return <WorkspaceChat key={workspace.id} workspace={workspace} />
}

function WorkspaceChat({ workspace }: { workspace: Workspace }) {
  const { documents, conversations, createConversation, appendMessage, updateMessage } = useDemo()
  const readyCount = documents.filter((item) => item.workspaceId === workspace.id && item.status === 'READY').length
  const workspaceConversations = conversations.filter((item) => item.workspaceId === workspace.id)
  const [activeId, setActiveId] = useState<string | null>(workspaceConversations[0]?.id ?? null)
  const [input, setInput] = useState('')
  const [search, setSearch] = useState('')
  const [streaming, setStreaming] = useState(false)
  const [preview, setPreview] = useState<ChatReference | null>(null)
  const [showReferences, setShowReferences] = useState(true)
  const request = useRef<{ close: () => void; markStopped: () => void } | null>(null)
  const bottom = useRef<HTMLDivElement>(null)
  const activeConversation = workspaceConversations.find((item) => item.id === activeId)
  const messages = activeConversation?.messages ?? []

  useEffect(() => { bottom.current?.scrollIntoView({ behavior: 'smooth' }) }, [activeConversation?.messages])
  useEffect(() => () => {
    request.current?.close()
    request.current?.markStopped()
    request.current = null
  }, [])

  function stop() {
    request.current?.close()
    request.current?.markStopped()
    request.current = null
    setStreaming(false)
  }

  function selectConversation(id: string) {
    stop()
    setActiveId(id)
    setPreview(null)
  }

  function send() {
    const question = input.trim()
    if (!question || request.current) return

    const conversationId = activeId ?? createConversation(workspace.id)
    const answerId = crypto.randomUUID()
    setActiveId(conversationId)
    setInput('')
    setPreview(null)
    setStreaming(true)
    appendMessage(conversationId, { id: crypto.randomUUID(), role: 'user', content: question, createdAt: '刚刚' })
    appendMessage(conversationId, { id: answerId, role: 'assistant', content: '', createdAt: '刚刚' })

    // 每次提问累积自己的增量。切换工作区或停止时会关闭对应的连接。
    let answer = ''
    function finish() {
      request.current = null
      setStreaming(false)
    }
    function fail(message: string) {
      updateMessage(conversationId, answerId, answer ? answer + '\n\n' + message : message)
      finish()
    }

    try {
      const close = streamAnswer(workspace.id, question, {
        delta: (text) => {
          answer += text
          updateMessage(conversationId, answerId, answer)
        },
        references: (references) => updateMessage(conversationId, answerId, answer, references),
        done: finish,
        error: fail,
      })
      request.current = {
        close,
        markStopped: () => updateMessage(conversationId, answerId, answer ? answer + '\n\n已停止生成。' : '已停止生成。'),
      }
    } catch (error) {
      fail(error instanceof Error ? error.message : '无法连接问答服务。')
    }
  }

  function onKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault()
      send()
    }
  }

  function openReference(reference: ChatReference) {
    setPreview(reference)
    setShowReferences(true)
  }

  const latestAnswer = messages.findLast((message) => message.role === 'assistant')

  return (
    <div className="chat-shell">
      <aside className="conversation-rail">
        <div className="conversation-rail-head">
          <h2>会话</h2>
          <button className="icon-button solid" onClick={() => selectConversation(createConversation(workspace.id))} title="新建对话">
            <Plus size={18} />
          </button>
        </div>
        <div className="search-field rail-search">
          <Search size={16} />
          <input value={search} onChange={(event) => setSearch(event.target.value)} placeholder="搜索会话" />
        </div>
        <div className="conversation-list">
          {workspaceConversations.filter((item) => item.title.includes(search)).map((item) => (
            <button key={item.id} className={'conversation-item' + (activeId === item.id ? ' active' : '')}
              onClick={() => selectConversation(item.id)}>
              <MessageSquareText size={17} />
              <span><strong>{item.title}</strong><small>{item.updatedAt}</small></span>
            </button>
          ))}
          {workspaceConversations.length === 0 && <p className="rail-empty">开始你的第一次提问</p>}
        </div>
        <div className="rail-bottom"><Sparkles size={16} /> 已处理 {readyCount} 份文档</div>
      </aside>

      <div className="chat-main">
        <div className="chat-top">
          <div><strong>{activeConversation?.title ?? '新对话'}</strong><span>{workspace.name}</span></div>
          <button className="icon-button refs-toggle" onClick={() => setShowReferences(!showReferences)} title="切换引用面板">
            <Quote size={18} />
          </button>
        </div>
        <div className="messages-area">
          {messages.length === 0 ? (
            <div className="chat-welcome">
              <div className="welcome-symbol"><Sparkles size={28} /></div>
              <h1>你好，想了解什么？</h1>
              <p>向 {workspace.name} 中的文档提问。</p>
            </div>
          ) : (
            <div className="message-list">
              {messages.map((message) => <Message key={message.id} message={message} onReference={openReference} />)}
              <div ref={bottom} />
            </div>
          )}
        </div>
        <div className="composer-wrap">
          <div className="composer">
            <textarea value={input} maxLength={2000} onChange={(event) => setInput(event.target.value)}
              onKeyDown={onKeyDown} placeholder="向知识库提问，按 Enter 发送…" rows={2} />
            <div className="composer-bottom">
              <span><BookOpenText size={15} /> {workspace.name}</span>
              {streaming ? (
                <button className="send-button stop" onClick={stop} title="停止生成"><CircleStop size={18} /></button>
              ) : (
                <button className="send-button" onClick={send} disabled={!input.trim()} title="发送问题"><ArrowUp size={18} /></button>
              )}
            </div>
          </div>
        </div>
      </div>

      {showReferences && (
        <ReferencesPanel references={latestAnswer?.references ?? []} selected={preview}
          onClose={() => setShowReferences(false)} onReference={openReference} />
      )}
    </div>
  )
}

function Message({ message, onReference }: { message: ChatMessage; onReference: OpenReference }) {
  const assistant = message.role === 'assistant'
  const references = message.references ?? []
  return (
    <div className={'message ' + message.role}>
      <div className="message-avatar">{assistant ? <Sparkles size={17} /> : '我'}</div>
      <div className="message-body">
        <div className="message-meta"><strong>{assistant ? 'TinyRag' : '你'}</strong><span>{message.createdAt}</span></div>
        <div className="message-content">
          {assistant && message.content ? message.content.split(/(\[[0-9]+\])/).map((part, index) => {
            const reference = references.find((item) => '[' + item.number + ']' === part)
            return reference
              ? <button key={index} className="text-button" onClick={() => onReference(reference)}>{part}</button>
              : part
          }) : message.content || <span className="typing-dots">正在整理文档依据…</span>}
        </div>
        {references.length > 0 && (
          <div className="message-references">
            <span>引用来源</span>
            {references.map((reference) => (
              <button key={reference.number} onClick={() => onReference(reference)}>
                <FileText size={15} /> [{reference.number}] {reference.documentName} <ChevronRight size={14} />
              </button>
            ))}
          </div>
        )}
      </div>
    </div>
  )
}

function ReferencesPanel({
  references, selected, onClose, onReference,
}: {
  references: ChatReference[]
  selected: ChatReference | null
  onClose: () => void
  onReference: OpenReference
}) {
  return (
    <aside className="references-panel">
      <div className="references-head">
        <h2>引用与来源</h2>
        <button className="icon-button" onClick={onClose} title="关闭引用面板"><X size={18} /></button>
      </div>
      {selected ? (
        <div className="reference-detail">
          <div className="source-number">来源 [{selected.number}]</div>
          <div className="source-document"><FileText size={18} /><strong>{selected.documentName}</strong></div>
          <span className="source-location">{selected.location}</span>
          <blockquote>{selected.excerpt}</blockquote>
        </div>
      ) : references.length > 0 ? references.map((reference) => (
        <button className="reference-card" key={reference.number} onClick={() => onReference(reference)}>
          <span className="source-number">来源 [{reference.number}]</span>
          <strong>{reference.documentName}</strong>
          <span>{reference.location}</span>
          <p>{reference.excerpt}</p>
        </button>
      )) : (
        <div className="reference-empty"><BookOpenText size={25} /><strong>尚无引用</strong></div>
      )}
    </aside>
  )
}
