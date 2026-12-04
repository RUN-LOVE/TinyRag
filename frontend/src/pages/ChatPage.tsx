import { useEffect, useRef, useState, type KeyboardEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import { ArrowUp, BookOpenText, ChevronRight, CircleStop, FileText, MessageSquareText, Plus, Quote, Search, Sparkles, X } from 'lucide-react'
import { useDemo } from '../demo/context'
import type { ChatReference } from '../types'

const exampleQuestions = ['上传文档后，系统如何处理？', '不同工作区的数据如何隔离？', '回答中的引用从哪里来？']

export function ChatPage() {
  const { workspaceId = '' } = useParams()
  const { workspaces, documents, conversations, createConversation, appendMessage, updateMessage } = useDemo()
  const workspace = workspaces.find((item) => item.id === workspaceId)
  const readyDocs = documents.filter((document) => document.workspaceId === workspaceId && document.status === 'READY')
  const workspaceConversations = conversations.filter((item) => item.workspaceId === workspaceId)
  const [activeId, setActiveId] = useState<string | null>(() => workspaceConversations[0]?.id ?? null)
  const [input, setInput] = useState('')
  const [search, setSearch] = useState('')
  const [streaming, setStreaming] = useState(false)
  const [preview, setPreview] = useState<ChatReference | null>(null)
  const [showReferences, setShowReferences] = useState(true)
  const interval = useRef<number | null>(null)
  const bottomRef = useRef<HTMLDivElement>(null)
  const activeConversation = workspaceConversations.find((item) => item.id === activeId)

  useEffect(() => { bottomRef.current?.scrollIntoView({ behavior: 'smooth' }) }, [activeConversation?.messages])
  useEffect(() => () => { if (interval.current) window.clearInterval(interval.current) }, [])

  function newConversation() {
    if (interval.current) window.clearInterval(interval.current)
    setStreaming(false)
    const id = createConversation(workspaceId)
    setActiveId(id)
    setPreview(null)
  }

  function send(question = input) {
    const text = question.trim()
    if (!text || streaming) return
    const conversationId = activeId ?? createConversation(workspaceId)
    if (!activeId) setActiveId(conversationId)
    appendMessage(conversationId, { id: crypto.randomUUID(), role: 'user', content: text, createdAt: '刚刚' })
    const answerId = crypto.randomUUID()
    appendMessage(conversationId, { id: answerId, role: 'assistant', content: '', createdAt: '刚刚' })
    setInput('')
    setStreaming(true)
    const noAnswer = readyDocs.length === 0 || /扫描|ocr|天气|股价|明天/.test(text.toLowerCase())
    const answer = noAnswer
      ? '当前知识库没有足够依据回答这个问题。你可以补充相关文档后再试。'
      : text.includes('权限') || text.includes('隔离')
        ? 'TinyRag 在访问工作区资源时验证成员身份，并在向量检索查询中加入工作区条件。这样回答只会使用当前工作区的文档片段。[1]'
        : text.includes('引用')
          ? '回答中的引用来自本次检索命中的文档片段。系统保存文档名称与来源位置，便于打开原文核对。[1]'
          : '文档上传后会进入处理队列，系统依次提取正文、按段落切片、生成向量并写入索引。处理完成后即可参与知识问答；失败任务会保留原因并允许重试。[1]'
    const references: ChatReference[] = noAnswer ? [] : [{ documentName: readyDocs[0].name, location: readyDocs[0].kind === 'PDF' ? '第 3 页 · 处理流程' : '文档说明', excerpt: readyDocs[0].description }]
    let index = 0
    interval.current = window.setInterval(() => {
      index = Math.min(index + 3, answer.length)
      updateMessage(conversationId, answerId, answer.slice(0, index), index === answer.length ? references : undefined)
      if (index === answer.length) { if (interval.current) window.clearInterval(interval.current); interval.current = null; setStreaming(false) }
    }, 35)
  }

  function stop() {
    if (interval.current) window.clearInterval(interval.current)
    interval.current = null
    setStreaming(false)
  }

  function onKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); send() }
  }

  if (!workspace) return <div className="page-container empty-page"><h1>工作区不存在</h1><Link to="/workspaces">返回工作区</Link></div>

  const latestReferences = [...(activeConversation?.messages ?? [])].reverse().find((message) => message.references?.length)?.references ?? []

  return <div className="chat-shell">
    <aside className="conversation-rail"><div className="conversation-rail-head"><div><div className="eyebrow">CONVERSATIONS</div><h2>历史会话</h2></div><button className="icon-button solid" onClick={newConversation} title="新建对话"><Plus size={18} /></button></div><div className="search-field rail-search"><Search size={16} /><input value={search} onChange={(event) => setSearch(event.target.value)} placeholder="搜索会话" /></div><div className="conversation-list">{workspaceConversations.filter((item) => item.title.includes(search)).map((item) => <button key={item.id} className={'conversation-item' + (activeId === item.id ? ' active' : '')} onClick={() => { setActiveId(item.id); setPreview(null) }}><MessageSquareText size={17} /><span><strong>{item.title}</strong><small>{item.updatedAt}</small></span></button>)}{workspaceConversations.length === 0 && <p className="rail-empty">开始你的第一次提问</p>}</div><div className="rail-bottom"><Sparkles size={16} /> 基于 {readyDocs.length} 份可用文档问答</div></aside>
    <div className="chat-main"><div className="chat-top"><div><strong>{activeConversation?.title ?? '新对话'}</strong><span>{workspace.name}</span></div><button className="icon-button refs-toggle" onClick={() => setShowReferences(!showReferences)} title="切换引用面板"><Quote size={18} /></button></div>
      <div className="messages-area">{!activeConversation?.messages.length ? <div className="chat-welcome"><div className="welcome-symbol"><Sparkles size={28} /></div><div className="eyebrow">ASK YOUR KNOWLEDGE BASE</div><h1>你好，想了解什么？</h1><p>向 {workspace.name} 中的文档提问，答案会附上可追溯的来源。</p><div className="prompt-grid">{exampleQuestions.map((question) => <button key={question} onClick={() => send(question)}>{question}<ChevronRight size={16} /></button>)}</div></div> : <div className="message-list">{activeConversation.messages.map((message) => <div className={'message ' + message.role} key={message.id}><div className="message-avatar">{message.role === 'assistant' ? <Sparkles size={17} /> : '我'}</div><div className="message-body"><div className="message-meta"><strong>{message.role === 'assistant' ? 'TinyRag' : '你'}</strong><span>{message.createdAt}</span></div><div className="message-content">{message.content || <span className="typing-dots">正在整理文档依据…</span>}</div>{message.references && message.references.length > 0 && <div className="message-references"><span>引用来源</span>{message.references.map((reference, index) => <button key={index} onClick={() => { setPreview(reference); setShowReferences(true) }}><FileText size={15} /> [{index + 1}] {reference.documentName} <ChevronRight size={14} /></button>)}</div>}</div></div>)}<div ref={bottomRef} /></div>}</div>
      <div className="composer-wrap"><div className="composer"><textarea value={input} onChange={(event) => setInput(event.target.value)} onKeyDown={onKeyDown} placeholder="向知识库提问，按 Enter 发送…" rows={2} /><div className="composer-bottom"><span><BookOpenText size={15} /> {readyDocs.length} 份文档可参与回答</span>{streaming ? <button className="send-button stop" onClick={stop} title="停止演示输出"><CircleStop size={18} /></button> : <button className="send-button" onClick={() => send()} disabled={!input.trim()} title="发送问题"><ArrowUp size={18} /></button>}</div></div><p>当前是模拟回答；真实检索、模型调用与引用校验将在后端接入后启用。</p></div>
    </div>
    {showReferences && <aside className="references-panel"><div className="references-head"><div><div className="eyebrow">SOURCE MATERIAL</div><h2>引用与来源</h2></div><button className="icon-button" onClick={() => setShowReferences(false)} title="关闭引用面板"><X size={18} /></button></div><p className="references-description">点击回答中的引用，在这里核对文档片段。</p>{preview ? <div className="reference-detail"><div className="source-number">当前引用 · 01</div><div className="source-document"><FileText size={18} /><strong>{preview.documentName}</strong></div><span className="source-location">{preview.location}</span><blockquote>{preview.excerpt}</blockquote><div className="source-note">演示引用内容，暂未连接原文预览接口。</div></div> : latestReferences.length > 0 ? latestReferences.map((reference, index) => <button className="reference-card" key={index} onClick={() => setPreview(reference)}><span className="source-number">来源 {String(index + 1).padStart(2, '0')}</span><strong>{reference.documentName}</strong><span>{reference.location}</span><p>{reference.excerpt}</p></button>) : <div className="reference-empty"><BookOpenText size={25} /><strong>尚无引用</strong><span>开始提问后，文档来源会出现在这里。</span></div>}</aside>}
  </div>
}
