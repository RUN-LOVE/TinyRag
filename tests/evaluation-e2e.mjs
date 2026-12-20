// 只在隔离库内用合成账号、字符向量和模拟聊天检查评分逻辑。
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { setTimeout as wait } from 'node:timers/promises'

const db = process.env.TINYRAG_TEST_DB || ''
assert.match(db, /^tinyrag_(?:it|eval|test)_[a-f0-9]{8,20}$/)
process.env.TINYRAG_EVAL_URL = 'http://127.0.0.1:18138'
const { request, monitor } = await import('./evaluate.mjs')
const marker = 'e2e-' + randomBytes(6).toString('hex')
const probe = await fetch(process.env.TINYRAG_EVAL_URL + '/api/auth/me', { redirect: 'error' })
assert.equal(probe.headers.get('server'), 'TinyRag-E2E')
const stats = await fetch('http://127.0.0.1:18139/stats/' + marker, { redirect: 'error' })
assert.equal((await stats.json()).mock, 'TinyRag-E2E')

function register(name) {
  return request('', '/auth/register', 'POST', {
    name, email: name + marker + '@example.test', password: randomBytes(16).toString('hex'),
  })
}

const admin = await register('admin')
const user = await register('user')
const email = 'admin' + marker + '@example.test'
const granted = execFileSync('docker', ['compose', 'exec', '-T', 'postgres', 'psql', '-U', 'tinyrag',
  '-d', db, '-XAtq', '-v', 'ON_ERROR_STOP=1', '-c',
  "UPDATE app_users SET role='admin' WHERE email='" + email + "' RETURNING id"], { encoding: 'utf8' })
assert.equal(granted.trim(), admin.id)
const root = '/admin/evaluations'
const api = (...args) => request(admin.token, ...args)
const workspaceId = (await api('/workspaces'))[0].id
const other = (await request(user.token, '/workspaces'))[0].id
const path = '/workspaces/' + workspaceId + '/documents'
const form = new FormData()
form.append('file', new Blob([marker + ' index 星桥支持冷归档和热归档。']), 'guide.txt')
await api(path, 'POST', form)
let doc
for (let i = 0; i < 60; i++) {
  doc = (await api(path))[0]
  if (doc.status === 'READY') break
  await wait(500)
}
assert.equal(doc.status, 'READY')
const evidence = [{ document: doc.name, quote: '冷归档' }]
const known = { id: '1', scene: '事实', question: marker + ' 归档方式', answerable: true, evidence }
const unknown = { id: '2', scene: '拒答', question: marker + ' eval-refuse', answerable: false, evidence: [] }
const bad = { ...known, id: '3', question: marker + ' context-error' }
const input = { workspaceId, name: '模拟问答异常回归', dataset: 'mock-chat-test', questions: [known, unknown, bad], answers: true }
const submit = body => api(root, 'POST', body)
await assert.rejects(request(user.token, root), { status: 403 })
await assert.rejects(request(user.token, root, 'POST', input), { status: 403 })
await assert.rejects(submit({ ...input, workspaceId: other }), { status: 403 })
await assert.rejects(submit({ ...input, questions: [known, known] }), { status: 400 })
await assert.rejects(submit({ ...input, questions: [{ ...known, evidence: [] }] }), { status: 400 })
await assert.rejects(submit({ ...input, documentHashes: { 'guide.txt': '0'.repeat(64) } }), { status: 400 })

const { id } = await submit(input)
await assert.rejects(request(user.token, root + '/' + id), { status: 403 })
const run = await monitor(admin.token, id)
assert.equal(run.status, 'PARTIAL')
assert.deepEqual(run.results.map(r => r.status), ['PASS', 'PASS', 'ERROR'])
assert.equal(run.summary.matchedCitations, 1)
assert.equal(run.summary.refused, 1)
assert.equal(run.summary.refusalTotal, 1)
assert.equal(run.summary.answersChecked, 1)
assert.equal(run.summary.hybrid.total, 2)
assert.equal(run.summary.errors, 1)
assert.equal(run.config.chat, 'mock-chat')
assert.match(run.config.embedding, /^(local:char-hash-v1|.*mock-embedding.*)$/)

// 生成失败应保留检索结果。删除原文后仍能读取相同的快照和每道题的记录。
await api(path + '/' + doc.id, 'DELETE')
assert.deepEqual(await api(root + '/' + id), run)
assert.deepEqual((await api(root)).find(r => r.id === id).results, [])
console.info('权限隔离、输入校验、拒答、引用、生成失败和快照回读均通过')
