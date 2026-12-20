import { AdminFailuresPage } from './pages/AdminFailuresPage'
import { BrowserRouter, NavLink, Navigate, Outlet, Route, Routes, useLocation } from 'react-router-dom'
import { BarChart3, BookOpenText, ChevronDown, Database, LayoutGrid, LogOut, MessageSquareText, RefreshCw, Sparkles } from 'lucide-react'
import { useDemo } from './demo/context'
import type { Workspace } from './types'
import { AuthPage } from './pages/AuthPage'
import { WorkspacePage } from './pages/WorkspacePage'
import { DocumentsPage } from './pages/DocumentsPage'
import { ChatPage } from './pages/ChatPage'
import { AdminEvaluationsPage } from './pages/AdminEvaluationsPage'

function HomeRedirect() {
  const { session } = useDemo()
  return <Navigate to={session?.role === 'admin' ? '/admin/failures' : session ? '/workspaces' : '/login'} replace />
}

function RequireLogin() {
  const { session } = useDemo()
  return session ? <Outlet /> : <Navigate to="/login" replace />
}

function RequireAdmin() {
  const { session } = useDemo()
  return session?.role === 'admin' ? <Outlet /> : <Navigate to="/workspaces" replace />
}

function Brand() {
  return <div className="brand"><span className="brand-mark"><Sparkles size={18} strokeWidth={2.4} /></span><span>Tiny<span className="brand-strong">Rag</span><small>知识，让答案有据可依</small></span></div>
}

function UserCard({ role }: { role?: Workspace['role'] }) {
  const { session, logout } = useDemo()
  const label = session?.role === 'admin' ? '平台管理员' : role === 'owner' ? '工作区拥有者' : '团队成员'
  return (
    <div className="user-card">
      <div className="avatar">{session?.name.slice(0, 1) ?? 'U'}</div>
      <div className="user-meta"><strong>{session?.name}</strong><span>{label}</span></div>
      <button className="icon-button" title="退出登录" onClick={logout}><LogOut size={17} /></button>
    </div>
  )
}

function AppShell() {
  const { session, workspaces } = useDemo()
  const location = useLocation()
  const workspaceId = location.pathname.split('/')[2] || workspaces[0]?.id
  const workspace = workspaces.find((item) => item.id === workspaceId)
  return <div className="app-shell">
    <aside className="sidebar">
      <Brand />
      <div className="sidebar-body">
        <div className="sidebar-label">工作台</div>
        <NavLink to="/workspaces" className={({ isActive }) => 'nav-link' + (isActive ? ' active' : '')}><LayoutGrid size={18} /> 工作区总览</NavLink>
        <div className="sidebar-label label-spaced">当前工作区</div>
        <div className="workspace-switch"><span className="workspace-switch-icon">{workspace?.name.slice(0, 1) ?? '工'}</span><span>{workspace?.name ?? '选择工作区'}</span><ChevronDown size={15} /></div>
        {workspaceId && <>
          <NavLink to={'/workspaces/' + workspaceId + '/documents'} className={({ isActive }) => 'nav-link' + (isActive ? ' active' : '')}><BookOpenText size={18} /> 文档管理</NavLink>
          <NavLink to={'/workspaces/' + workspaceId + '/chat'} className={({ isActive }) => 'nav-link' + (isActive ? ' active' : '')}><MessageSquareText size={18} /> 知识问答</NavLink>
        </>}
        {session?.role === 'admin' && <><div className="sidebar-label label-spaced">管理端</div><NavLink to="/admin/failures" className="nav-link"><RefreshCw size={18} /> 失败任务</NavLink></>}
      </div>
      <div className="sidebar-footer"><UserCard role={workspace?.role} /></div>
    </aside>
    <main className="main-area"><div className="topbar"><span>工作空间 / {workspace?.name ?? '总览'}</span></div><Outlet /></main>
    <nav className="mobile-nav" aria-label="移动端导航"><NavLink to="/workspaces"><LayoutGrid size={19} /><span>工作区</span></NavLink>{workspaceId && <><NavLink to={'/workspaces/' + workspaceId + '/documents'}><BookOpenText size={19} /><span>文档</span></NavLink><NavLink to={'/workspaces/' + workspaceId + '/chat'}><MessageSquareText size={19} /><span>问答</span></NavLink></>}{session?.role === 'admin' && <NavLink to="/admin/failures"><BarChart3 size={19} /><span>管理端</span></NavLink>}</nav>
  </div>
}

function AdminShell() {
  const evaluations = useLocation().pathname === '/admin/evaluations'
  return <div className="app-shell admin-shell">
    <aside className="sidebar">
      <Brand />
      <div className="sidebar-body">
        <div className="sidebar-label">平台管理</div>
        <NavLink to="/admin/failures" className="nav-link"><RefreshCw size={18} /> 失败任务</NavLink>
        <NavLink to="/admin/evaluations" className="nav-link"><BarChart3 size={18} /> RAG 测评</NavLink>
        <NavLink to="/workspaces" className="nav-link"><LayoutGrid size={18} /> 返回工作区</NavLink>
      </div>
      <div className="sidebar-footer"><UserCard /></div>
    </aside>
    <main className="main-area">
      <div className="topbar">
        <span>管理平台 / {evaluations ? 'RAG 测评' : '失败任务'}</span>
        {evaluations && <span className="topbar-badge"><Database size={14} /> 历史快照</span>}
      </div>
      <Outlet />
    </main>
    <nav className="mobile-nav" aria-label="移动端导航">
      <NavLink to="/workspaces"><LayoutGrid size={19} /><span>工作区</span></NavLink>
      <NavLink to="/admin/failures"><RefreshCw size={19} /><span>失败任务</span></NavLink>
      <NavLink to="/admin/evaluations"><BarChart3 size={19} /><span>测评管理</span></NavLink>
    </nav>
  </div>
}

function NotFound() {
  return <div className="empty-page"><h1>页面不存在</h1><p>请返回工作台继续浏览。</p><NavLink className="button primary" to="/">返回首页</NavLink></div>
}

export default function App() {
  return <BrowserRouter><Routes>
    <Route path="/" element={<HomeRedirect />} />
    <Route path="/login" element={<AuthPage />} />
    <Route path="/register" element={<AuthPage register />} />
    <Route element={<RequireLogin />}>
      <Route element={<AppShell />}>
        <Route path="/workspaces" element={<WorkspacePage />} />
        <Route path="/workspaces/:workspaceId/documents" element={<DocumentsPage />} />
        <Route path="/workspaces/:workspaceId/chat" element={<ChatPage />} />
      </Route>
      <Route element={<RequireAdmin />}><Route element={<AdminShell />}><Route path="/admin/failures" element={<AdminFailuresPage />} /><Route path="/admin/evaluations" element={<AdminEvaluationsPage />} /></Route></Route>
    </Route>
    <Route path="*" element={<NotFound />} />
  </Routes></BrowserRouter>
}
