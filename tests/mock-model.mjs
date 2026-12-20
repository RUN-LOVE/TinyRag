// 仅用于本机联调。按本轮的随机编号统计请求，不记录问题、文档或凭证。
import { createServer } from 'node:http'
import { setTimeout as wait } from 'node:timers/promises'

const runs = new Map()

function json(res, status, body) {
  res.writeHead(status, { 'Content-Type': 'application/json' })
  res.end(JSON.stringify(body))
}

function counters(text) {
  const id = text.match(/e2e-[0-9a-f]{12}/)?.[0]
  if (!id) return {}
  if (!runs.has(id)) runs.set(id, {})
  return runs.get(id)
}

function arkText({ model, input, encoding_format, instructions, dimensions }) {
  // 多模态接口会把一组输入合成一个向量。每次请求只能带一个问题或一个文档分块。
  if (model !== 'doubao-embedding-vision-251215' || encoding_format !== 'float'
      || !Array.isArray(input) || input.length !== 1 || input[0]?.type !== 'text'
      || typeof input[0].text !== 'string' || !input[0].text.trim()
      || typeof instructions !== 'string' || !instructions.trim()
      || (dimensions !== undefined && dimensions !== 2048)) {
    throw new Error('Invalid Ark text request')
  }
  const text = input[0].text
  const scenario = text.match(/e2e-[0-9a-f]{12} (\w+)/)?.[1]
  if (['index', 'once', 'manual', 'timeout'].includes(scenario) && !instructions.includes('Compress the text')) {
    throw new Error('Expected document instructions')
  }
  if (['query', 'rewritten', 'fallback', 'context'].includes(scenario) && !instructions.includes('Target_modality: text')) {
    throw new Error('Expected query instructions')
  }
  return text
}

async function embeddings(res, body, ark = false) {
  const texts = ark ? [arkText(body)] : [body.input].flat()
  const stats = counters(texts.join(' '))
  for (const text of texts) {
    const test = text.match(/e2e-[0-9a-f]{12} (index|once|manual|timeout|query|rewritten|fallback)\b/)?.[1]
    if (!test) continue
    const attempt = stats[test] = (stats[test] ?? 0) + 1
    // 第一次失败后恢复，或连续失败三次，直到用户手动重试。
    if ((test === 'once' && attempt === 1) || (test === 'manual' && attempt <= 3)) {
      return json(res, 503, { error: { message: 'temporary outage', type: 'server_error' } })
    }
    // 首次调用故意晚于 8 秒租约。旧消费者返回成功时必须被拒绝写入。
    if (test === 'timeout' && attempt === 1) await wait(12500)
  }
  // 方舟在 data.embedding 返回单个向量，OpenAI 兼容接口在 data 数组中按 index 返回。
  const data = ark
    ? { object: 'embedding', embedding: [1, ...Array(2047).fill(0)] }
    : texts.map((_, index) => ({ object: 'embedding', index, embedding: [1, 0, 0, 0, 0, 0, 0, 0] }))
  json(res, 200, { object: 'list', model: body.model, data, usage: { prompt_tokens: 1, total_tokens: 1 } })
}

function completion(input) {
  const { history = [], question, sources } = input
  const id = JSON.stringify(input).match(/e2e-[0-9a-f]{12}/)?.[0]
  const last = history.at(-1)
  const stats = counters(id ?? '')
  const followUp = last?.question?.includes('归档方式') && last?.answer?.includes('冷归档')
  if (!sources) {
    if (!id) return [last ? last.question + ' ' + question : question]
    if (question.includes(id + ' fallback')) return ['非法改写\n多行']
    if (question.includes(id + ' context')) return [question]
    if (!followUp) return [question]
    stats.rewrites = (stats.rewrites ?? 0) + 1
    return [id + ' rewritten 星桥冷归档和热归档分别保留多久？']
  }
  if (!id) return [sources[0].excerpt.slice(0, 150), ' [1]']
  stats.answers = (stats.answers ?? 0) + 1
  // 未收到正确来源、上下文不完整时，不让用例靠固定答案通过。
  if (!sources[0]?.excerpt.includes(id + ' index')) return ['未收到预期文档']
  if (question.includes(id + ' eval-refuse')) return ['当前知识库没有足够依据回答这个问题。']
  if (question.includes(id + ' context-error')) return ['[999]']
  if (question.includes(id + ' context-check')) {
    // 只返回是否匹配，不把历史正文发回客户端。
    const expected = ['它们分别保留多久？', id + ' fallback', id + ' context-next']
    const valid = history.length === 3 && history.every((item, i) => item.question === expected[i])
    return [valid ? '历史截取正确' : '历史截取错误', '[1]']
  }
  if (question.includes(id + ' fallback') || question.includes(id + ' context-next')) return ['归档说明', '[1]']
  if (question.includes('归档方式')) return ['星桥支持冷归档和热归档', '[', '1]。', '[999]']
  if (followUp && question.includes('分别保留多久')) return ['冷归档保留 42 天，', '热归档保留 7 天[1]。']
  return ['缺少历史信息']
}

async function chat(res, body) {
  const parts = completion(JSON.parse(body.messages.at(-1).content))
  res.writeHead(200, { 'Content-Type': 'text/event-stream; charset=utf-8' })
  const chunk = {
    id: 'chatcmpl-test', object: 'chat.completion.chunk',
    created: Math.floor(Date.now() / 1000), model: body.model,
  }
  for (const content of [...parts, null]) {
    const delta = content === null ? {} : { role: 'assistant', content }
    const choices = [{ index: 0, delta, finish_reason: content === null ? 'stop' : null }]
    res.write('data: ' + JSON.stringify({ ...chunk, choices }) + '\n\n')
    await wait(30)
  }
  res.end('data: [DONE]\n\n')
}

createServer(async (req, res) => {
  try {
    const runId = req.url.match(/^\/stats\/(e2e-[0-9a-f]{12})$/)?.[1]
    if (req.method === 'GET' && runId) {
      return json(res, 200, { mock: 'TinyRag-E2E', calls: runs.get(runId) ?? {} })
    }
    if (req.method !== 'POST') return json(res, 404, {})
    req.setEncoding('utf8')
    let raw = ''
    for await (const chunk of req) raw += chunk
    const body = JSON.parse(raw)
    if (req.url === '/api/v3/embeddings/multimodal') return await embeddings(res, body, true)
    if (req.url === '/v1/embeddings') return await embeddings(res, body)
    if (req.url === '/v1/chat/completions') return await chat(res, body)
    json(res, 404, {})
  } catch {
    if (res.headersSent) return res.destroy()
    json(res, 400, { error: { message: 'Unexpected test payload' } })
  }
}).listen(18139, '127.0.0.1', () => console.info('TinyRag 模拟模型已就绪，端口 18139'))
