import { useMutation, useQueryClient } from '@tanstack/react-query'
import { ChevronLeft, ChevronRight } from 'lucide-react'
import type { ReactNode } from 'react'
import { errorMessage } from './api'
import { addDays, labelDate } from './dates'

export function useWorkspaceMutation<T>(action: (input: T) => Promise<unknown>) {
  const queries = useQueryClient()
  return useMutation({
    mutationFn: action,
    onSuccess: async () => {
      const workspace = { queryKey: ['workspace'] }
      await queries.cancelQueries(workspace)
      await queries.invalidateQueries(workspace)
    },
  })
}

export function ErrorNotice({ error }: { error: unknown }) {
  return error ? <p className="notice error" role="alert">{errorMessage(error)}</p> : null
}

export function Empty({ children }: { children: ReactNode }) {
  return <p className="empty">{children}</p>
}

export function Loading() {
  return <p className="empty" role="status">불러오는 중입니다.</p>
}

export function Panel({ title, action, children }: { title: string; action?: ReactNode; children: ReactNode }) {
  return <section className="panel"><div className="panel-heading"><h2>{title}</h2>{action}</div>{children}</section>
}

export function DateControls({ date, today, onChange }: { date: string; today: string; onChange: (date: string) => void }) {
  return <div className="date-controls">
    <button className="icon-button" type="button" aria-label="이전 날" onClick={() => onChange(addDays(date, -1))}><ChevronLeft size={18} /></button>
    <label className="date-field">
      <span className="date-field-label" aria-hidden="true">{date} ({labelDate(date, { weekday: 'short' })})</span>
      <input type="date" aria-label="선택 날짜" value={date} onChange={event => event.target.value && onChange(event.target.value)} />
    </label>
    <button className="icon-button" type="button" aria-label="다음 날" onClick={() => onChange(addDays(date, 1))}><ChevronRight size={18} /></button>
    <button type="button" className="button small" onClick={() => onChange(today)}>오늘</button>
  </div>
}
