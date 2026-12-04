import { useMemo, useState } from 'react'
import { ArrowDownToLine, BarChart3, BookOpenText, CheckCircle2, ChevronDown, ChevronRight, CircleAlert, FileText, Filter, Search, ShieldCheck, Sparkles } from 'lucide-react'
import { evaluationRuns } from '../demo/fixtures'
import type { EvaluationRun } from '../types'

function MetricCard({ label, value, detail, icon, tone }: { label: string; value: string; detail: string; icon: React.ReactNode; tone: string }) {
  return <div className="metric-card"><div className={'metric-icon ' + tone}>{icon}</div><div className="metric-value">{value}</div><strong>{label}</strong><span>{detail}</span></div>
}

function exportRun(run: EvaluationRun) {
  const blob = new Blob([JSON.stringify(run, null, 2)], { type: 'application/json;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = run.id + '.json'
  anchor.click()
  URL.revokeObjectURL(url)
}

export function AdminEvaluationsPage() {
  const [runId, setRunId] = useState(evaluationRuns[0].id)
  const [tab, setTab] = useState<'results' | 'documents'>('results')
  const [query, setQuery] = useState('')
  const [resultFilter, setResultFilter] = useState<'ALL' | 'PASS' | 'FAIL'>('ALL')
  const run = evaluationRuns.find((item) => item.id === runId) ?? evaluationRuns[0]
  const previous = evaluationRuns.find((item) => item.id !== run.id)
  const shownCases = useMemo(() => run.cases.filter((item) => (resultFilter === 'ALL' || item.result === resultFilter) && (item.question + item.expected + item.retrieved).toLowerCase().includes(query.toLowerCase())), [run, resultFilter, query])

  return <div className="page-container admin-page">
    <div className="page-heading"><div><div className="eyebrow">EVALUATION CONSOLE</div><h1>RAG 测评中心</h1><p>查看每轮测评的检索表现、逐题结果与参与文档。</p></div><button className="button outline" onClick={() => exportRun(run)}><ArrowDownToLine size={17} /> 导出当前报告</button></div>
    <div className="admin-intro"><div><div className="admin-intro-icon"><BarChart3 size={24} /></div><div><strong>用数据理解每一次回答</strong><span>固定测试集 · 可追踪的检索结果 · 明确的参与文档</span></div></div><span className="admin-intro-badge"><ShieldCheck size={15} /> 平台管理员视图</span></div>
    <div className="section-heading admin-section-heading"><div><h2>测评记录</h2><p>选择一轮查看完整详情</p></div><span className="small-count">共 {evaluationRuns.length} 轮</span></div>
    <div className="run-list">{evaluationRuns.map((item) => <button key={item.id} className={'run-card' + (item.id === run.id ? ' selected' : '')} onClick={() => { setRunId(item.id); setTab('results'); setQuery(''); setResultFilter('ALL') }}><span className="run-icon"><Sparkles size={20} /></span><span className="run-main"><strong>{item.name}</strong><small>{item.workspace} · {item.dataset}</small></span><span className="run-date">{item.createdAt}</span><span className="status-badge ready"><span />已完成</span><ChevronRight size={17} /></button>)}</div>
    <div className="detail-heading"><div><div className="eyebrow">RUN DETAILS / {run.id}</div><h2>{run.name}</h2><p>{run.createdAt} 完成 · {run.questions} 道题 · {run.documents.length} 份参与文档</p></div><div className="detail-run-tag">测评结果 <ChevronDown size={15} /></div></div>
    <div className="metric-grid"><MetricCard label="检索命中率 Hit@5" value={run.hitAt5 + '%'} detail={run.hitCount + ' / ' + run.answerableCount + ' 题命中' + (previous ? ' · 较上轮 +' + (run.hitAt5 - previous.hitAt5) + 'pp' : '')} icon={<Search size={20} />} tone="blue" /><MetricCard label="无答案拒答率" value={run.refusalRate + '%'} detail={run.refusalCount + ' / ' + run.noAnswerCount + ' 题正确拒答'} icon={<ShieldCheck size={20} />} tone="violet" /><MetricCard label="引用正确率" value={run.citationRate + '%'} detail={run.citationCorrectCount + ' / ' + run.citationCheckedCount + ' 条引用正确'} icon={<BookOpenText size={20} />} tone="green" /><MetricCard label="参与文档" value={String(run.documents.length).padStart(2, '0')} detail={'共 ' + run.documents.reduce((sum, document) => sum + document.chunks, 0) + ' 个文档分块'} icon={<FileText size={20} />} tone="amber" /></div>
    <section className="panel evaluation-panel"><div className="evaluation-tabs"><button className={tab === 'results' ? 'active' : ''} onClick={() => setTab('results')}><BarChart3 size={17} /> 逐题结果 <span>{run.cases.length}</span></button><button className={tab === 'documents' ? 'active' : ''} onClick={() => setTab('documents')}><BookOpenText size={17} /> 参与文档 <span>{run.documents.length}</span></button></div>
      {tab === 'results' ? <><div className="evaluation-toolbar"><div className="search-field"><Search size={17} /><input value={query} onChange={(event) => setQuery(event.target.value)} placeholder="搜索问题或来源" /></div><div className="filter-group"><Filter size={16} /><button className={resultFilter === 'ALL' ? 'active' : ''} onClick={() => setResultFilter('ALL')}>全部</button><button className={resultFilter === 'PASS' ? 'active' : ''} onClick={() => setResultFilter('PASS')}>通过</button><button className={resultFilter === 'FAIL' ? 'active' : ''} onClick={() => setResultFilter('FAIL')}>未通过</button></div></div><div className="table-wrap"><table className="data-table evaluation-table"><thead><tr><th>题目</th><th>类型</th><th>预期依据</th><th>实际召回</th><th>结果</th></tr></thead><tbody>{shownCases.map((item) => <tr key={item.id}><td><div className="case-question"><span>{item.id}</span><strong>{item.question}</strong><small>{item.note}</small></div></td><td><span className="type-pill">{item.type}</span></td><td>{item.expected}</td><td>{item.retrieved}</td><td><span className={'result-pill ' + item.result.toLowerCase()}>{item.result === 'PASS' ? <CheckCircle2 size={15} /> : <CircleAlert size={15} />}{item.result === 'PASS' ? '通过' : '未通过'}</span></td></tr>)}</tbody></table>{shownCases.length === 0 && <div className="table-empty">没有匹配的测评题目</div>}</div><div className="panel-footnote">当前展示 {run.cases.length} 条示例题目；汇总指标为演示数据，接入后端后以完整测评集为准。</div></> : <><div className="documents-intro"><div className="documents-intro-icon"><BookOpenText size={20} /></div><div><strong>本轮参与测评的文档</strong><p>以下文档在测评开始时进入检索范围。记录文档版本和分块数，便于复现结果。</p></div></div><div className="table-wrap"><table className="data-table"><thead><tr><th>文档名称</th><th>类型</th><th>版本 / 哈希</th><th>分块数</th><th>索引时间</th><th>参与状态</th></tr></thead><tbody>{run.documents.map((document) => <tr key={document.id}><td><div className="admin-file-cell"><span className={'file-icon ' + document.type.toLowerCase()}><FileText size={18} /></span><strong>{document.name}</strong></div></td><td>{document.type}</td><td>{document.version} · {document.hash}</td><td>{document.chunks}</td><td>{document.updatedAt}</td><td><span className="result-pill pass"><CheckCircle2 size={15} />已参与</span></td></tr>)}</tbody></table></div><div className="panel-footnote">参与文档为本轮运行快照，包含文档 ID、版本和内容哈希；后续变更不会覆盖历史记录。</div></>}
    </section>
    <div className="admin-bottom"><span>测评模块当前使用模拟数据，真实运行记录与文档快照将在后端 API 接入后展示。</span></div>
  </div>
}
