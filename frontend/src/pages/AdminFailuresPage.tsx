import { useCallback, useEffect, useRef, useState } from 'react'
import { Check, RefreshCw, RotateCcw } from 'lucide-react'
import { api } from '../api'
import './Transfer.css'

type Failure = {
  id: string
  documentId: string
  name: string
  workspaceName: string
  stage: string
  reason: string
  attempt: number
  retryCount: number
  sourceTopic: string | null
  sourcePartition: number | null
  sourceOffset: number | null
  failedAt: string
  publishedAt: string | null
  replayedAt: string | null
  status: 'PENDING' | 'PROCESSING' | 'FAILED' | 'READY'
  canReplay: boolean
}

type Page = { items: Failure[]; hasNext: boolean }
const base = '/admin/ingest-failures'
const states = { PENDING: '等待处理', PROCESSING: '处理中', FAILED: '失败', READY: '已就绪' }

export function AdminFailuresPage() {
  const [pending, setPending] = useState(true)
  const [page, setPage] = useState(1)
  const [data, setData] = useState<Page>()
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState('')
  const requestId = useRef(0)

  const refresh = useCallback(async (signal?: AbortSignal) => {
    const id = ++requestId.current
    try {
      const result = await api<Page>(base + '?pending=' + pending + '&page=' + page, { signal })
      if (signal?.aborted || id !== requestId.current) return
      setError('')
      if (!result.items.length && page > 1) setPage(page - 1)
      else setData(result)
    } catch (cause) {
      if (!signal?.aborted && id === requestId.current) {
        setData(undefined)
        setError(cause instanceof Error ? cause.message : '加载失败')
      }
    }
  }, [pending, page])

  useEffect(() => {
    const controller = new AbortController()
    // 上一轮完成后再安排下一轮，慢请求不叠加。
    async function poll() {
      await refresh(controller.signal)
      if (!controller.signal.aborted) timer = window.setTimeout(poll, 6000)
    }
    let timer = window.setTimeout(poll, 0)
    return () => { controller.abort(); window.clearTimeout(timer) }
  }, [refresh])

  async function replay(item: Failure) {
    if (busy || !window.confirm('重新处理《' + item.name + '》？这可能再次调用向量服务。')) return
    setBusy(item.id)
    setNotice('')
    try {
      await api(base + '/' + item.id + '/replay', { method: 'POST' })
      setNotice('《' + item.name + '》已重新排队，可在全部记录中查看当前状态。')
      await refresh()
    } catch (cause) {
      setNotice(cause instanceof Error ? cause.message : '重新处理失败')
    } finally {
      setBusy('')
    }
  }

  return <div className="page-container">
    <div className="page-heading">
      <div><h1>失败任务</h1><p>查看文档入库失败的原因，修复后重新处理。</p></div>
      <button className="button outline" onClick={() => void refresh()}><RefreshCw size={15} />刷新</button>
    </div>
    <div className="failure-tabs">
      {[true, false].map(value => (
        <button key={String(value)} className={pending === value ? 'tab active' : 'tab'} aria-pressed={pending === value}
          disabled={!!busy} onClick={() => {
            if (value !== pending || page !== 1) setData(undefined)
            setPending(value); setPage(1); setNotice('')
          }}>{value ? '待处理' : '全部记录'}</button>
      ))}
    </div>
    {notice && <p className="failure-notice" role="status">{notice}</p>}
    {error ? <p role="alert" className="inline-alert">{error}</p> : !data ? <p>正在加载任务…</p> :
      <section className="failure-list">
        {data.items.length === 0 && <div className="table-empty"><Check size={24} /><strong>{pending ? '暂无待处理任务' : '暂无失败记录'}</strong></div>}
        {data.items.map(item => <article key={item.id} className="failure-row">
          <div>
            <div className="failure-title"><strong>{item.name}</strong><span>{item.stage}</span></div>
            <small>{item.workspaceName} · {new Date(item.failedAt).toLocaleString()} · 已自动重试 {item.retryCount} 次</small>
            <p>{item.reason.replace(/^已自动重试 \d+ 次。/, '')}</p>
            <details>
              <summary>投递与处理记录</summary>
              <div>文档 ID　{item.documentId}</div>
              <div>失败记录 ID　{item.id}</div>
              <div>第 {item.attempt} 次处理 · {item.publishedAt ? '死信已投递' : item.sourceTopic ? '死信待投递' : '历史任务未记录投递信息'}</div>
              {item.sourceTopic && <div>主题 {item.sourceTopic} · 分区 {item.sourcePartition} · 偏移量 {item.sourceOffset}</div>}
              {item.replayedAt && <div>重新排队时间　{new Date(item.replayedAt).toLocaleString()}</div>}
            </details>
          </div>
          <div className="failure-action">
            {item.canReplay ? <button className="button outline" disabled={!!busy} onClick={() => void replay(item)}>
              <RotateCcw size={15} />{busy === item.id ? '正在排队' : '重新处理'}
            </button> : <span>已重新排队</span>}
            <small>文档当前{states[item.status]}</small>
          </div>
        </article>)}
      </section>}
    {(page > 1 || data?.hasNext) && <div className="failure-pages">
      <button className="button outline" disabled={page === 1} onClick={() => setPage(page - 1)}>上一页</button>
      <span>第 {page} 页</span>
      <button className="button outline" disabled={!data?.hasNext} onClick={() => setPage(page + 1)}>下一页</button>
    </div>}
  </div>
}
