import { useQuery } from '@tanstack/react-query'
import { Check, Pencil, Plus, Trash2 } from 'lucide-react'
import { useState } from 'react'
import type { FormEvent } from 'react'
import { api, apiPath } from './api'
import type { Priority, Todo } from './models'
import { Empty, ErrorNotice, Loading, Panel, useWorkspaceMutation } from './ui'

type TodoData = Pick<Todo, 'title' | 'description' | 'dueAt' | 'priority'>
type Editing = Todo | 'new' | null
export type TodoPeriod = 'all' | 'today' | 'selected'

const priorities: Record<Priority, string> = { LOW: '낮음', NORMAL: '보통', HIGH: '높음' }

function TodoForm({ item, busy, onSave, onClose }: {
  item: Todo | 'new'; busy: boolean; onSave: (data: TodoData) => void; onClose: () => void,
}) {
  const editing = item === 'new' ? undefined : item
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    onSave({ title: String(data.get('title')).trim(), description: String(data.get('description')).trim() || null,
      dueAt: String(data.get('dueAt')) || null, priority: data.get('priority') as Priority })
  }
  return <form className="form-stack edit-form" onSubmit={submit}>
    <label>제목<input name="title" required maxLength={150} defaultValue={editing?.title} /></label>
    <div className="form-row">
      <label>마감일시<input type="datetime-local" name="dueAt" defaultValue={editing?.dueAt?.slice(0, 16)} /></label>
      <label>우선순위<select name="priority" defaultValue={editing?.priority ?? 'NORMAL'}>
        {Object.entries(priorities).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
      </select></label>
    </div>
    <label>설명<textarea name="description" rows={3} maxLength={2000} defaultValue={editing?.description ?? ''} /></label>
    <div className="form-actions"><button type="button" className="button" onClick={onClose}>취소</button><button className="button primary" disabled={busy}>할 일 저장</button></div>
  </form>
}

export function TodosPage({ date, today, period, onPeriodChange, initialEdit }: {
  date: string; today: string; period: TodoPeriod; onPeriodChange: (period: TodoPeriod) => void; initialEdit: Todo | null,
}) {
  const [status, setStatus] = useState('all')
  const [editing, setEditing] = useState<Editing>(initialEdit)
  const filterDate = period === 'today' ? today : period === 'selected' ? date : undefined
  const completed = status === 'all' ? undefined : status === 'done'
  const todos = useQuery({ queryKey: ['workspace', 'todos', filterDate, completed],
    queryFn: () => api<Todo[]>(apiPath('/api/todos', { date: filterDate, completed })) })
  const save = useWorkspaceMutation(({ item, payload }: { item: Exclude<Editing, null>; payload: TodoData }) => {
    if (item === 'new') return api('/api/todos', 'POST', payload)
    const priorDueAt = item.dueAt?.slice(0, 16) ?? null
    return api(`/api/todos/${item.id}`, 'PATCH', {
      ...payload, dueAt: payload.dueAt === priorDueAt ? undefined : payload.dueAt,
    })
  })
  const complete = useWorkspaceMutation((item: Todo) => api(`/api/todos/${item.id}/complete`, 'PATCH', { completed: !item.completed }))
  const remove = useWorkspaceMutation((id: number) => api(`/api/todos/${id}`, 'DELETE'))

  return <Panel title="할 일 목록" action={<button type="button" className="button primary" onClick={() => { save.reset(); setEditing('new') }}><Plus size={17} />할 일 추가</button>}>
    <div className="filters">
      <label>마감 범위<select value={period} onChange={event => onPeriodChange(event.target.value as TodoPeriod)}>
        <option value="all">전체 날짜</option><option value="today">오늘 마감</option><option value="selected">선택 날짜</option>
      </select></label>
      <label>완료 상태<select value={status} onChange={event => setStatus(event.target.value)}>
        <option value="all">전체 상태</option><option value="open">미완료</option><option value="done">완료</option>
      </select></label>
    </div>
    <ErrorNotice error={todos.error ?? save.error ?? complete.error ?? remove.error} />
    {editing && <TodoForm key={editing === 'new' ? 'new' : editing.id} item={editing} busy={save.isPending}
      onClose={() => setEditing(null)} onSave={payload => save.mutate({ item: editing, payload }, { onSuccess: () => setEditing(null) })} />}
    {todos.isPending && <Loading />}
    {todos.data?.length === 0 && <Empty>조건에 맞는 할 일이 없습니다.</Empty>}
    {todos.data && <ul className="item-list detailed-list">
      {todos.data.map(item => <li key={item.id}>
        <button type="button" className="check-button" aria-label={`${item.title} 완료`} aria-pressed={item.completed}
          disabled={complete.isPending} onClick={() => complete.mutate(item)}>{item.completed && <Check size={16} />}</button>
        <div className="item-main"><strong className={item.completed ? 'done' : ''}>{item.title}</strong>
          <small>{item.dueAt ? item.dueAt.slice(0, 16).replace('T', ' ') : '마감일 미설정'}</small>
          {item.description && <small>{item.description}</small>}</div>
        <span className={`priority ${item.priority.toLowerCase()}`}>{priorities[item.priority]}</span>
        <div className="item-actions"><button type="button" className="icon-button" aria-label={`${item.title} 편집`}
          onClick={() => { save.reset(); setEditing(item) }}><Pencil size={16} /></button>
          <button type="button" className="icon-button danger" aria-label={`${item.title} 삭제`} disabled={remove.isPending}
            onClick={() => { if (window.confirm(`‘${item.title}’ 할 일을 삭제할까요?`)) remove.mutate(item.id, { onSuccess: () => setEditing(null) }) }}><Trash2 size={16} /></button></div>
      </li>)}
    </ul>}
  </Panel>
}
