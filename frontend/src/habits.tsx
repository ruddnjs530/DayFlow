import { useQuery } from '@tanstack/react-query'
import { Archive, Check, Pencil, Plus } from 'lucide-react'
import { useState } from 'react'
import type { FormEvent } from 'react'
import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { api, apiPath } from './api'
import { habitRange } from './dates'
import type { Habit, HabitStats } from './models'
import { Empty, ErrorNotice, Loading, Panel, useWorkspaceMutation } from './ui'

type Editing = Habit | 'new' | null
type HabitData = Pick<Habit, 'name' | 'description'>

function HabitForm({ item, busy, onSave, onClose }: {
  item: Habit | 'new'; busy: boolean; onSave: (payload: HabitData) => void; onClose: () => void,
}) {
  const editing = item === 'new' ? undefined : item
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    onSave({ name: String(data.get('name')).trim(), description: String(data.get('description')).trim() || null })
  }
  return <form className="form-stack edit-form" onSubmit={submit}>
    <label>습관 이름<input name="name" required maxLength={100} defaultValue={editing?.name} /></label>
    <label>설명<textarea name="description" rows={2} maxLength={500} defaultValue={editing?.description ?? ''} /></label>
    <div className="form-actions"><button type="button" className="button" onClick={onClose}>취소</button><button className="button primary" disabled={busy}>습관 저장</button></div>
  </form>
}

export function HabitsPage({ date, today }: { date: string; today: string }) {
  const [period, setPeriod] = useState<'week' | 'month'>('week')
  const [editing, setEditing] = useState<Editing>(null)
  const { from, to } = habitRange(date, period)
  const habits = useQuery({ queryKey: ['workspace', 'habits'], queryFn: () => api<Habit[]>('/api/habits') })
  const stats = useQuery({ queryKey: ['workspace', 'habit-stats', from, to],
    queryFn: () => api<HabitStats>(apiPath('/api/habits/stats', { from, to })) })
  const change = useWorkspaceMutation(({ id, day, completed }: { id: number; day: string; completed: boolean }) =>
    api(`/api/habits/${id}/checks/${day}`, 'PUT', { completed }))
  const save = useWorkspaceMutation(({ item, payload }: { item: Exclude<Editing, null>; payload: HabitData }) => item === 'new'
    ? api('/api/habits', 'POST', payload) : api(`/api/habits/${item.id}`, 'PATCH', payload))
  const archive = useWorkspaceMutation((id: number) => api(`/api/habits/${id}`, 'DELETE'))
  const summaries = new Map(stats.data?.habits.map(item => [item.habitId, item]))
  const periodLabel = period === 'week' ? '주간' : '월간'
  const chartDays = stats.data?.daily.map(day => ({ ...day, rate: day.date > today ? null : day.rate }))

  return <div className="page-stack">
    <Panel title="습관 달성률" action={<div className="segments" aria-label="그래프 기간">
      <button type="button" aria-pressed={period === 'week'} onClick={() => setPeriod('week')}>주간</button>
      <button type="button" aria-pressed={period === 'month'} onClick={() => setPeriod('month')}>월간</button>
    </div>}>
      <ErrorNotice error={stats.error} />
      {stats.isPending ? <Loading /> : chartDays && <div className="habit-chart" aria-label={`${periodLabel} 습관 달성률 그래프`}>
        <ResponsiveContainer width="100%" height="100%" minWidth={0}>
          <LineChart data={chartDays} margin={{ top: 12, right: 16, left: -8, bottom: 8 }}>
            <CartesianGrid vertical={false} stroke="#e2ebe5" /><XAxis dataKey="date" tickFormatter={value => String(value).slice(5)}
              tick={{ fontSize: 12, fill: '#52645b' }} tickLine={false} axisLine={false} minTickGap={10} />
            <YAxis domain={[0, 100]} ticks={[0, 25, 50, 75, 100]} tickFormatter={value => `${value}%`}
              tick={{ fontSize: 12, fill: '#52645b' }} tickLine={false} axisLine={false} />
            <Tooltip formatter={value => [`${value}%`, '달성률']} labelFormatter={label => String(label)} />
            <Line dataKey="rate" type="linear" stroke="#35795c" strokeWidth={2.5}
              dot={period === 'week' ? { r: 3, fill: '#35795c' } : false} activeDot={{ r: 5 }} isAnimationActive={false} />
          </LineChart>
        </ResponsiveContainer>
      </div>}
    </Panel>
    <Panel title="습관 기록표" action={<button type="button" className="button primary" onClick={() => { save.reset(); setEditing('new') }}><Plus size={17} />습관 추가</button>}>
      <ErrorNotice error={habits.error ?? change.error ?? save.error ?? archive.error} />
      {editing && <HabitForm key={editing === 'new' ? 'new' : editing.id} item={editing} busy={save.isPending}
        onClose={() => setEditing(null)} onSave={payload => save.mutate({ item: editing, payload }, { onSuccess: () => setEditing(null) })} />}
      {habits.isPending && <Loading />}
      {habits.data?.length === 0 && <Empty>등록한 습관이 없습니다.</Empty>}
      {habits.data && habits.data.length > 0 && stats.data && <div className="table-scroll"><table className="habit-table">
        <thead><tr><th scope="col">습관</th>{stats.data.daily.map(day => <th scope="col" key={day.date}>{day.date.slice(5)}</th>)}<th scope="col">연속 / 전체</th><th scope="col">관리</th></tr></thead>
        <tbody>{habits.data.map(item => {
          const summary = summaries.get(item.id)
          const completed = new Set(summary?.completedDates)
          return <tr key={item.id}>
            <th scope="row"><strong>{item.name}</strong>{!item.active && <small>보관됨</small>}{item.description && <small>{item.description}</small>}</th>
            {stats.data.daily.map(({ date: day }) => {
              const done = completed.has(day)
              const tracked = day >= item.startedOn && (item.archivedOn === null || day <= item.archivedOn)
              return <td key={day}>{tracked ? <button type="button" className="check-button" aria-label={`${item.name} ${day} 체크`}
                aria-pressed={done} disabled={!item.active || day > today || change.isPending}
                onClick={() => change.mutate({ id: item.id, day, completed: !done })}>{done && <Check size={14} />}</button> : <span className="muted">–</span>}</td>
            })}
            <td className="streak">{summary?.currentStreak ?? 0}일 / {summary?.totalCompleted ?? 0}회</td>
            <td>{item.active && <div className="item-actions">
              <button type="button" className="icon-button" aria-label={`${item.name} 편집`} onClick={() => { save.reset(); setEditing(item) }}><Pencil size={16} /></button>
              <button type="button" className="icon-button" aria-label={`${item.name} 보관`} disabled={archive.isPending}
                onClick={() => { if (window.confirm(`‘${item.name}’ 습관을 보관할까요?`)) archive.mutate(item.id, { onSuccess: () => setEditing(null) }) }}><Archive size={16} /></button>
            </div>}</td>
          </tr>
        })}</tbody>
      </table></div>}
    </Panel>
  </div>
}
