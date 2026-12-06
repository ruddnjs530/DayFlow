import { useQuery } from '@tanstack/react-query'
import { CalendarDays, Check, ChevronLeft, ChevronRight, Pencil, Plus, Trash2 } from 'lucide-react'
import { useState } from 'react'
import type { FormEvent } from 'react'
import { api, apiPath } from './api'
import { addDays, labelDate, monthStart, overlapsDay, shiftMonth, weekday } from './dates'
import type { EventItem, Todo } from './models'
import { Empty, ErrorNotice, Loading, Panel, useWorkspaceMutation } from './ui'

type Editing = EventItem | 'new' | null

type EventData = Pick<EventItem, 'title' | 'description' | 'startAt' | 'endAt' | 'allDay'>

type ScheduleItem = { kind: 'event'; item: EventItem } | { kind: 'todo'; item: Todo }

function EventForm({ item, date, onSave, onClose, busy }: {
  item: EventItem | 'new'; date: string; onSave: (data: EventData) => void; onClose: () => void; busy: boolean,
}) {
  const editing = item === 'new' ? undefined : item
  const [allDay, setAllDay] = useState(editing?.allDay ?? false)
  const [range, setRange] = useState(() => ({
    start: editing?.startAt.slice(0, editing.allDay ? 10 : 16) ?? `${date}T09:00`,
    end: editing ? editing.allDay ? addDays(editing.endAt.slice(0, 10), -1) : editing.endAt.slice(0, 16) : `${date}T10:00`,
  }))

  function toggle(checked: boolean) {
    setAllDay(checked)
    setRange(previous => checked
      ? { start: previous.start.slice(0, 10), end: previous.end.slice(0, 10) }
      : { start: `${previous.start}T09:00`, end: `${previous.end}T10:00` })
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const description = String(fields.get('description')).trim()
    if (range.end < range.start) {
      const end = event.currentTarget.elements.namedItem('end') as HTMLInputElement
      end.setCustomValidity('종료일시는 시작일시 이후여야 합니다.')
      end.reportValidity()
      return
    }
    onSave({ title: String(fields.get('title')).trim(), description: description || null, allDay,
      startAt: allDay ? `${range.start}T00:00:00` : range.start,
      endAt: allDay ? `${addDays(range.end, 1)}T00:00:00` : range.end })
  }

  return <form className="form-stack edit-form" onSubmit={submit} onInput={event => {
    (event.currentTarget.elements.namedItem('end') as HTMLInputElement).setCustomValidity('')
  }}>
    <label>제목<input name="title" maxLength={150} defaultValue={editing?.title} required /></label>
    <label className="inline-field"><input type="checkbox" checked={allDay} onChange={event => toggle(event.target.checked)} />종일 일정</label>
    <div className="form-row">
      <label>{allDay ? '시작일' : '시작일시'}<input required name="start" type={allDay ? 'date' : 'datetime-local'} value={range.start}
        onChange={event => setRange(previous => ({ ...previous, start: event.target.value }))} /></label>
      <label>{allDay ? '마지막 날' : '종료일시'}<input required name="end" type={allDay ? 'date' : 'datetime-local'} value={range.end}
        onChange={event => setRange(previous => ({ ...previous, end: event.target.value }))} /></label>
    </div>
    <label>설명<textarea name="description" rows={3} maxLength={2000} defaultValue={editing?.description ?? ''} /></label>
    <div className="form-actions"><button type="button" className="button" onClick={onClose}>취소</button><button className="button primary" disabled={busy}>일정 저장</button></div>
  </form>
}

function DaySchedule({ date, items, loading, onEditTodo }: {
  date: string; items: ScheduleItem[]; loading: boolean; onEditTodo: (item: Todo) => void,
}) {
  const [editing, setEditing] = useState<Editing>(null)
  const save = useWorkspaceMutation(({ item, payload }: { item: Exclude<Editing, null>; payload: EventData }) => {
    if (item === 'new') return api('/api/events', 'POST', payload)
    const modeChanged = item.allDay !== payload.allDay
    return api(`/api/events/${item.id}`, 'PATCH', {
      ...payload,
      startAt: modeChanged || item.startAt.slice(0, 16) !== payload.startAt.slice(0, 16) ? payload.startAt : undefined,
      endAt: modeChanged || item.endAt.slice(0, 16) !== payload.endAt.slice(0, 16) ? payload.endAt : undefined,
    })
  })
  const remove = useWorkspaceMutation((id: number) => api(`/api/events/${id}`, 'DELETE'))

  return <Panel title={labelDate(date, { month: 'long', day: 'numeric', weekday: 'short' })}
    action={<button type="button" className="button primary small" onClick={() => { save.reset(); setEditing('new') }}><Plus size={16} />일정 추가</button>}>
    <ErrorNotice error={save.error ?? remove.error} />
    {editing && <EventForm key={editing === 'new' ? 'new' : editing.id} item={editing} date={date}
      busy={save.isPending} onClose={() => setEditing(null)} onSave={payload => save.mutate({ item: editing, payload }, { onSuccess: () => setEditing(null) })} />}
    {loading && <Loading />}
    {!loading && items.length === 0 && <Empty>이 날의 일정과 마감 할 일이 없습니다.</Empty>}
    {items.length > 0 && <ul className="item-list event-list">{items.map(entry => {
      if (entry.kind === 'todo') {
        const todo = entry.item
        return <li key={`todo-${todo.id}`}><div className="item-main">
          <span className="time-tag calendar-todo-tag">할 일 · {todo.dueAt?.slice(11, 16)}{todo.completed ? ' · 완료' : ''}</span>
          <strong className={todo.completed ? 'done' : ''}>{todo.title}</strong>
        </div><button type="button" className="icon-button" aria-label={`${todo.title} 할 일 수정`} onClick={() => onEditTodo(todo)}><Pencil size={16} /></button></li>
      }
      const event = entry.item
      return <li key={`event-${event.id}`}>
        <div className="item-main"><span className="time-tag">{event.allDay ? '종일' : `${event.startAt.slice(11, 16)} - ${event.endAt.slice(11, 16)}`}</span>
          <strong>{event.title}</strong>
          {event.googleCalendar && <small className="calendar-origin">
            <span className="calendar-color" style={{ backgroundColor: event.googleCalendar.color }} />
            {event.googleCalendar.name}{!event.googleCalendar.writable && ' · 읽기 전용'}
          </small>}
          {event.source === 'GOOGLE' && <small>Google에서 가져옴</small>}
          {event.description && <small>{event.description}</small>}</div>
        {event.googleCalendar?.writable !== false && <div className="item-actions"><button type="button" aria-label={`${event.title} 편집`} className="icon-button"
          onClick={() => { save.reset(); setEditing(event) }}><Pencil size={16} /></button>
          <button type="button" aria-label={`${event.title} 삭제`} className="icon-button danger" disabled={remove.isPending}
            onClick={() => { if (window.confirm(`‘${event.title}’ 일정을 삭제할까요?`)) remove.mutate(event.id, { onSuccess: () => setEditing(null) }) }}><Trash2 size={16} /></button></div>}
      </li>
    })}</ul>}
  </Panel>
}

export function CalendarPage({ date, today, onChangeDate, onEditTodo }: {
  date: string; today: string; onChangeDate: (date: string) => void; onEditTodo: (item: Todo) => void,
}) {
  const first = monthStart(date)
  const gridStart = addDays(first, -weekday(first))
  const gridEnd = addDays(gridStart, 42)
  const events = useQuery({ queryKey: ['workspace', 'events', first], queryFn: () => api<EventItem[]>(
    apiPath('/api/events', { from: `${gridStart}T00:00:00`, to: `${gridEnd}T00:00:00` })) })
  const todos = useQuery({ queryKey: ['workspace', 'calendar-todos', gridStart, gridEnd], queryFn: () => api<Todo[]>(
    apiPath('/api/todos', { from: gridStart, to: gridEnd })) })
  const days = Array.from({ length: 42 }, (_, index) => addDays(gridStart, index))
  function forDate(day: string): ScheduleItem[] {
    const dateEvents = events.data?.filter(item => overlapsDay(item.startAt, item.endAt, day)) ?? []
    const dateTodos = todos.data?.filter(item => item.dueAt?.slice(0, 10) === day) ?? []
    return [...dateEvents.map(item => ({ kind: 'event' as const, item })),
      ...dateTodos.map(item => ({ kind: 'todo' as const, item }))]
  }

  return <div className="calendar-layout">
    <section className="panel calendar-panel" aria-label="월간 캘린더">
      <div className="panel-heading"><h2><CalendarDays size={20} />{labelDate(first, { year: 'numeric', month: 'long' })}</h2>
        <div className="calendar-pager"><button type="button" className="icon-button" aria-label="이전 달" onClick={() => onChangeDate(shiftMonth(first, -1))}><ChevronLeft size={19} /></button>
          <button type="button" className="icon-button" aria-label="다음 달" onClick={() => onChangeDate(shiftMonth(first, 1))}><ChevronRight size={19} /></button></div>
      </div>
      <ErrorNotice error={events.error} />
      {todos.error && <p role="alert" className="notice error">캘린더의 마감 할 일을 불러오지 못했습니다.</p>}
      <div className="calendar-grid">
        {['일', '월', '화', '수', '목', '금', '토'].map(day => <div key={day} className="weekday">{day}</div>)}
        {days.map(day => {
          const entries = forDate(day)
          const eventCount = entries.filter(entry => entry.kind === 'event').length
          const visible = eventCount > 0 && eventCount < entries.length
            ? [entries[0], entries[eventCount]] : entries.slice(0, 2)
          return <div key={day} className={`calendar-day${day === date ? ' selected' : ''}${day.slice(0, 7) !== first.slice(0, 7) ? ' outside' : ''}`}>
            <button type="button" className="calendar-day-select" onClick={() => onChangeDate(day)} aria-pressed={day === date}
              aria-label={`${day} 일정 ${eventCount}개, 할 일 ${entries.length - eventCount}개`}>
              <strong className={day === today ? 'today-mark' : ''}>{Number(day.slice(8))}</strong>
            </button>
            {visible.map(entry => entry.kind === 'todo'
              ? <button key={`todo-${entry.item.id}`} type="button" className={`calendar-event calendar-todo${entry.item.completed ? ' done' : ''}`}
                aria-label={`${entry.item.title} 할 일${entry.item.completed ? ' 완료' : ''} 수정`} onClick={() => onEditTodo(entry.item)}>
                {entry.item.completed && <Check size={12} aria-hidden="true" />}<span>{entry.item.title}</span></button>
              : <button key={`event-${entry.item.id}`} type="button" className="calendar-event"
                  onClick={() => onChangeDate(day)}>
                {entry.item.googleCalendar && <span className="calendar-color" aria-hidden="true"
                  style={{ backgroundColor: entry.item.googleCalendar.color }} />}
                <span>{entry.item.title}</span>
              </button>)}
            {entries.length > 2 && <button type="button" className="calendar-more" onClick={() => onChangeDate(day)} aria-label={`${day} 항목 더 보기`}>+{entries.length - 2}</button>}
          </div>
        })}
      </div>
    </section>
    <DaySchedule key={date} date={date} items={forDate(date)} loading={events.isPending || todos.isPending} onEditTodo={onEditTodo} />
  </div>
}
