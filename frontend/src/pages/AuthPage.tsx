import { useState, type FormEvent } from 'react'
import { Link, Navigate, useNavigate } from 'react-router-dom'
import { ArrowRight, LockKeyhole, Mail, ShieldCheck, Sparkles, UserRound } from 'lucide-react'
import { useDemo } from '../demo/context'

export function AuthPage({ register = false }: { register?: boolean }) {
  const { session, login } = useDemo()
  const navigate = useNavigate()
  const [name, setName] = useState('林同学')
  const [email, setEmail] = useState('demo@tinyrag.dev')
  const [password, setPassword] = useState('demo123456')
  const [error, setError] = useState('')

  if (session) return <Navigate to={session.role === 'admin' ? '/admin/evaluations' : '/workspaces'} replace />

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (register && name.trim().length < 2) { setError('请输入至少 2 个字的昵称'); return }
    if (!email.includes('@') || password.length < 6) { setError('请输入有效邮箱和至少 6 位密码'); return }
    setError('')
    login('owner', name.trim() || '林同学')
    navigate('/workspaces')
  }

  function enterAdmin() {
    login('admin', '管理员')
    navigate('/admin/evaluations')
  }

  return <div className="auth-layout">
    <div className="auth-story">
      <div className="auth-brand"><span className="brand-mark"><Sparkles size={18} /></span> Tiny<span>Rag</span></div>
      <div className="auth-story-inner"><div className="eyebrow light">TEAM KNOWLEDGE, MADE CLEAR</div><h1>让每一个答案<br />都有出处。</h1><p>上传团队文档，整理知识脉络，让准确的信息在需要的时候被找到。</p><div className="auth-feature"><div className="auth-feature-icon"><ShieldCheck size={20} /></div><div><strong>基于文档的可信问答</strong><span>检索、回答和引用，在同一个工作台完成。</span></div></div></div>
      <div className="auth-story-footer">TinyRag · RAG 知识问答工作台</div>
    </div>
    <div className="auth-panel"><div className="auth-form-wrap"><div className="eyebrow">WELCOME TO TINYRAG</div><h2>{register ? '创建账号' : '欢迎回来'}</h2><p className="muted">{register ? '创建演示账号，开始整理团队知识。' : '进入工作区，继续探索你的知识库。'}</p>
      <form onSubmit={submit} className="auth-form">
        {register && <label><span>昵称</span><div className="input-icon"><UserRound size={17} /><input name="name" value={name} onChange={(event) => setName(event.target.value)} placeholder="你的昵称" /></div></label>}
        <label><span>邮箱</span><div className="input-icon"><Mail size={17} /><input name="email" type="email" value={email} onChange={(event) => setEmail(event.target.value)} placeholder="your@email.com" /></div></label>
        <label><span>密码</span><div className="input-icon"><LockKeyhole size={17} /><input name="password" type="password" value={password} onChange={(event) => setPassword(event.target.value)} placeholder="至少 6 位" /></div></label>
        {error && <div className="form-error" role="alert">{error}</div>}
        <button className="button primary auth-submit" type="submit">{register ? '创建演示账号' : '进入工作区'} <ArrowRight size={17} /></button>
      </form>
      <div className="auth-divider"><span>管理端演示</span></div>
      <button className="button outline auth-admin" onClick={enterAdmin}><ShieldCheck size={17} /> 以平台管理员身份进入</button>
      <p className="auth-switch">{register ? '已有账号？' : '还没有账号？'} <Link to={register ? '/login' : '/register'}>{register ? '返回登录' : '立即注册'}</Link></p>
      <div className="auth-demo-note">当前为前端演示模式：表单仅进行本地校验，不会发送凭据或创建真实账号。</div>
    </div></div>
  </div>
}
