import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { setTimeout as wait } from 'node:timers/promises'

const backend = 'http://127.0.0.1:18138'
const origin = process.env.TINYRAG_TEST_ORIGIN ?? 'http://127.0.0.1:15183'
const runId = 'e2e-' + randomBytes(6).toString('hex')
const sessions = new Set()
const documents = new Set()

async function calls() {
  const response = await fetch('http://127.0.0.1:18139/stats/' + runId, { redirect: 'error' })
  const body = await response.json()
  assert.equal(body.mock, 'TinyRag-E2E')
  return body.calls
}

async function api(user, path, method = 'GET', body, expected) {
  const headers = {}
  if (user) headers.Authorization = 'Bearer ' + user.token
  if (body && !(body instanceof FormData)) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(body)
  }
  const response = await fetch(backend + '/api' + path, {
    method, headers, body, redirect: 'error', signal: AbortSignal.timeout(15000),
  })
  assert.equal(response.headers.get('server'), 'TinyRag-E2E', '仅允许隔离测试后端')
  assert.ok(expected ? response.status === expected : response.ok, method + ' ' + path + ' HTTP ' + response.status)
  const text = await response.text()
  return text ? JSON.parse(text) : null
}

async function register(name) {
  const email = name + '-' + runId + '@example.test'
  const password = randomBytes(18).toString('hex')
  const account = await api(null, '/auth/register', 'POST', { email, name: name + runId, password })
  await api(account, '/auth/logout', 'POST')
  await api(account, '/auth/me', 'GET', null, 401)
  const session = await api(null, '/auth/login', 'POST', { email, password })
  sessions.add(session)
  return session
}

async function upload(owner, path, label) {
  const form = new FormData()
  const content = runId + ' ' + label + ' 星桥有冷归档和热归档两种归档方式，分别保留 42 天和 7 天。'
  form.append('file', new Blob([content], { type: 'text/plain' }), label + '.txt')
  const doc = await api(owner, path, 'POST', form, 202)
  documents.add(path + '/' + doc.id)
  return doc.id
}

async function awaitDocument(owner, path, id, expected) {
  const end = Date.now() + 60000
  while (Date.now() < end) {
    const doc = (await api(owner, path)).find(item => item.id === id)
    if (doc?.status === 'FAILED' || doc?.status === 'READY') {
      assert.equal(doc.status, expected, '文档状态异常 ' + id)
      assert.equal(doc.chunks, expected === 'READY' ? 1 : 0)
      return
    }
    await wait(400)
  }
  assert.fail('文档处理超时 ' + id)
}

function ask(user, workspaceId, question, conversationId = null) {
  return new Promise((resolve, reject) => {
    const socket = new WebSocket('ws://127.0.0.1:18138/ws/chat', { headers: { Origin: origin } })
    const events = []
    const timer = setTimeout(() => socket.close(), 30000)
    socket.onopen = () => socket.send(JSON.stringify({ token: user.token, workspaceId, question, conversationId }))
    socket.onmessage = ({ data }) => {
      const event = JSON.parse(data)
      events.push(event)
      if (event.type === 'done' || event.type === 'error') socket.close()
    }
    socket.onerror = () => reject(new Error('WebSocket 连接失败'))
    socket.onclose = () => {
      clearTimeout(timer)
      resolve(events)
    }
  })
}

function checkReply(events, answer, documentId) {
  assert.equal(events[0]?.type, 'accepted')
  assert.ok(!('context' in events[0].turn), '首帧不能重发私有上下文')
  assert.equal(events.at(-1).type, 'done')
  assert.equal(events.at(-2).type, 'references')
  const deltas = events.filter(event => event.type === 'delta')
  assert.ok(deltas.length >= 2, '回答须分段输出')
  assert.equal(deltas.map(event => event.text).join(''), answer)
  const refs = events.at(-2).references
  assert.equal(refs.length, 1)
  assert.equal(refs[0].number, 1)
  assert.equal(refs[0].documentId, documentId)
  assert.ok(refs[0].excerpt.includes(runId + ' index'))
}

async function run() {
  // 注册前先核验两个本机服务，避免将测试数据写到正常应用实例。
  await calls()
  await api(null, '/auth/me', 'GET', null, 401)
  const owner = await register('owner')
  const member = await register('member')
  const [workspace] = await api(owner, '/workspaces')
  const base = '/workspaces/' + workspace.id
  const path = base + '/documents'
  const members = base + '/members'
  console.info('通过：注册、退出、旧令牌失效、重新登录')

  const empty = await ask(owner, workspace.id, runId + ' query 知识库里有什么？')
  assert.equal(empty.at(-1)?.type, 'done')
  assert.match(empty.find(e => e.type === 'delta').text, /没有足够依据/)
  assert.deepEqual(empty.at(-2).references, [])
  assert.deepEqual(await calls(), {})

  const docId = await upload(owner, path, 'index')
  assert.equal(await upload(owner, path, 'index'), docId)
  await awaitDocument(owner, path, docId, 'READY')
  assert.equal((await api(owner, path)).length, 1)
  assert.equal((await calls()).index, 1)
  console.info('通过：空库拒答、上传去重、异步向量化、文档就绪')

  const question = runId + ' query 星桥有哪些归档方式？'
  const followUp = '它们分别保留多久？'
  const firstAnswer = '星桥支持冷归档和热归档[1]。'
  const secondAnswer = '冷归档保留 42 天，热归档保留 7 天[1]。'
  const first = await ask(owner, workspace.id, question)
  checkReply(first, firstAnswer, docId)
  const conversation = first[0].turn.conversation.id
  const second = await ask(owner, workspace.id, followUp, conversation)
  checkReply(second, secondAnswer, docId)
  assert.deepEqual(await calls(), { index: 1, query: 1, rewrites: 1, rewritten: 1, answers: 2 })

  const history = base + '/conversations/' + conversation + '/messages'
  const messages = await api(owner, history)
  assert.deepEqual(messages.map(m => m.content), [question, firstAnswer, followUp, secondAnswer])
  assert.ok(messages.every(m => m.status === 'COMPLETE'))
  assert.deepEqual(messages[1].references, first.at(-2).references)
  assert.deepEqual(messages[3].references, second.at(-2).references)
  console.info('通过：WebSocket 流式输出、引用校验、追问改写后检索、历史消息和引用快照')

  const fallback = await ask(owner, workspace.id, runId + ' fallback', conversation)
  checkReply(fallback, '归档说明[1]', docId)
  assert.equal((await calls()).fallback, 1, '改写不可用时应向量化原问题')
  const failed = await ask(owner, workspace.id, runId + ' context-error', conversation)
  assert.equal(failed.at(-1)?.type, 'error')
  assert.equal((await api(owner, history)).at(-1).status, 'FAILED')
  checkReply(await ask(owner, workspace.id, runId + ' context-next', conversation), '归档说明[1]', docId)
  checkReply(await ask(owner, workspace.id, runId + ' context-check', conversation), '历史截取正确[1]', docId)
  const allMessages = await api(owner, history)
  console.info('通过：原问题回退、失败消息留存、只使用最近三轮成功问答')

  await api(owner, members, 'POST', { name: member.name }, 201)
  await api(owner, members, 'POST', { email: member.email }, 409)
  assert.equal((await api(member, path))[0].id, docId)
  await api(member, members, 'GET', null, 403)
  await api(member, path + '/' + docId, 'DELETE', null, 403)
  await api(member, history, 'GET', null, 404)
  const denied = await ask(member, workspace.id, question, conversation)
  assert.deepEqual(denied.map(event => event.type), ['error'])
  assert.deepEqual(await api(owner, history), allMessages)
  await api(owner, members + '/' + member.id, 'DELETE', null, 204)
  await api(member, path, 'GET', null, 404)
  await api(owner, path + '/' + docId, 'DELETE')
  documents.delete(path + '/' + docId)
  assert.deepEqual(await api(owner, history), allMessages)
  const afterDeletion = await ask(owner, workspace.id, followUp, conversation)
  assert.match(afterDeletion.find(e => e.type === 'delta').text, /没有足够依据/)
  assert.deepEqual(afterDeletion.at(-2).references, [])
  console.info('通过：成员授权和撤销、私人会话隔离、删除文档后保留历史引用')

  for (const label of ['once', 'manual', 'timeout']) {
    const id = await upload(owner, path, label)
    if (label === 'manual') {
      await awaitDocument(owner, path, id, 'FAILED')
      assert.equal((await calls()).manual, 3)
      await api(owner, path + '/' + id + '/retry', 'POST')
    }
    await awaitDocument(owner, path, id, 'READY')
    assert.equal((await calls())[label], label === 'manual' ? 4 : 2)
    console.info('通过：文档恢复场景 ' + label)
  }
}

try {
  await run()
} finally {
  // 即使断言失败，也只删除本轮刚上传的文档并退出新建的会话。
  const [owner] = sessions
  const clean = await Promise.allSettled([...documents].map(path => api(owner, path, 'DELETE')))
  clean.push(...await Promise.allSettled([...sessions].map(user => api(user, '/auth/logout', 'POST'))))
  if (clean.some(item => item.status === 'rejected')) {
    console.error('部分测试数据清理失败，请检查隔离测试库。')
    process.exitCode = 1
  }
}
