import { useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router-dom'
import { ArrowRight, BookOpenText, FolderOpen, MessageSquareText, Plus, Search, Sparkles, Users, X } from 'lucide-react'
import { useDemo } from '../demo/context'
import { WorkspaceMembers } from './WorkspaceMembers'

export function WorkspacePage() {
  const { workspaces, documents, createWorkspace } = useDemo()
  const navigate = useNavigate()
  const [query, setQuery] = useState('')
  const [creating, setCreating] = useState(false)
  const [managingId, setManagingId] = useState<string | null>(null)
  const managing = workspaces.find((item) => item.id === managingId && item.role === 'owner')
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [error, setError] = useState('')
  const filtered = workspaces.filter((workspace) => (workspace.name + workspace.description).toLowerCase().includes(query.toLowerCase()))

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!name.trim()) return
    try {
      const id = await createWorkspace(name.trim(), description.trim() || '新的团队知识空间')
      setCreating(false)
      setName('')
      setDescription('')
      navigate('/workspaces/' + id + '/documents')
    } catch (cause) { setError(cause instanceof Error ? cause.message : '创建失败') }
  }

  return <div className="page-container">
    <div className="page-heading"><div><div className="eyebrow">YOUR SPACES</div><h1>工作区总览</h1><p>为不同团队整理独立的知识空间。</p></div><button className="button primary" onClick={() => setCreating(true)}><Plus size={17} /> 新建工作区</button></div>
    <div className="workspace-hero"><div><span className="hero-kicker"><Sparkles size={15} /> 你的知识工作台</span><h2>让团队经验，随时可以被找到。</h2><p>上传资料、建立索引、提出问题。所有回答都可以回到原文核对。</p><button className="button white" onClick={() => navigate('/workspaces/' + workspaces[0]?.id + '/chat')}>开始提问 <ArrowRight size={16} /></button></div><div className="hero-graphic" aria-hidden="true"><span className="graphic-ring ring-one" /><span className="graphic-ring ring-two" /><span className="graphic-core"><BookOpenText size={38} /></span><span className="graphic-chip chip-one">文档</span><span className="graphic-chip chip-two">引用</span></div></div>
    <div className="section-heading"><div><h2>我的工作区</h2><p>共 {workspaces.length} 个空间</p></div><div className="search-field"><Search size={17} /><input name="workspaceSearch" aria-label="搜索工作区" value={query} onChange={(event) => setQuery(event.target.value)} placeholder="搜索工作区" /></div></div>
    <div className="workspace-grid">
      {filtered.map((workspace) => (
        <div className="workspace-card" key={workspace.id}>
          <div className={'workspace-card-icon ' + workspace.accent}><FolderOpen size={23} /></div>
          <h3>{workspace.name}</h3>
          <p>{workspace.description}</p>
          <div className="workspace-card-stats">
            <span><BookOpenText size={15} /> {documents.filter((document) => document.workspaceId === workspace.id).length} 份文档</span>
            <span><Users size={15} /> {workspace.memberCount} 位成员</span>
          </div>
          <div className="workspace-card-bottom">
            {workspace.role === 'owner' ? (
              <button className="text-button" onClick={() => setManagingId(workspace.id)}>成员管理</button>
            ) : <span>团队成员</span>}
            <button className="text-button" onClick={() => navigate('/workspaces/' + workspace.id + '/documents')}>
              进入空间 <ArrowRight size={16} />
            </button>
          </div>
        </div>
      ))}
      {filtered.length === 0 && <div className="empty-card">没有找到匹配的工作区</div>}
    </div>
    {managing && <WorkspaceMembers workspace={managing} onClose={() => setManagingId(null)} />}
    <div className="quick-row"><div><MessageSquareText size={18} /><span>今天想了解什么？进入知识问答，向文档提问。</span></div><button className="text-button" onClick={() => navigate('/workspaces/' + workspaces[0]?.id + '/chat')}>打开问答 <ArrowRight size={16} /></button></div>
    {creating && <div className="modal-backdrop" onClick={() => setCreating(false)}><div className="modal" onClick={(event) => event.stopPropagation()}><div className="modal-head"><div><h2>新建工作区</h2><p>为团队创建一个独立的文档空间。</p></div><button className="icon-button" onClick={() => setCreating(false)}><X size={19} /></button></div><form onSubmit={submit} className="modal-form"><label>工作区名称<input name="workspaceName" autoFocus value={name} onChange={(event) => setName(event.target.value)} placeholder="例如：研发团队知识库" maxLength={30} required /></label><label>简介<textarea name="workspaceDescription" value={description} onChange={(event) => setDescription(event.target.value)} placeholder="这个工作区用于整理哪些知识？" rows={3} /></label>{error && <div className="form-error" role="alert">{error}</div>}<div className="modal-actions"><button type="button" className="button outline" onClick={() => setCreating(false)}>取消</button><button type="submit" className="button primary">创建工作区</button></div></form></div></div>}
  </div>
}
