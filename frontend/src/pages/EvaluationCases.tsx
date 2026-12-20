import { useState } from 'react'
import { ChevronDown, Search } from 'lucide-react'
import type { Hit, Result } from './evaluation'

const outcomes = { ALL: '全部', PASS: '通过', FAIL: '未通过', SKIP: '跳过', ERROR: '异常' }
type Filter = keyof typeof outcomes

function Hits({ title, hits, open }: { title: string; hits?: Hit[]; open?: boolean }) {
  if (!hits) return null
  return <details className="ev-trace" open={open}>
    <summary>{title} · {hits.length}</summary>
    {hits.length === 0 && <p>无匹配的分块</p>}
    {hits.map((hit, i) => <div key={hit.chunkId}>
      <span>[{i + 1}] {hit.document} · 分块 {hit.chunk} {hit.location}</span>
      <span>{hit.similarity !== null && '相似度 ' + hit.similarity.toFixed(3) + ' · '}BM25 {hit.bm25.toFixed(3)}
        {hit.similarity !== null && ' · 综合 ' + hit.score.toFixed(3)}</span>
      <b>{hit.evidence.length > 0 && '依据 ' + hit.evidence.join('、')}</b>
    </div>)}
  </details>
}

function CaseDetail({ row }: { row: Result }) {
  const { input, answer, hybrid, lexical, candidates } = row
  return <div className="ev-detail">
    <strong>{row.note}</strong> · 检索 {row.retrievalMs} ms
    {input.evidence.map((e, i) => <p key={i}>
      依据 {i + 1} · {e.document}　「{e.quote}」
    </p>)}
    {!input.answerable && <p>预期明确拒答且不引用文档</p>}
    {answer && <div className="ev-answer">
      <strong>回答 · {answer.elapsedMs} ms</strong>
      <p>{answer.text}</p>
      <span>引用 {answer.citations.map(n => '[' + n + ']').join(' ') || '无'} · 编号对应混合检索排名</span>
    </div>}
    <Hits title="混合检索" hits={hybrid?.hits} open />
    <Hits title="向量候选（按相似度排序）" hits={candidates} />
    <Hits title="全量 BM25" hits={lexical?.hits} />
  </div>
}

function rank(value: Result['hybrid']) {
  if (!value) return '未测'
  return value.firstRank ? '#' + value.firstRank : '未命中'
}

function CaseRow({ row }: { row: Result }) {
  // 最多有 100 道题、每题 30 个候选，展开时才渲染分数明细。
  const [open, setOpen] = useState(false)
  return <details className="ev-item" onToggle={e => setOpen(e.currentTarget.open)}>
    <summary className="ev-case">
      <span>{row.input.id}</span>
      <strong>{row.input.question}</strong>
      <span>{row.input.scene}</span>
      <span>{row.input.answerable ? rank(row.vector) : '—'}</span>
      <span>{row.input.answerable ? rank(row.hybrid) : '—'}</span>
      <b data-status={row.status}>{outcomes[row.status]}</b>
      <ChevronDown size={15} />
    </summary>
    {open && <CaseDetail row={row} />}
  </details>
}

export function EvaluationCases({ results }: { results: Result[] }) {
  const [query, setQuery] = useState('')
  const [filter, setFilter] = useState<Filter>('ALL')
  const keyword = query.trim().toLowerCase()
  const rows = results.filter(row => {
    if (filter !== 'ALL' && filter !== row.status) return false
    const { id, question, scene, evidence, answerable } = row.input
    const text = [id, question, scene, answerable ? '有答案' : '无答案', row.note, ...evidence.map(e => e.quote + ' ' + e.document),
      ...row.candidates.map(hit => hit.document), ...(row.lexical?.hits.map(hit => hit.document) || [])]
    return text.some(t => t.toLowerCase().includes(keyword))
  })

  return <>
    <div className="ev-tools">
      <label className="search-field"><Search size={16} /><input type="search" aria-label="搜索题目" placeholder="搜索题号、问题或来源" value={query} onChange={e => setQuery(e.target.value)} /></label>
      <div className="filter-group">
        {(Object.keys(outcomes) as Filter[]).map(key =>
          <button key={key} className={filter === key ? 'active' : ''} aria-pressed={filter === key} onClick={() => setFilter(key)}>
            {outcomes[key]} {key === 'ALL' ? results.length : results.filter(r => r.status === key).length}
          </button>)}
      </div>
    </div>
    <div className="ev-case ev-sub"><span>题号</span><span>问题</span><span>场景</span><span>向量首命中</span><span>重排首命中</span><span>判定</span></div>
    {rows.map(row => <CaseRow key={row.input.id} row={row} />)}
    {!rows.length && <div className="ev-empty">{results.length ? '没有匹配的题目' : '等待逐题结果'}</div>}
  </>
}
