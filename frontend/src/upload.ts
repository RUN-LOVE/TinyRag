import { api } from './api'

const DIRECT_LIMIT = 512 * 1024
const CONCURRENCY = 4

export interface UploadProgress {
  phase: 'hash' | 'direct' | 'parts' | 'merge'
  total: number
  uploaded: number[]
  bytes: number
}

export interface UploadControls {
  signal: AbortSignal
  progress: (value: UploadProgress) => void
}

interface Session<T> {
  uploadId: string
  partCount: number
  partSize: number
  uploaded: number[]
  document?: T
}

async function digest(blob: Blob) {
  if (!crypto.subtle) throw new Error('请通过 localhost 或 HTTPS 打开页面，以校验分片')
  const value = await crypto.subtle.digest('SHA-256', await blob.arrayBuffer())
  return Array.from(new Uint8Array(value), byte => byte.toString(16).padStart(2, '0')).join('')
}

export async function sendUpload<T>(workspaceId: string, file: File, controls: UploadControls): Promise<T> {
  const root = '/workspaces/' + workspaceId
  const { signal, progress } = controls
  if (file.size <= DIRECT_LIMIT) {
    progress({ phase: 'direct', total: 1, uploaded: [], bytes: 0 })
    const body = new FormData()
    body.append('file', file)
    return api<T>(root + '/documents', { method: 'POST', body, signal })
  }

  // 刷新后只需重新选择原文件。以服务端位图为准，不能信任浏览器记下的进度。
  progress({ phase: 'hash', total: 0, uploaded: [], bytes: 0 })
  const sha256 = await digest(file)
  const session = await api<Session<T>>(root + '/uploads', {
    method: 'POST', signal, body: JSON.stringify({ name: file.name, sizeBytes: file.size, sha256 }),
  })
  if (session.document) return session.document
  const path = root + '/uploads/' + session.uploadId
  const { partCount: total, partSize } = session
  const done = new Set(session.uploaded)
  const missing = Array.from({ length: total }, (_, i) => i).filter(i => !done.has(i))
  function report(phase: UploadProgress['phase']) {
    const uploaded = [...done]
    const bytes = uploaded.reduce((sum, i) => sum + Math.min(partSize, file.size - i * partSize), 0)
    progress({ phase, total, uploaded, bytes })
  }
  report('parts')

  // 每个 worker 同步取出下一片，再异步计算摘要和发送。失败时同时取消其余请求。
  const pool = new AbortController()
  const stop = () => pool.abort()
  signal.throwIfAborted()
  signal.addEventListener('abort', stop, { once: true })
  async function worker() {
    while (!pool.signal.aborted) {
      const index = missing.shift()
      if (index === undefined) return
      const part = file.slice(index * partSize, (index + 1) * partSize)
      const body = new FormData()
      body.append('file', part, 'chunk')
      await api(path + '/parts/' + index, {
        method: 'PUT', signal: pool.signal, body, headers: { 'X-Chunk-SHA256': await digest(part) },
      })
      if (pool.signal.aborted) return
      done.add(index)
      report('parts')
    }
  }
  try {
    await Promise.all(Array.from({ length: Math.min(CONCURRENCY, missing.length) }, worker))
  } finally {
    signal.removeEventListener('abort', stop)
    pool.abort()
  }
  signal.throwIfAborted()
  report('merge')
  return api<T>(path + '/complete', { method: 'POST', signal })
}
