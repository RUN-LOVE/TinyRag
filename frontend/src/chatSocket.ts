import { getToken } from './api'
import type { ChatMessage, ChatReference, Conversation } from './types'

export interface AcceptedTurn {
  conversation: Conversation
  question: ChatMessage
  reply: ChatMessage
}

type AnswerEvent =
  | { type: 'accepted'; turn: AcceptedTurn }
  | { type: 'delta'; text: string }
  | { type: 'references'; references: ChatReference[] }
  | { type: 'done' }
  | { type: 'error'; text: string }

interface AnswerCallbacks {
  accepted: (turn: AcceptedTurn) => void
  delta: (text: string) => void
  references: (references: ChatReference[]) => void
  done: () => void
  error: (message: string) => void
}

export function streamAnswer(
  workspaceId: string, conversationId: string | null, question: string, callbacks: AnswerCallbacks,
): () => void {
  const token = getToken()
  if (!token) {
    throw new Error('请重新登录后提问。')
  }

  const endpoint = new URL('/ws/chat', window.location.href)
  endpoint.protocol = endpoint.protocol === 'https:' ? 'wss:' : 'ws:'
  const socket = new WebSocket(endpoint)
  let finished = false

  function close() {
    finished = true
    socket.close()
  }

  function fail(message: string) {
    if (finished) return
    close()
    callbacks.error(message)
  }

  socket.onopen = () => {
    // 令牌通过请求帧发送，避免写入握手 URL。
    if (!finished) socket.send(JSON.stringify({ token, workspaceId, conversationId, question }))
  }

  socket.onmessage = (message) => {
    if (finished) return
    let event: AnswerEvent
    try {
      event = JSON.parse(message.data) as AnswerEvent
    } catch {
      fail('无法读取回答，请重试。')
      return
    }

    switch (event.type) {
      case 'accepted':
        callbacks.accepted(event.turn)
        break
      case 'delta':
        callbacks.delta(event.text)
        break
      case 'references':
        callbacks.references(event.references)
        break
      case 'done':
        close()
        callbacks.done()
        break
      case 'error':
        fail(event.text)
        break
    }
  }

  socket.onerror = () => fail('连接问答服务失败，请稍后重试。')
  socket.onclose = () => fail('连接已中断，可以重新提问。')
  return close
}
