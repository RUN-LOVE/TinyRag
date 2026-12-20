import { readFile, mkdir, writeFile } from 'node:fs/promises'
import { setTimeout as wait } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { createHash } from 'node:crypto'

const origin = new URL(process.env.TINYRAG_EVAL_URL || 'http://127.0.0.1:8083')
if (!['127.0.0.1', 'localhost', '[::1]'].includes(origin.hostname) && origin.protocol !== 'https:') {
  throw new Error('远程测评地址必须使用 HTTPS')
}

export async function request(token, path, method = 'GET', body) {
  const headers = { Authorization: 'Bearer ' + token }
  if (body && !(body instanceof FormData)) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(body)
  }
  const response = await fetch(origin.origin + '/api' + path, {
    method, headers, body, redirect: 'error', signal: AbortSignal.timeout(30000),
  })
  const data = await response.json().catch(() => null)
  if (!response.ok) {
    const error = new Error(path + ' HTTP ' + response.status + ' ' + (data?.error || '请求失败'))
    error.status = response.status
    throw error
  }
  return data
}

export async function dataset(base) {
  const names = ['redis.txt', 'rag.txt', 'queue.txt']
  if (!base) names.push('noise.md')
  const questions = JSON.parse(await readFile(new URL('./eval/questions.json', import.meta.url), 'utf8'))
  return { names, questions, dataset: 'tinyrag-50-v1-' + (base ? 'base' : 'expanded') }
}

export async function prepare(token, base, existing) {
  const setup = await dataset(base)
  const files = new Map()
  const documentHashes = {}
  for (const name of setup.names) {
    const content = await readFile(new URL('./eval/' + name, import.meta.url))
    files.set(name, content)
    documentHashes[name] = createHash('sha256').update(content).digest('hex')
  }
  const user = await request(token, '/auth/me')
  if (user.role !== 'admin') throw new Error('请使用平台管理员账号')
  const workspace = existing
    ? (await request(token, '/workspaces')).find(w => w.id === existing && w.role === 'owner')
    : await request(token, '/workspaces', 'POST', { name: '离线测评 ' + setup.dataset, description: '固定测评语料' })
  if (!workspace) throw new Error('找不到当前管理员拥有的测评工作区')
  const path = '/workspaces/' + workspace.id + '/documents'
  console.info('测评工作区', workspace.id)
  // 指定已有工作区时只读复用，避免自动覆盖数据或重复调用入库模型。
  if (!existing) {
    for (const name of setup.names) {
      const form = new FormData()
      form.append('file', new Blob([files.get(name)]), name)
      await request(token, path, 'POST', form)
    }
  }
  const deadline = Date.now() + 900000
  while (Date.now() < deadline) {
    const docs = await request(token, path)
    if (docs.length !== setup.names.length || !setup.names.every(name => docs.some(d => d.name === name))) {
      throw new Error('测评工作区文档与固定题集不匹配')
    }
    if (docs.some(d => d.status === 'FAILED')) throw new Error('文档入库失败，请先在文档管理页检查')
    if (docs.every(d => d.status === 'READY')) {
      return { workspaceId: workspace.id, name: base ? '三文档回归' : '扩展语料对照',
        dataset: setup.dataset, questions: setup.questions, documentHashes }
    }
    await wait(1000)
  }
  throw new Error('等待文档就绪超时，请检查 Kafka 和向量服务')
}

export async function monitor(token, id) {
  const deadline = Date.now() + 3 * 3600000
  let completed = -1
  while (Date.now() < deadline) {
    const run = await request(token, '/admin/evaluations/' + id)
    if (completed !== run.processed) {
      completed = run.processed
      console.info(run.status, completed + '/' + run.config.questionCount)
    }
    if (!['QUEUED', 'RUNNING'].includes(run.status)) return run
    await wait(2000)
  }
  throw new Error('客户端停止等待，服务端记录仍可在管理页查看')
}

async function main() {
  if (process.argv.slice(2).some(arg => !['--answers', '--base', '--check'].includes(arg))) {
    throw new Error('仅支持 --base、--answers 和 --check')
  }
  const token = process.env.TINYRAG_EVAL_TOKEN
  if (!token) throw new Error('请先设置 TINYRAG_EVAL_TOKEN')
  const answers = process.argv.includes('--answers')
  const input = await prepare(token, process.argv.includes('--base'), process.env.TINYRAG_EVAL_WORKSPACE)
  const { id } = await request(token, '/admin/evaluations', 'POST', { ...input, answers })
  console.info('运行 ID', id)
  const run = await monitor(token, id)
  const directory = new URL('../data/evaluations/', import.meta.url)
  await mkdir(directory, { recursive: true })
  const path = new URL(id + '.json', directory)
  await writeFile(path, JSON.stringify(run, null, 2) + '\n', { mode: 0o600 })
  console.info('报告', fileURLToPath(path))
  console.info(run.config.embedding, run.config.chat || '未调用聊天模型')
  if (run.summary) console.table({ BM25: run.summary.lexical, KNN: run.summary.vector, Hybrid: run.summary.hybrid })
  if (run.status !== 'COMPLETED') throw new Error(run.error || '测评未完成')
  const { hybrid, refused, refusalTotal, matchedCitations, citations } = run.summary
  if (answers) console.info('严格拒答', refused + '/' + refusalTotal, '引用匹配', citations ? matchedCitations + '/' + citations : '未测')
  // 门槛来自项目的验收目标。检索模式跳过拒答门槛，模型失败不会被当作通过。
  if (process.argv.includes('--check')) {
    if (!hybrid.total || hybrid.hits / hybrid.total < 0.8) throw new Error('混合检索 Hit@5 低于 80%')
    if (answers && (!refusalTotal || refused / refusalTotal < 0.8)) throw new Error('严格拒答率低于 80%')
    console.info('已测指标达到验收门槛')
  }
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  main().catch(error => { console.error(error.message); process.exitCode = 1 })
}
