// 只允许测试库和模拟后端。这里需要 docker compose 为本次合成账号授予平台角色。
import assert from 'node:assert/strict'
import { createHash, randomBytes } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { setTimeout as sleep } from 'node:timers/promises'

const db = process.env.TINYRAG_TEST_DB ?? ''
assert.match(db, /^tinyrag_(?:it|test)_[a-f0-9]{8,20}$/, '只能在独立测试库运行')
const id = 'e2e-' + randomBytes(6).toString('hex')
const sha = (data) => createHash('sha256').update(data).digest('hex')
const route = '/admin/ingest-failures'
function sql(query) {
  return execFileSync('docker', ['compose', 'exec', '-T', 'postgres', 'psql',
    '-U', 'tinyrag', '-d', db, '-XAtq', '-v', 'ON_ERROR_STOP=1', '-c', query], { encoding: 'utf8' }).trim()
}

async function api(user, path, method = 'GET', body, expected = 200, extra = {}) {
  const headers = { ...extra }
  if (user) headers.Authorization = 'Bearer ' + user.token
  if (body && !(body instanceof FormData)) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(body)
  }
  const response = await fetch('http://127.0.0.1:18138/api' + path, {
    method, headers, body, redirect: 'error', signal: AbortSignal.timeout(25000),
  })
  assert.equal(response.headers.get('server'), 'TinyRag-E2E', '拒绝对业务后端进行测试')
  if (Array.isArray(expected)) {
    assert.ok(expected.includes(response.status), method + ' ' + path + ' HTTP ' + response.status)
    return response.status
  }
  assert.equal(response.status, expected, method + ' ' + path + ' HTTP ' + response.status)
  const raw = await response.text()
  return raw && JSON.parse(raw)
}

async function register(name) {
  return api(null, '/auth/register', 'POST', { name: name + id, email: name + id + '@example.test',
    password: randomBytes(16).toString('hex') })
}

async function waitFor(check, message) {
  for (let i = 0; i < 75; i++) {
    const match = await check()
    if (match) return match
    await sleep(800)
  }
  throw new Error(message)
}

const mock = await (await fetch('http://127.0.0.1:18139/stats/' + id, { redirect: 'error' })).json()
assert.equal(mock.mock, 'TinyRag-E2E')
const user = await register('owner')
const admin = await register('admin')
const workspace = (await api(user, '/workspaces'))[0].id
const root = '/workspaces/' + workspace
const uploads = root + '/uploads'
const docs = root + '/documents'
assert.equal(sql("SELECT count(*) FROM app_users WHERE email='admin" + id + "@example.test'"), '1')
sql("UPDATE app_users SET role='admin' WHERE email='admin" + id + "@example.test'")
await api(user, route, 'GET', null, 403)

// 分片摘要正确但整份文件与初始化时声明的摘要不一致，不得创建文档或投递任务。
const wrong = await api(user, uploads, 'POST', { name: 'wrong.txt', sizeBytes: 4, sha256: sha('good') })
const badPart = new FormData()
badPart.append('file', new Blob(['oops']), 'blob')
await api(user, uploads + '/' + wrong.uploadId + '/parts/0', 'PUT', badPart, 204, { 'X-Chunk-SHA256': sha('oops') })
await api(user, uploads + '/' + wrong.uploadId + '/complete', 'POST', null, 409)
assert.deepEqual((await api(user, uploads + '/' + wrong.uploadId)).uploaded, [])
assert.equal((await api(user, docs)).length, 0)
assert.match(wrong.uploadId, /^[0-9a-f-]{36}$/)
sql("UPDATE upload_sessions SET expires_at=now()-interval '1 minute' WHERE id='" + wrong.uploadId + "'")
await api(user, uploads + '/' + wrong.uploadId, 'GET', null, 404)
console.info('通过：错文件拒绝合并，位图清零，过期任务不可访问')

// 空格会被解析器折叠，覆盖跨字节的位图同时只生成一个文本块。
const bytes = Buffer.concat([Buffer.from(id + ' manual '), Buffer.alloc(4 * 1024 * 1024, 32), Buffer.from('结束')])
const spec = { name: id + '.txt', sizeBytes: bytes.length, sha256: sha(bytes) }
const start = () => api(user, uploads, 'POST', spec)
const state = await start()
const path = uploads + '/' + state.uploadId
assert.equal(state.partCount, 9)
await api(admin, path, 'GET', null, 403)
async function part(index, expected = 204, badDigest = false) {
  const slice = bytes.subarray(index * state.partSize, (index + 1) * state.partSize)
  const form = new FormData()
  form.append('file', new Blob([slice]), 'blob')
  await api(user, path + '/parts/' + index, 'PUT', form, expected, { 'X-Chunk-SHA256': badDigest ? '0'.repeat(64) : sha(slice) })
}

await part(0, 400, true)
await part(9, 400)
await Promise.all([part(8), part(2), part(0), part(2)])
await api(user, path + '/complete', 'POST', null, 409)
const resumed = await start()
assert.equal(resumed.uploadId, state.uploadId)
assert.deepEqual(resumed.uploaded, [0, 2, 8])
assert.deepEqual((await api(user, path)).uploaded, resumed.uploaded)
console.info('通过：分片校验、访问隔离、乱序、重复、缺片拒绝与重新初始化续传')
await Promise.all([1, 3, 4, 5].map((i) => part(i)))
await Promise.all([part(6), part(7)])
const merge = () => api(user, path + '/complete', 'POST', null, 202)
const [doc, duplicate] = await Promise.all([merge(), merge()])
assert.equal(duplicate.id, doc.id)
assert.equal((await start()).document.id, doc.id)
assert.match(doc.id, /^[0-9a-f-]{36}$/)
assert.equal(sql("SELECT count(*) FROM documents WHERE id='" + doc.id + "' AND storage_path LIKE 'minio:%'"), '1')
console.info('通过：并发合并、MinIO 原文件保存、工作区内去重')
const failure = await waitFor(async () => (await api(admin, route + '?pending=true')).items
  .find(row => row.documentId === doc.id && row.publishedAt), '未找到已投递的失败任务')
assert.equal(failure.retryCount, 2)
assert.equal(failure.attempt, 3)
assert.equal(failure.stage, '向量化')
assert.equal(failure.sourceTopic, db)
assert.equal(failure.sourcePartition, 0)
assert.ok(failure.sourceOffset >= 0 && failure.canReplay)
const replay = route + '/' + failure.id + '/replay'
await api(user, replay, 'POST', null, 403)
const statuses = await Promise.all([0, 1].map(() => api(admin, replay, 'POST', null, [202, 409])))
assert.deepEqual(statuses.sort(), [202, 409])
await waitFor(async () => (await api(user, docs)).some(row => row.id === doc.id && row.status === 'READY'), '回放超时')
await api(admin, replay, 'POST', null, 409)
const history = (await api(admin, route)).items.find(row => row.id === failure.id)
assert.ok(history.replayedAt && !history.canReplay && history.replayedBy === admin.id)
assert.equal(sql("SELECT count(*) FROM document_chunks WHERE document_id='" + doc.id + "'"), '1')
assert.equal(sql("SELECT count(*) FROM ingest_outbox WHERE document_id='" + doc.id + "' AND failure_id IS NULL"), '4')
assert.equal((await (await fetch('http://127.0.0.1:18139/stats/' + id)).json()).calls.manual, 4)
console.info('通过：连续 503、两次自动重试、死信投递、管理员权限、并发回放仅成功一次、单份向量入库')
await api(user, docs + '/' + doc.id, 'DELETE')

// 永久失败不消耗额外重试预算。由拥有者重新处理后，旧的管理员回放请求仍然无效。
const empty = new FormData()
empty.append('file', new Blob(['    ']), 'empty.txt')
const invalid = await api(user, docs, 'POST', empty, 202)
const dead = await waitFor(async () => (await api(admin, route)).items.find(row =>
  row.documentId === invalid.id && row.publishedAt && row.attempt === 1), '空文件未登记')
assert.equal(dead.retryCount, 0)
assert.equal(dead.stage, '解析')
await api(user, docs + '/' + invalid.id + '/retry', 'POST')
await waitFor(async () => (await api(admin, route)).items.some(row =>
  row.documentId === invalid.id && row.attempt === 2 && row.canReplay && row.publishedAt), '第二次失败未登记')
await api(admin, route + '/' + dead.id + '/replay', 'POST', null, 409)
await api(user, docs + '/' + invalid.id, 'DELETE')
console.info('通过：永久失败直接投递死信，拥有者重试后旧失败记录不可回放')
await api(user, '/auth/logout', 'POST')
await api(admin, '/auth/logout', 'POST')
