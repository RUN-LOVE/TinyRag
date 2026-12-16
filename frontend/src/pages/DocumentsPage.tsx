import { useRef, useState, type ChangeEvent, type DragEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import { ArrowRight, BookOpenText, Check, Clock3, FileText, FolderOpen, MoreHorizontal, RefreshCw, Search, Trash2, UploadCloud, X } from 'lucide-react'
import { useDemo } from '../demo/context'
import type { KnowledgeDocument } from '../types'

const statusText = { PENDING: '等待处理', READY: '已就绪', PROCESSING: '处理中', FAILED: '处理失败' }
const filters = [
  ['ALL', '全部'],
  ['READY', '已就绪'],
  ['PENDING', '等待处理'],
  ['PROCESSING', '处理中'],
  ['FAILED', '失败'],
] as const
const MAX_UPLOAD_BYTES = 10 * 1024 * 1024

function DocumentStatus({ status }: { status: KnowledgeDocument['status'] }) {
  return (
    <span className={'status-badge ' + status.toLowerCase()}>
      <span />
      {statusText[status]}
    </span>
  )
}

export function DocumentsPage() {
  const { workspaceId = '' } = useParams()
  const { workspaces, documents, uploadDocument, retryDocument, deleteDocument } = useDemo()
  const workspace = workspaces.find((item) => item.id === workspaceId)
  const canManage = workspace?.role === 'owner'
  const fileInput = useRef<HTMLInputElement>(null)
  const [query, setQuery] = useState('')
  const [filter, setFilter] = useState<'ALL' | KnowledgeDocument['status']>('ALL')
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [error, setError] = useState('')
  const [dragging, setDragging] = useState(false)
  const [deleteTarget, setDeleteTarget] = useState<KnowledgeDocument | null>(null)
  const workspaceDocs = documents.filter((document) => document.workspaceId === workspaceId)
  const filtered = workspaceDocs.filter((document) => {
    const matchesStatus = filter === 'ALL' || document.status === filter
    return matchesStatus && document.name.toLowerCase().includes(query.toLowerCase())
  })
  const selected = workspaceDocs.find((document) => document.id === selectedId)
  const readyCount = workspaceDocs.filter((document) => document.status === 'READY').length
  const pendingCount = workspaceDocs.filter((document) => (
    document.status === 'PENDING' || document.status === 'PROCESSING'
  )).length

  async function addFiles(files: FileList | File[]) {
    setError('')
    // 先复制 FileList。清空文件输入框后，已选文件仍可用于后续上传。
    for (const file of Array.from(files)) {
      if (!/\.(pdf|md|txt)$/i.test(file.name)) {
        setError('仅支持 PDF、Markdown 和 TXT 文件')
        continue
      }
      if (file.size > MAX_UPLOAD_BYTES) {
        setError('单个文件不能超过 10 MB')
        continue
      }
      try {
        await uploadDocument(workspaceId, file)
      } catch (cause) {
        setError(cause instanceof Error ? cause.message : '上传失败')
      }
    }
  }

  function onFileChange(event: ChangeEvent<HTMLInputElement>) {
    if (event.target.files) void addFiles(event.target.files)
    event.target.value = ''
  }

  function onDrop(event: DragEvent<HTMLDivElement>) {
    event.preventDefault()
    setDragging(false)
    if (event.dataTransfer.files) void addFiles(event.dataTransfer.files)
  }

  async function retry(documentId: string) {
    try {
      await retryDocument(documentId)
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '重试失败')
    }
  }

  async function confirmDelete() {
    if (!deleteTarget) return

    try {
      await deleteDocument(deleteTarget.id)
      setDeleteTarget(null)
      setSelectedId(null)
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '删除失败')
    }
  }

  if (!workspace) {
    return (
      <div className="page-container empty-page">
        <h1>工作区不存在</h1>
        <Link to="/workspaces">返回工作区</Link>
      </div>
    )
  }

  return (
    <div className="page-container">
      <div className="breadcrumbs">
        <Link to="/workspaces">工作区</Link>
        <span>/</span>
        <span>{workspace.name}</span>
        <span>/</span>
        <strong>文档管理</strong>
      </div>

      <div className="page-heading">
        <div>
          <div className="eyebrow">KNOWLEDGE BASE</div>
          <h1>文档管理</h1>
          <p>{canManage ? '整理团队资料，让每一份知识都可以被检索。' : '你可以查看文档并提问。上传和删除文档由工作区拥有者操作。'}</p>
        </div>
        <Link className="button outline" to={'/workspaces/' + workspaceId + '/chat'}>
          前往知识问答 <ArrowRight size={16} />
        </Link>
      </div>

      {canManage && (
        <div
          className={'upload-zone' + (dragging ? ' dragging' : '')}
          onDragOver={(event) => {
            event.preventDefault()
            setDragging(true)
          }}
          onDragLeave={() => setDragging(false)}
          onDrop={onDrop}
        >
          <div className="upload-icon"><UploadCloud size={26} /></div>
          <div>
            <strong>拖拽文档到这里，或点击上传</strong>
            <p>支持 PDF / Markdown / TXT，单个文件不超过 10 MB</p>
          </div>
          <button className="button primary" onClick={() => fileInput.current?.click()}>
            <UploadCloud size={16} /> 选择文件
          </button>
          <input
            ref={fileInput}
            className="visually-hidden"
            type="file"
            multiple
            accept=".pdf,.md,.txt"
            onChange={onFileChange}
          />
        </div>
      )}
      {error && <div className="inline-alert" role="alert">{error}</div>}

      <div className="document-stats">
        <div>
          <span className="stat-icon blue"><BookOpenText size={18} /></span>
          <div><strong>{workspaceDocs.length}</strong><small>全部文档</small></div>
        </div>
        <div>
          <span className="stat-icon green"><Check size={18} /></span>
          <div><strong>{readyCount}</strong><small>处理完成</small></div>
        </div>
        <div>
          <span className="stat-icon amber"><Clock3 size={18} /></span>
          <div><strong>{pendingCount}</strong><small>等待或正在处理</small></div>
        </div>
      </div>

      <section className="panel document-panel">
        <div className="panel-heading">
          <div>
            <h2>知识库文档</h2>
            <p>查看处理进度与来源信息</p>
          </div>
          <div className="search-field">
            <Search size={17} />
            <input value={query} onChange={(event) => setQuery(event.target.value)} placeholder="搜索文档名称" />
          </div>
        </div>
        <div className="tabs">
          {filters.map(([value, label]) => (
            <button key={value} className={filter === value ? 'tab active' : 'tab'} onClick={() => setFilter(value)}>
              {label}
            </button>
          ))}
        </div>
        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>文档名称</th>
                <th>状态</th>
                <th>分块数</th>
                <th>大小</th>
                <th>上传时间</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              {filtered.map((document) => (
                <tr key={document.id}>
                  <td>
                    <button className="file-cell" onClick={() => setSelectedId(document.id)}>
                      <span className={'file-icon ' + document.kind.toLowerCase()}><FileText size={19} /></span>
                      <span>
                        <strong>{document.name}</strong>
                        <small>{document.description}</small>
                      </span>
                    </button>
                  </td>
                  <td><DocumentStatus status={document.status} /></td>
                  <td>{document.status === 'READY' ? document.chunks : '—'}</td>
                  <td>{document.size}</td>
                  <td>{document.uploadedAt}</td>
                  <td>
                    <div className="row-actions">
                      <button className="icon-button" title="查看详情" onClick={() => setSelectedId(document.id)}>
                        <MoreHorizontal size={18} />
                      </button>
                      {canManage && document.status === 'FAILED' && (
                        <button className="icon-button" title="重试" onClick={() => void retry(document.id)}>
                          <RefreshCw size={17} />
                        </button>
                      )}
                      {canManage && (
                        <button className="icon-button danger" title="删除文档" onClick={() => setDeleteTarget(document)}>
                          <Trash2 size={16} />
                        </button>
                      )}
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          {filtered.length === 0 && (
            <div className="table-empty">
              <FolderOpen size={28} />
              <strong>没有找到文档</strong>
              <span>{canManage ? '试试其他关键词，或上传第一份资料。' : '试试其他关键词，或联系工作区拥有者上传资料。'}</span>
            </div>
          )}
        </div>
      </section>

      {selected && (
        <div className="drawer-backdrop" onClick={() => setSelectedId(null)}>
          <aside className="drawer" onClick={(event) => event.stopPropagation()}>
            <div className="drawer-head">
              <div>
                <div className="eyebrow">DOCUMENT DETAILS</div>
                <h2>文档详情</h2>
              </div>
              <button className="icon-button" onClick={() => setSelectedId(null)}><X size={20} /></button>
            </div>
            <div className="drawer-file">
              <span className={'file-icon large ' + selected.kind.toLowerCase()}><FileText size={26} /></span>
              <h3>{selected.name}</h3>
              <DocumentStatus status={selected.status} />
            </div>
            <div className="detail-list">
              <div><span>所属工作区</span><strong>{workspace.name}</strong></div>
              <div><span>文件类型</span><strong>{selected.kind}</strong></div>
              <div><span>文件大小</span><strong>{selected.size}</strong></div>
              <div><span>文档分块</span><strong>{selected.chunks || '—'}</strong></div>
              <div><span>上传时间</span><strong>{selected.uploadedAt}</strong></div>
            </div>
            <div className="preview-card">
              <strong>处理信息</strong>
              <p>{selected.description}</p>
              <small>原文预览将在后续迭代中提供。</small>
            </div>
          </aside>
        </div>
      )}

      {canManage && deleteTarget && (
        <div className="modal-backdrop" onClick={() => setDeleteTarget(null)}>
          <div className="modal narrow" onClick={(event) => event.stopPropagation()}>
            <div className="modal-head">
              <div>
                <h2>删除文档？</h2>
                <p>删除后该文档的分块和向量也会移除。</p>
              </div>
              <button className="icon-button" onClick={() => setDeleteTarget(null)}><X size={19} /></button>
            </div>
            <div className="modal-actions">
              <button className="button outline" onClick={() => setDeleteTarget(null)}>取消</button>
              <button className="button destructive" onClick={() => void confirmDelete()}>删除文档</button>
            </div>
          </div>
        </div>
      )}
    </div>
  )
}
