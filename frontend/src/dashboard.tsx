import { useQuery } from '@tanstack/react-query'
import { ArrowRight, Check, NotebookPen } from 'lucide-react'
import { api, apiPath } from './api'
import type { View } from './main'
import type { Dashboard } from './models'
import { Empty, ErrorNotice, Loading, Panel, useWorkspaceMutation } from './ui'

export function DashboardPage({ date, today, onNavigate }: { date: string; today: string; onNavigate: (view: View) => void }) {
  const day = useQuery({ queryKey: ['workspace', 'dashboard', date],
    queryFn: () => api<Dashboard>(apiPath('/api/dashboard', { date })) })
  const todo = useWorkspaceMutation(({ id, completed }: { id: number; completed: boolean }) =>
    api(`/api/todos/${id}/complete`, 'PATCH', { completed }))
  const habit = useWorkspaceMutation(({ id, completed }: { id: number; completed: boolean }) =>
    api(`/api/habits/${id}/checks/${date}`, 'PUT', { completed }))

  if (day.isPending) return <Loading />
  if (day.isError) return <ErrorNotice error={day.error} />
  const { events, todos, habits, habitSummary, journal } = day.data
  function link(label: string, view: View) {
    return <button type="button" className="text-button" onClick={() => onNavigate(view)}>{label}<ArrowRight size={16} /></button>
  }

  return <div className="dashboard-grid">
      <Panel title="일정" action={link('캘린더 열기', 'calendar')}>
        {events.length === 0 ? <Empty>이 날의 일정이 없습니다.</Empty> : <ul className="item-list">
          {events.map(item => <li key={item.id}><span className="time-tag">{item.allDay ? '종일' : item.startAt.slice(0, 10) === date ? item.startAt.slice(11, 16) : '진행 중'}</span>
            <div><strong>{item.title}</strong>{item.googleCalendar && <small className="calendar-origin">
              <span className="calendar-color" style={{ backgroundColor: item.googleCalendar.color }} />
              {item.googleCalendar.name}
            </small>}{item.description && <small>{item.description}</small>}</div></li>)}
        </ul>}
      </Panel>
      <Panel title="할 일" action={link('할 일 열기', 'todos')}>
        <ErrorNotice error={todo.error} />
        {todos.length === 0 ? <Empty>이 날짜에 마감하는 할 일이 없습니다.</Empty> : <ul className="item-list">
          {todos.map(item => <li key={item.id}><button type="button" className="check-button" aria-label={`${item.title} 완료`}
            aria-pressed={item.completed} disabled={todo.isPending} onClick={() => todo.mutate({ id: item.id, completed: !item.completed })}>
            {item.completed && <Check size={15} />}</button><strong className={item.completed ? 'done' : ''}>{item.title}</strong></li>)}
        </ul>}
      </Panel>
      <Panel title="습관" action={link('습관 기록표', 'habits')}>
        <ErrorNotice error={habit.error} />
        {habits.length === 0 ? <Empty>이 날에 기록할 습관이 없습니다.</Empty> : <>
          <div className="progress-label"><span>{habitSummary.completed}/{habitSummary.total} 완료</span><strong>{habitSummary.rate}%</strong></div>
          <div className="progress-track" aria-hidden="true"><span style={{ width: `${habitSummary.rate}%` }} /></div>
          <ul className="item-list">
            {habits.map(item => <li key={item.id}><button type="button" className="check-button" aria-label={`${item.name} 체크`}
              aria-pressed={item.completed} disabled={habit.isPending || !item.active || date > today}
              onClick={() => habit.mutate({ id: item.id, completed: !item.completed })}>{item.completed && <Check size={15} />}</button>
              <strong>{item.name}</strong></li>)}
          </ul>
        </>}
      </Panel>
      <Panel title="하루 기록" action={link(date === today ? journal ? '기록 편집' : '기록 쓰기' : '월별 기록 보기', 'journal')}>
        {journal ? <p className="journal-preview">{journal.content}</p> : <div className="journal-empty"><NotebookPen size={25} /><Empty>아직 작성한 기록이 없습니다.</Empty></div>}
      </Panel>
  </div>
}
