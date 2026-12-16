import { useEffect, useRef, useState, type KeyboardEvent } from 'react'
import { Link, useParams, useSearchParams } from 'react-router-dom'
import {
  ArrowUp, BookOpenText, ChevronRight, CircleStop, FileText,
  MessageSquareText, Plus, Quote, Search, Sparkles, X,
} from 'lucide-react'
import { api } from '../api'
import { streamAnswer, type AcceptedTurn } from '../chatSocket'
import { useDemo } from '../demo/context'
import type { ChatMessage, ChatReference, Conversation, Workspace } from '../types'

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
  const { documents } = useDemo()
  const [parameters, setParameters] = useSearchParams()
  const readyCount = documents.filter((item) => item.workspaceId === workspace.id && item.status === 'READY').length
  const [conversations, setConversations] = useState<Conversation[] | null>(null)
  const [history, setHistory] = useState<Record<string, ChatMessage[]>>({})
  const [reload, setReload] = useState(0)
  const [listError, setListError] = useState<string | null>(null)
  const [historyError, setHistoryError] = useState<{ id: string; message: string } | null>(null)
  const [requestError, setRequestError] = useState<string | null>(null)
  const [input, setInput] = useState('')
  const [search, setSearch] = useState('')
  const [streaming, setStreaming] = useState(false)
  const [creating, setCreating] = useState(false)
  const [preview, setPreview] = useState<ChatReference | null>(null)
  const [showReferences, setShowReferences] = useState(true)
  const request = useRef<{ close: () => void; markStopped: () => void } | null>(null)
  const creation = useRef<AbortController | null>(null)
  const bottom = useRef<HTMLDivElement>(null)
  const selectedId = parameters.get('conversation')
  const activeConversation = conversations?.find((item) => item.id === selectedId) ?? conversations?.[0]
  const activeId = activeConversation?.id
  const cachedMessages = activeId ? history[activeId] : undefined
  const messages = cachedMessages ?? []
  const loadingHistory = conversations === null || (activeId !== undefined && cachedMessages === undefined)
  const visibleHistoryError = listError ?? (historyError?.id === activeId ? historyError?.message : null)
  const endpoint = '/workspaces/' + workspace.id + '/conversations'

  useEffect(() => {
    const controller = new AbortController()
    void api<Conversation[]>(endpoint, { signal: controller.signal }).then((rows) => {
      if (controller.signal.aborted) return
      setConversations(rows)
      setListError(null)
    }).catch((error: unknown) => {
      if (!controller.signal.aborted) setListError(errorText(error, '无法加载会话列表。'))
    })
    return () => controller.abort()
  }, [endpoint, reload])

  useEffect(() => {
    if (!activeId || cachedMessages !== undefined) return
    const controller = new AbortController()
    void api<ChatMessage[]>(endpoint + '/' + activeId + '/messages', { signal: controller.signal }).then((rows) => {
      if (controller.signal.aborted) return
      setHistory((current) => current[activeId] ? current : { ...current, [activeId]: rows })
      setHistoryError(null)
    }).catch((error: unknown) => {
      if (!controller.signal.aborted) setHistoryError({ id: activeId, message: errorText(error, '无法加载会话消息。') })
    })
    return () => controller.abort()
  }, [endpoint, activeId, cachedMessages, reload])

  useEffect(() => {
    bottom.current?.scrollIntoView({ behavior: 'smooth' })
  }, [cachedMessages])
  useEffect(() => () => {
    request.current?.close()
    request.current = null
    creation.current?.abort()
  }, [])

  function stop() {
    request.current?.close()
    request.current?.markStopped()
    request.current = null
    setStreaming(false)
  }

  function selectConversation(id: string) {
    stop()
    setSelectedConversation(id)
    setPreview(null)
    setRequestError(null)
  }

  function setSelectedConversation(id: string) {
    setParameters((current) => {
      const next = new URLSearchParams(current)
      next.set('conversation', id)
      return next
    }, { replace: true })
  }

  function rememberConversation(conversation: Conversation) {
    setConversations((current) => [conversation, ...(current ?? []).filter((item) => item.id !== conversation.id)])
  }

  async function createConversation() {
    if (creation.current) return
    stop()
    setCreating(true)
    setRequestError(null)
    const controller = new AbortController()
    creation.current = controller
    try {
      const conversation = await api<Conversation>(endpoint, { method: 'POST', signal: controller.signal })
      if (controller.signal.aborted) return
      rememberConversation(conversation)
      setHistory((current) => ({ ...current, [conversation.id]: [] }))
      selectConversation(conversation.id)
    } catch (error) {
      if (!controller.signal.aborted) setRequestError(errorText(error, '新建对话失败。'))
    } finally {
      if (!controller.signal.aborted) {
        creation.current = null
        setCreating(false)
      }
    }
  }

  function send() {
    const question = input.trim()
    if (!question || request.current || loadingHistory || creation.current || visibleHistoryError) return
    setInput('')
    setPreview(null)
    setRequestError(null)
    setStreaming(true)

    // 以服务端确认的消息 ID 更新回答。刷新后仍可读取同一组消息。
    let turn: AcceptedTurn | null = null
    let answer = ''
    function updateReply(update: Partial<ChatMessage>) {
      if (!turn) return
      const { conversation, reply } = turn
      setHistory((current) => ({
        ...current,
        [conversation.id]: (current[conversation.id] ?? []).map((message) =>
          message.id === reply.id ? { ...message, ...update } : message),
      }))
    }

    function finish() {
      request.current = null
      setStreaming(false)
    }
    function fail(message: string) {
      if (turn) {
        updateReply({ content: '', references: [], status: 'FAILED', statusMessage: message })
      } else {
        setInput((current) => current || question)
        setRequestError(message)
      }
      finish()
    }

    try {
      const close = streamAnswer(workspace.id, activeId ?? null, question, {
        accepted: (accepted) => {
          turn = accepted
          const { conversation, question: savedQuestion, reply } = accepted
          rememberConversation(conversation)
          setHistory((current) => ({
            ...current,
            [conversation.id]: [...(current[conversation.id] ?? []), savedQuestion, reply],
          }))
          setSelectedConversation(conversation.id)
        },
        delta: (text) => {
          answer += text
          updateReply({ content: answer })
        },
        references: (references) => updateReply({ references }),
        done: () => {
          updateReply({ status: 'COMPLETE' })
          finish()
        },
        error: fail,
      })
      request.current = {
        close,
        markStopped: () => updateReply({ content: '', references: [], status: 'STOPPED', statusMessage: '已停止生成。' }),
      }
    } catch (error) {
      fail(errorText(error, '无法连接问答服务。'))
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
          <button className="icon-button solid" onClick={() => void createConversation()} disabled={creating || conversations === null} title="新建对话">
            <Plus size={18} />
          </button>
        </div>
        <div className="search-field rail-search">
          <Search size={16} />
          <input value={search} onChange={(event) => setSearch(event.target.value)} placeholder="搜索会话" />
        </div>
        <div className="conversation-list">
          {(conversations ?? []).filter((item) => item.title.includes(search)).map((item) => (
            <button key={item.id} className={'conversation-item' + (activeId === item.id ? ' active' : '')}
              onClick={() => selectConversation(item.id)}>
              <MessageSquareText size={17} />
              <span><strong>{item.title}</strong><small>{displayTime(item.updatedAt)}</small></span>
            </button>
          ))}
          {conversations?.length === 0 && <p className="rail-empty">开始你的第一次提问</p>}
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
          {visibleHistoryError ? (
            <div className="chat-welcome" role="alert">
              <p>{visibleHistoryError}</p>
              <button className="text-button" onClick={() => {
                setListError(null)
                setHistoryError(null)
                setReload((value) => value + 1)
              }}>重新加载</button>
            </div>
          ) : loadingHistory ? (
            <div className="chat-welcome" role="status">正在加载会话…</div>
          ) : messages.length === 0 ? (
            <div className="chat-welcome">
              <div className="welcome-symbol"><Sparkles size={28} /></div>
              <h1>你好，想了解什么？</h1>
              <p>向 {workspace.name} 中的文档提问。</p>
            </div>
          ) : (
            <div className="message-list">
              {messages.map((message) => (
                <Message key={message.id} message={message}
                  generating={streaming && message.id === latestAnswer?.id} onReference={openReference} />
              ))}
              <div ref={bottom} />
            </div>
          )}
        </div>
        <div className="composer-wrap">
          {requestError && <p role="alert">{requestError}</p>}
          <div className="composer">
            <textarea value={input} maxLength={2000} onChange={(event) => setInput(event.target.value)}
              onKeyDown={onKeyDown} placeholder="向知识库提问，按 Enter 发送…" rows={2} />
            <div className="composer-bottom">
              <span><BookOpenText size={15} /> {workspace.name}</span>
              {streaming ? (
                <button className="send-button stop" onClick={stop} title="停止生成"><CircleStop size={18} /></button>
              ) : (
                <button className="send-button" onClick={send}
                  disabled={!input.trim() || loadingHistory || creating || Boolean(visibleHistoryError)}
                  title="发送问题"><ArrowUp size={18} /></button>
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

function errorText(error: unknown, fallback: string) {
  return error instanceof Error ? error.message : fallback
}

function displayTime(value: string) {
  return new Date(value).toLocaleString()
}

function Message({ message, generating, onReference }: {
  message: ChatMessage
  generating: boolean
  onReference: OpenReference
}) {
  const assistant = message.role === 'assistant'
  const references = message.references
  return (
    <div className={'message ' + message.role}>
      <div className="message-avatar">{assistant ? <Sparkles size={17} /> : '我'}</div>
      <div className="message-body">
        <div className="message-meta"><strong>{assistant ? 'TinyRag' : '你'}</strong><span>{displayTime(message.createdAt)}</span></div>
        <div className="message-content">
          {assistant && message.content ? message.content.split(/(\[[0-9]+\])/).map((part, index) => {
            const reference = references.find((item) => '[' + item.number + ']' === part)
            return reference
              ? <button key={index} className="text-button" onClick={() => onReference(reference)}>{part}</button>
              : part
          }) : message.content || message.statusMessage || (
            generating && message.status === 'GENERATING'
              ? <span className="typing-dots">正在整理文档依据…</span>
              : '回答未完成。'
          )}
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
