import { useEffect, useRef, useState } from 'react'
import { Pause, Play, UploadCloud, X } from 'lucide-react'
import { useDemo } from '../demo/context'
import type { UploadProgress } from '../upload'
import './Transfer.css'

const stages = { hash: '校验文件', direct: '上传中', parts: '分片上传', merge: '合并校验中' }
const initial: UploadProgress = { phase: 'hash', total: 0, uploaded: [], bytes: 0 }

export function DocumentUploader({ workspaceId }: { workspaceId: string }) {
  const { uploadDocument, session } = useDemo()
  const input = useRef<HTMLInputElement>(null)
  const queue = useRef<File[]>([])
  const current = useRef<AbortController | null>(null)
  const [dragging, setDragging] = useState(false)
  const [file, setFile] = useState<File>()
  const [progress, setProgress] = useState(initial)
  const [paused, setPaused] = useState(false)
  const [waiting, setWaiting] = useState(0)
  const [error, setError] = useState('')
  const hintKey = 'upload-in-progress:' + session?.id + ':' + workspaceId
  const [hint, setHint] = useState(() => sessionStorage.getItem(hintKey) === '1')

  useEffect(() => () => {
    current.current?.abort()
    queue.current = []
  }, [])

  async function next() {
    if (current.current) return
    setError('')
    setPaused(false)
    const task = queue.current[0]
    setFile(task)
    setWaiting(Math.max(0, queue.current.length - 1))
    if (!task) return
    const controller = new AbortController()
    current.current = controller
    const resumable = task.size > 512 * 1024
    if (resumable) sessionStorage.setItem(hintKey, '1')
    try {
      await uploadDocument(workspaceId, task, { signal: controller.signal, progress: setProgress })
      if (resumable) {
        sessionStorage.removeItem(hintKey)
        setHint(false)
      }
      queue.current.shift()
    } catch (cause) {
      setPaused(true)
      if (!controller.signal.aborted) setError(cause instanceof Error ? cause.message : '上传失败')
      return
    } finally {
      current.current = null
    }
    if (!controller.signal.aborted) void next()
  }

  function add(files: FileList) {
    const selected = Array.from(files)
    if (!selected.length) return
    if (selected.some(item => !/\.(pdf|md|txt)$/i.test(item.name) || !item.size || item.size > 10 * 1024 * 1024)) {
      setError('请选择非空 PDF、Markdown 或 TXT 文件，单个文件不能超过 10 MB')
      return
    }
    queue.current.push(...selected)
    setWaiting(queue.current.length - 1)
    if (!paused) void next()
  }

  function skip() {
    queue.current.shift()
    sessionStorage.removeItem(hintKey)
    setHint(false)
    setProgress(initial)
    void next()
  }

  const percent = file ? Math.floor(progress.bytes / file.size * 100) : 0
  return <>
    <div className={'upload-zone' + (dragging ? ' dragging' : '')}
      onDragOver={event => { event.preventDefault(); setDragging(true) }}
      onDragLeave={() => setDragging(false)}
      onDrop={event => { event.preventDefault(); setDragging(false); add(event.dataTransfer.files) }}>
      <div className="upload-icon"><UploadCloud size={26} /></div>
      <div>
        <strong>{hint && !file ? '有未完成的上传，重新选择原文件即可继续' : '拖拽文档到这里，或点击上传'}</strong>
        <p>支持 PDF、Markdown 和 TXT，最大 10 MB。超过 512 KB 可在 24 小时内续传。</p>
      </div>
      <button className="button primary" onClick={() => input.current?.click()}>
        <UploadCloud size={16} /> 选择文件
      </button>
      <input ref={input} className="visually-hidden" type="file" multiple accept=".pdf,.md,.txt"
        onChange={event => { if (event.target.files) add(event.target.files); event.target.value = '' }} />
    </div>
    {file && <section className="transfer" aria-label="上传进度">
      <div className="transfer-detail">
        <strong title={file.name}>{file.name}</strong>
        <div aria-live="polite">{paused ? (error ? '上传中断' : '已暂停') : stages[progress.phase]}
          {progress.total > 1 && ' · ' + progress.uploaded.length + ' / ' + progress.total + ' 片 · ' + percent + '%'}
          {waiting > 0 && ' · 另有 ' + waiting + ' 个文件等待上传'}
        </div>
        {progress.total > 1 && <div className="part-map" role="progressbar" aria-label="已上传字节"
          aria-valuenow={percent} aria-valuemin={0} aria-valuemax={100}>
          {Array.from({ length: progress.total }, (_, i) => <span key={i} className={progress.uploaded.includes(i) ? 'saved' : ''} />)}
        </div>}
      </div>
      {paused ? <>
        <button className="button outline" onClick={() => void next()}><Play size={15} />继续上传</button>
        <button className="icon-button" title="移出上传队列" onClick={skip}><X size={16} /></button>
      </> : ['hash', 'parts'].includes(progress.phase) &&
        <button className="button outline" onClick={() => current.current?.abort()}><Pause size={15} />暂停</button>}
    </section>}
    {error && <div className="inline-alert" role="alert">{error}</div>}
  </>
}
