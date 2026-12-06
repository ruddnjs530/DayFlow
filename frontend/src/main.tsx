import { QueryClient, QueryClientProvider, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { CalendarDays, CheckSquare, LayoutDashboard, Link2, LogOut, NotebookPen, Sprout, Target } from 'lucide-react'
import { lazy, Suspense, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { createRoot } from 'react-dom/client'
import { api, ApiError } from './api'
import { CalendarPage } from './calendar'
import { DashboardPage } from './dashboard'
import { todayIn } from './dates'
import { GoogleCalendarSettings } from './google-calendar'
import { JournalPage } from './journal'
import type { Profile, Todo } from './models'
import { TodosPage, type TodoPeriod } from './todos'
import { DateControls, ErrorNotice, Loading } from './ui'
import './style.css'

const HabitsPage = lazy(() => import('./habits').then(module => ({ default: module.HabitsPage })))

const navigation = [
  { id: 'dashboard', label: '대시보드', icon: LayoutDashboard },
  { id: 'calendar', label: '일정', icon: CalendarDays },
  { id: 'todos', label: '할 일', icon: CheckSquare },
  { id: 'habits', label: '습관', icon: Target },
  { id: 'journal', label: '하루 기록', icon: NotebookPen },
  { id: 'integrations', label: '외부 연동', icon: Link2 },
] as const

export type View = (typeof navigation)[number]['id']

function Brand() {
  return <div className="brand"><span><Sprout size={22} /></span>DayFlow</div>
}

type Credentials = {
  email: string
  password: string
  displayName: string
  passwordConfirmation: string
  inviteCode: string
}

function SignIn({ onSignIn }: { onSignIn: (profile: Profile) => void }) {
  const [registering, setRegistering] = useState(false)
  const [confirmationError, setConfirmationError] = useState(false)
  const login = useMutation({
    mutationFn: async ({ email, password, displayName, passwordConfirmation, inviteCode }: Credentials) => {
      if (registering) {
        await api('/api/auth/signup', 'POST', { email, password, displayName, passwordConfirmation, inviteCode })
      }
      await api('/api/auth/login', 'POST', { email, password })
      return api<Profile>('/api/me')
    },
    onSuccess: onSignIn,
  })

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    const password = String(data.get('password'))
    const passwordConfirmation = String(data.get('passwordConfirmation') ?? '')
    if (registering && password !== passwordConfirmation) {
      setConfirmationError(true)
      return
    }
    setConfirmationError(false)
    login.mutate({ email: String(data.get('email')), password, passwordConfirmation,
      displayName: String(data.get('displayName') ?? ''), inviteCode: String(data.get('inviteCode') ?? '') })
  }

  return <main className="auth-shell">
    <div className="auth-decor" aria-hidden="true"><Sprout /></div>
    <section className="auth-card">
      <Brand />
      <h1>{registering ? '회원가입' : '로그인'}</h1>
      <form className="form-stack" onSubmit={submit}>
        {registering && <label>표시 이름<input name="displayName" autoComplete="nickname" maxLength={100} required /></label>}
        <label>이메일<input name="email" type="email" autoComplete="username" maxLength={254} required /></label>
        <label>비밀번호<input name="password" type="password" onChange={() => setConfirmationError(false)}
          autoComplete={registering ? 'new-password' : 'current-password'}
          minLength={registering ? 8 : undefined} maxLength={128} required /></label>
        {registering && <>
          <label>비밀번호 확인<input name="passwordConfirmation" type="password" autoComplete="new-password"
            maxLength={128} required aria-invalid={confirmationError} onChange={() => setConfirmationError(false)} /></label>
          {confirmationError && <p role="alert" className="notice error">비밀번호가 일치하지 않습니다.</p>}
          <label>초대 코드 (운영 환경)<input name="inviteCode" type="password" autoComplete="off" maxLength={128} /></label>
        </>}
        <ErrorNotice error={login.error} />
        <button className="button primary" disabled={login.isPending}>{registering ? '가입하고 시작하기' : '로그인'}</button>
      </form>
      <button type="button" className="text-button" disabled={login.isPending} onClick={() => {
        login.reset()
        setConfirmationError(false)
        setRegistering(value => !value)
      }}>{registering ? '로그인 화면으로' : '회원가입'}</button>
    </section>
  </main>
}

function Workspace({ profile, onLogout }: { profile: Profile; onLogout: () => void }) {
  const timezone = profile.preferences.timezone
  const [today, setToday] = useState(() => todayIn(timezone))
  const [date, setDate] = useState(today)
  const [googleResult] = useState(() => new URL(window.location.href).searchParams.get('google'))
  const [view, setView] = useState<View>(googleResult ? 'integrations' : 'dashboard')
  const [todoPeriod, setTodoPeriod] = useState<TodoPeriod>('all')
  const [todoToEdit, setTodoToEdit] = useState<Todo | null>(null)
  const logout = useMutation({ mutationFn: () => api('/api/auth/logout', 'POST'), onSuccess: onLogout })
  const page = navigation.find(item => item.id === view)!

  useEffect(() => {
    if (!googleResult) return
    const url = new URL(window.location.href)
    url.searchParams.delete('google')
    window.history.replaceState(window.history.state, '', url)
  }, [googleResult])

  useEffect(() => {
    const refreshToday = () => setToday(todayIn(timezone))
    refreshToday()
    const timer = window.setInterval(refreshToday, 30_000)
    window.addEventListener('focus', refreshToday)
    return () => {
      window.clearInterval(timer)
      window.removeEventListener('focus', refreshToday)
    }
  }, [timezone])

  function navigate(nextView: View) {
    setTodoToEdit(null)
    setView(nextView)
  }

  function changeDate(nextDate: string) {
    setDate(nextDate)
    if (view === 'todos') setTodoPeriod('selected')
  }

  function editCalendarTodo(todo: Todo) {
    if (todo.dueAt) setDate(todo.dueAt.slice(0, 10))
    setTodoPeriod('selected')
    setTodoToEdit(todo)
    setView('todos')
  }

  return <div className="workspace">
    <aside className="sidebar">
      <Brand />
      <nav aria-label="메인 메뉴">
        {navigation.map(({ id, label, icon: Icon }) => <button type="button" key={id} onClick={() => navigate(id)}
          className={view === id ? 'nav-item current' : 'nav-item'} aria-current={view === id ? 'page' : undefined}>
          <Icon size={19} /><span>{label}</span>
        </button>)}
      </nav>
      <div className="account">
        <span className="avatar" aria-hidden="true">{[...profile.displayName][0]?.toUpperCase()}</span>
        <div className="account-name"><strong>{profile.displayName}</strong><small>{profile.preferences.timezone}</small></div>
        <button className="icon-button" type="button" aria-label="로그아웃" disabled={logout.isPending} onClick={() => logout.mutate()}><LogOut size={17} /></button>
      </div>
    </aside>
    <main className="content">
      <header className="topbar"><h1>{page.label}</h1>{view !== 'integrations' &&
        <DateControls date={date} today={today} onChange={changeDate} />}</header>
      <ErrorNotice error={logout.error} />
      {view === 'dashboard' && <DashboardPage date={date} onNavigate={navigate} today={today} />}
      {view === 'calendar' && <CalendarPage date={date} today={today} onChangeDate={setDate} onEditTodo={editCalendarTodo} />}
      {view === 'todos' && <TodosPage date={date} today={today} period={todoPeriod} onPeriodChange={setTodoPeriod} initialEdit={todoToEdit} />}
      {view === 'habits' && <Suspense fallback={<Loading />}><HabitsPage date={date} today={today} /></Suspense>}
      {view === 'journal' && <JournalPage date={date} today={today} />}
      {view === 'integrations' && <GoogleCalendarSettings result={googleResult} timezone={timezone} />}
    </main>
  </div>
}

function App() {
  const queries = useQueryClient()
  const session = useQuery({
    queryKey: ['me'], retry: false,
    queryFn: async () => {
      try { return await api<Profile>('/api/me') } catch (error) {
        if (error instanceof ApiError && error.status === 401) return null
        throw error
      }
    },
  })

  useEffect(() => {
    if (!session.isSuccess || session.data !== null) return
    queries.removeQueries({ queryKey: ['workspace'] })
  }, [queries, session.data, session.isSuccess])

  useEffect(() => {
    function expire() { void queries.invalidateQueries({ queryKey: ['me'] }) }
    window.addEventListener('dayflow:session-expired', expire)
    return () => window.removeEventListener('dayflow:session-expired', expire)
  }, [queries])

  if (session.isPending) return <main className="auth-shell"><Loading /></main>
  if (session.isError) return <main className="auth-shell"><section className="auth-card"><Brand />
    <ErrorNotice error={session.error} /><button className="button" onClick={() => void session.refetch()}>다시 시도</button>
  </section></main>
  if (!session.data) return <SignIn onSignIn={profile => queries.setQueryData(['me'], profile)} />
  return <Workspace key={session.data.id} profile={session.data} onLogout={() => {
    void queries.cancelQueries({ queryKey: ['me'] }).then(() => queries.setQueryData(['me'], null))
  }} />
}

const queries = new QueryClient({ defaultOptions: { queries: { retry: false } } })
createRoot(document.getElementById('root')!).render(<QueryClientProvider client={queries}><App /></QueryClientProvider>)
