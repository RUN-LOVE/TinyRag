import { useEffect, useRef, useState, type FormEvent } from 'react'
import { UserPlus, X } from 'lucide-react'
import { api } from '../api'
import type { Workspace, WorkspaceMember } from '../types'
import './WorkspaceMembers.css'

type Props = { workspace: Workspace; onClose: () => void }

export function WorkspaceMembers({ workspace, onClose }: Props) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [members, setMembers] = useState<WorkspaceMember[] | null>(null)
  const [account, setAccount] = useState('')
  const [removingId, setRemovingId] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const endpoint = `/workspaces/${workspace.id}/members`

  useEffect(() => {
    const modal = dialog.current
    modal?.showModal()
    const controller = new AbortController()
    void api<WorkspaceMember[]>(endpoint, { signal: controller.signal })
      .then(setMembers)
      .catch((cause) => {
        if (!controller.signal.aborted) setError(cause instanceof Error ? cause.message : '成员加载失败')
      })
    return () => {
      controller.abort()
      modal?.close()
    }
  }, [endpoint])

  async function add(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const value = account.trim()
    if (!value || !members || busy) return
    setBusy(true)
    setError('')
    setRemovingId(null)
    try {
      const added = await api<WorkspaceMember>(endpoint, {
        method: 'POST',
        body: JSON.stringify(value.includes('@') ? { email: value } : { name: value }),
      })
      setMembers([...members, added])
      setAccount('')
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '添加成员失败')
    } finally {
      setBusy(false)
    }
  }

  async function remove(id: string) {
    if (!members || busy || id !== removingId) return
    setBusy(true)
    setError('')
    try {
      await api(`${endpoint}/${id}`, { method: 'DELETE' })
      setMembers(members.filter((member) => member.id !== id))
      setRemovingId(null)
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '移除成员失败')
    } finally {
      setBusy(false)
    }
  }

  return (
    <dialog className="modal member-modal" ref={dialog} aria-labelledby="member-title" onCancel={onClose}>
      <div className="modal-head">
        <div>
          <h2 id="member-title">成员管理</h2>
          <p>{workspace.name} · 成员可以查看文档并提问，个人对话仅自己可见。</p>
        </div>
        <button className="icon-button" aria-label="关闭成员管理" onClick={onClose}><X size={19} /></button>
      </div>
      <form className="modal-form" onSubmit={add}>
        <label htmlFor="member-account">用户名或注册邮箱</label>
        <div className="member-entry">
          <input
            id="member-account" name="memberAccount" value={account} autoFocus required maxLength={190}
            disabled={busy} placeholder="输入已注册的账号"
            onChange={(event) => setAccount(event.target.value)}
          />
          <button className="button primary" disabled={!members || busy || !account.trim()}>
            <UserPlus size={16} /> 添加
          </button>
        </div>
      </form>
      {error && <div role="alert" className="form-error">{error}</div>}
      {!members && !error && <p role="status">正在加载成员…</p>}
      {members && (
        <div aria-live="polite">
          <strong>{members.length} 位成员</strong>
          <ul>
            {members.map((member) => (
              <li key={member.id}>
                <div>
                  <strong>{member.name}</strong>
                  <small>{member.emailHint}</small>
                </div>
                {member.role === 'owner' ? <span>拥有者</span> : removingId === member.id ? (
                  <>
                    <button className="text-button" disabled={busy} onClick={() => setRemovingId(null)}>取消</button>
                    <button className="text-button remove" disabled={busy} onClick={() => void remove(member.id)}>确认移除</button>
                  </>
                ) : (
                  <button className="text-button" disabled={busy} onClick={() => setRemovingId(member.id)}>移除</button>
                )}
              </li>
            ))}
          </ul>
        </div>
      )}
    </dialog>
  )
}
