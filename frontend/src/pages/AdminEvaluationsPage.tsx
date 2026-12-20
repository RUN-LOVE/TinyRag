import { useEffect, useState } from 'react'
import { ArrowDownToLine, ChevronLeft, ChevronRight, RefreshCw } from 'lucide-react'
import { api } from '../api'
import { downloadReport, type Report, type Score } from './evaluation'
import { EvaluationCases } from './EvaluationCases'
import './Evaluation.css'

const endpoint = '/admin/evaluations'
const labels = { QUEUED: '排队中', RUNNING: '运行中', COMPLETED: '已完成', PARTIAL: '部分异常', FAILED: '失败' }
const active = (run: Report) => run.status === 'QUEUED' || run.status === 'RUNNING'
const date = (value: string) => new Date(value).toLocaleString('zh-CN', { hour12: false })
const ratio = (n: number, d: number) => d ? (100 * n / d).toFixed(1) + '%' : '未测'

function Metric({ name, n, d, last }: { name: string; n: number; d: number; last?: [number, number] }) {
  const delta = last && d && last[1] === d ? 100 * (n - last[0]) / d : null
  return <div>
    <span>{name}</span>
    <div><strong>{ratio(n, d)}</strong>{d > 0 && <small>{n} / {d}</small>}</div>
    {delta !== null && <small className={delta < 0 ? 'ev-negative' : ''}>
      {delta === 0 ? '与上轮持平' : '较上轮 ' + (delta > 0 ? '+' : '') + delta.toFixed(1) + ' 个百分点'}
    </small>}
  </div>
}

function Method({ name, score }: { name: string; score: Score }) {
  return <div className="ev-row">
    <b>{name}</b>
    <div className="ev-bar"><span style={{ width: score.total ? ratio(score.hits, score.total) : 0 }} /></div>
    <b>{ratio(score.hits, score.total)}</b>
    <span>{score.total ? score.mrr.toFixed(3) : '未测'}</span>
    <span>{score.total ? score.complete + ' / ' + score.total : '未测'}</span>
    <span>{score.required ? score.covered + ' / ' + score.required : '未测'}</span>
  </div>
}

function Metrics({ run }: { run: Report }) {
  const { summary: s, previous, config } = run
  if (!s) return null
  // 只有完整运行可以比较。未请求回答或没有有效引用时，分母为零，明确显示未测。
  const last = run.status === 'COMPLETED' && previous ? previous.summary : null
  return <section className="panel ev-metrics">
    <div className="ev-counts">
      <Metric name="混合检索 Hit@5" n={s.hybrid.hits} d={s.hybrid.total} last={last ? [last.hybrid.hits, last.hybrid.total] : undefined} />
      <Metric name="证据齐全的题目" n={s.hybrid.complete} d={s.hybrid.total} last={last ? [last.hybrid.complete, last.hybrid.total] : undefined} />
      <Metric name="无答案题拒答率" n={s.refused} d={s.refusalTotal} last={last ? [last.refused, last.refusalTotal] : undefined} />
      <Metric name="引用匹配率" n={s.matchedCitations} d={s.citations} last={last ? [last.matchedCitations, last.citations] : undefined} />
    </div>
    <div className="ev-comparison">
      <div className="ev-row ev-sub"><span>检索方式</span><span/><span>Hit@5</span><span>MRR@5</span><span>证据齐全</span><span>证据覆盖</span></div>
      <Method name="全量 BM25" score={s.lexical} />
      <Method name="向量 KNN" score={s.vector} />
      <Method name="混合检索" score={s.hybrid} />
    </div>
    <div className="ev-sub ev-notes">
      <span>检索 P95 {run.results.some(r => r.hybrid) ? s.retrievalP95Ms + ' ms' : '未测'}</span>
      <span>跳过 {s.skipped} 题 · 异常 {s.errors} 题</span>
      {config.answers
        ? <span>引用覆盖全部依据 {s.answersWithEvidence} / {s.answersChecked} 题，内容正确性需人工核对</span>
        : <span>仅测检索，拒答与引用未测</span>}
      {last && previous && <span title={previous.id}>上轮 {date(previous.finishedAt)} · {previous.embedding} {previous.chat}</span>}
    </div>
  </section>
}

function RunInfo({ run }: { run: Report }) {
  const { config: c } = run
  const [docs, setDocs] = useState(false)
  const chunks = c.documents.reduce((sum, d) => sum + d.chunks, 0)
  return <>
    {run.error && <p className="ev-negative" role="alert">{run.error}</p>}
    <Metrics run={run} />
    <section className="panel ev-results">
      <div className="tabs">
        <button className={'tab' + (docs ? '' : ' active')} onClick={() => setDocs(false)}>逐题结果 · {run.processed}</button>
        <button className={'tab' + (docs ? ' active' : '')} onClick={() => setDocs(true)}>参与文档 · {c.documents.length}</button>
      </div>
      {docs ? <div className="ev-docs">
        <p>{c.workspace} · 共 {chunks} 个分块 · 记录本轮提交时的索引状态</p>
        <p>召回 {c.recallLimit} 条，重排取前 {c.topK} 条，向量权重 {c.vectorWeight}，相似度阈值 {c.minSimilarity}</p>
        <p>题集与文件指纹 <code>{c.fingerprint}</code></p>
        <p>运行 ID <code>{run.id}</code></p>
        {c.documents.map(d => <article key={d.id}>
          <strong>{d.name}</strong> · {d.kind} · {d.chunks} 个分块 · {d.dimensions} 维
          <p>索引时间 {d.indexedAt ? date(d.indexedAt) : '未记录'} · 文档 ID <code>{d.id}</code></p>
          <span>SHA-256 <code>{d.sha256}</code></span>
        </article>)}
      </div> : <EvaluationCases results={run.results} />}
    </section>
  </>
}

export function AdminEvaluationsPage() {
  const [page, setPage] = useState(1)
  const [reload, setReload] = useState(0)
  const [selected, setSelected] = useState('')
  const [items, setItems] = useState<Report[]>([])
  const [run, setRun] = useState<Report>()
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(true)

  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    // 切换轮次取消旧请求。任务执行期间串行轮询，避免慢请求覆盖新结果。
    async function load() {
      try {
        const list = await api<Report[]>(endpoint + '?page=' + page, { signal })
        const id = list.find(row => row.id === selected)?.id ?? list[0]?.id
        const current = id ? await api<Report>(endpoint + '/' + id, { signal }) : undefined
        if (signal.aborted) return
        setItems(list)
        setRun(current)
        setError('')
        if (list.some(active)) timer = window.setTimeout(load, 3000)
      } catch (cause) {
        if (signal.aborted) return
        setRun(undefined)
        setError(cause instanceof Error ? cause.message : '读取测评记录失败')
      } finally {
        if (!signal.aborted) setBusy(false)
      }
    }
    let timer = window.setTimeout(load, 0)
    return () => { controller.abort(); window.clearTimeout(timer) }
  }, [page, selected, reload])

  function changePage(next: number) {
    setSelected('')
    setBusy(true)
    setItems([])
    setRun(undefined)
    setPage(next)
  }

  return <div className="page-container ev-page">
    <div className="page-heading">
      <div><div className="eyebrow">EVALUATION</div><h1>RAG 测评中心</h1></div>
      <div className="ev-actions">
        <button aria-label="刷新记录" className="button outline" disabled={busy} onClick={() => { setBusy(true); setReload(reload + 1) }}><RefreshCw size={16} /></button>
        <button className="button primary" disabled={!run || busy || active(run)} onClick={() => run && downloadReport(run)}><ArrowDownToLine size={16} /> 导出报告</button>
      </div>
    </div>
    {error && <p className="ev-negative" role="alert">{error}</p>}
    {(items.length > 0 || page > 1) && <div className="ev-picker">
      <select aria-label="测评记录" value={selected || run?.id || ''} onChange={e => { setBusy(true); setSelected(e.target.value); setRun(undefined) }}>
        {items.map(r => <option key={r.id} value={r.id}>
          {r.config.name} · {date(r.finishedAt || r.createdAt)} · {labels[r.status]} · {r.config.questionCount} 题 · {r.config.documents.length} 份文档 · {r.config.workspace}{!r.config.workspace.includes(r.config.dataset) && ' / ' + r.config.dataset}
        </option>)}
      </select>
      {(page > 1 || items.length === 30) && <>
        <button className="button outline" disabled={busy || page === 1} onClick={() => changePage(page - 1)} aria-label="上一页"><ChevronLeft size={15}/></button>
        <span>{page}</span>
        <button className="button outline" disabled={busy || items.length < 30} onClick={() => changePage(page + 1)} aria-label="下一页"><ChevronRight size={15}/></button>
      </>}
    </div>}
    {!run && !error && <div className="panel ev-empty">{busy ? '正在加载测评…' :
      page > 1 ? '没有更早的记录' : <>还没有测评记录。请按项目测评文档配置管理员令牌，运行 <code>node tests/evaluate.mjs</code> 后刷新。</>}</div>}
    {run && <>
      <div className="ev-run ev-sub">
        <b data-status={run.status}>{labels[run.status]} · {run.processed}/{run.config.questionCount}</b>
        <span>{run.config.answers ? '检索与回答' : '仅检索'}</span>
        <span>{run.config.embedding} {run.config.chat && ' / ' + run.config.chat}</span>
        <span>向量召回 {run.config.recallLimit} → 重排前 {run.config.topK}</span>
        {active(run) && <progress max={run.config.questionCount} value={run.processed} />}
      </div>
      <RunInfo key={run.id} run={run} />
    </>}
  </div>
}
