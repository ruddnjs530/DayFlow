import { useQuery } from '@tanstack/react-query'
import { NotebookPen } from 'lucide-react'
import { useRef, useState } from 'react'
import type { FormEvent, PointerEvent } from 'react'
import { api, apiPath, ApiError } from './api'
import { addDays, labelDate, monthStart, shiftMonth } from './dates'
import type { Journal } from './models'
import { Empty, ErrorNotice, Loading, Panel, useWorkspaceMutation } from './ui'

const moods: Record<string, string> = { GOOD: '좋음', OKAY: '보통', LOW: '힘듦' }

function moodLabel(mood: string) {
  return Object.hasOwn(moods, mood) ? moods[mood] : mood
}

function JournalForm({ date, entry }: { date: string; entry: Journal | null }) {
  const [content, setContent] = useState(entry?.content ?? '')
  const [mood, setMood] = useState(entry?.mood ?? '')
  const save = useWorkspaceMutation((payload: { content: string; mood: string | null }) =>
    api(`/api/journals/${date}`, 'PUT', payload))
  const dirty = content !== (entry?.content ?? '') || mood !== (entry?.mood ?? '')
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    save.mutate({ content, mood: mood || null })
  }

  return <form className="form-stack journal-form" onSubmit={submit}>
    <label>그날의 기록<textarea name="content" value={content} onChange={event => setContent(event.target.value)}
      placeholder="오늘 기억하고 싶은 일을 적어 보세요." required maxLength={2000} rows={9} /></label>
    <div className="journal-form-footer"><label>기분<select name="mood" value={mood} onChange={event => setMood(event.target.value)}>
      <option value="">선택 안 함</option>
      {mood && !Object.hasOwn(moods, mood) && <option value={mood}>{mood}</option>}
      {Object.entries(moods).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
    </select></label><span className="muted">{content.length} / 2000</span></div>
    <ErrorNotice error={save.error} />
    <div className="form-actions">
      {((save.isSuccess || entry) && !dirty) && <span role="status" className="muted">저장됨</span>}
      <button className="button primary" disabled={save.isPending || !content.trim() || !dirty}><NotebookPen size={16} />기록 저장</button>
    </div>
  </form>
}

function JournalRow({ entry }: { entry: Journal }) {
  const drag = useRef<{ pointerId: number; x: number; scrollLeft: number; moved: boolean } | null>(null)
  const [dragging, setDragging] = useState(false)

  function startDrag(event: PointerEvent<HTMLDivElement>) {
    const body = event.currentTarget
    if (event.pointerType !== 'mouse' || event.button !== 0 || body.scrollWidth <= body.clientWidth) return
    event.preventDefault()
    body.focus({ preventScroll: true })
    drag.current = { pointerId: event.pointerId, x: event.clientX, scrollLeft: body.scrollLeft, moved: false }
    body.setPointerCapture(event.pointerId)
  }

  function moveDrag(event: PointerEvent<HTMLDivElement>) {
    const start = drag.current
    if (start?.pointerId !== event.pointerId) return
    const distance = start.x - event.clientX
    if (!start.moved) {
      if (Math.abs(distance) < 4) return
      start.moved = true
      setDragging(true)
    }
    event.currentTarget.scrollLeft = start.scrollLeft + distance
  }

  function stopDrag(event: PointerEvent<HTMLDivElement>) {
    if (drag.current?.pointerId !== event.pointerId) return
    drag.current = null
    setDragging(false)
  }

  return <li className="journal-row">
    <div className="journal-row-date">
      <time dateTime={entry.date}>{labelDate(entry.date, { month: 'short', day: 'numeric', weekday: 'short' })}</time>
      {entry.mood && <small>{moodLabel(entry.mood)}</small>}
    </div>
    <div className="journal-row-body" tabIndex={0} role="group" aria-label={`${entry.date} 기록 본문`}
      data-dragging={dragging} onPointerDown={startDrag} onPointerMove={moveDrag}
      onPointerUp={stopDrag} onPointerCancel={stopDrag} onLostPointerCapture={stopDrag}>
      <p>{entry.content}</p>
    </div>
  </li>
}

export function JournalPage({ date, today }: { date: string; today: string }) {
  const month = monthStart(date)
  const editable = date === today
  const entry = useQuery({ queryKey: ['workspace', 'journal', date], queryFn: async () => {
    try { return await api<Journal>(`/api/journals/${date}`) } catch (error) {
      if (error instanceof ApiError && error.status === 404) return null
      throw error
    }
  } })
  const history = useQuery({ queryKey: ['workspace', 'journal-list', month], queryFn: () => api<Journal[]>(
    apiPath('/api/journals', { from: month, to: addDays(shiftMonth(month, 1), -1) })) })

  return <div className="journal-layout">
    <Panel title={editable ? '오늘 기록' : `${labelDate(date, { month: 'long', day: 'numeric' })} 기록`}
      action={editable ? <time className="muted" dateTime={date}>{labelDate(date, { month: 'short', day: 'numeric' })}</time> : <small>읽기 전용</small>}>
      <ErrorNotice error={entry.error} />
      {entry.isPending && <Loading />}
      {entry.isSuccess && (editable ? <JournalForm key={date} date={date} entry={entry.data} />
        : entry.data ? <div className="journal-readonly">
          <p className="journal-preview">{entry.data.content}</p>
          {entry.data.mood && <small>기분 {moodLabel(entry.data.mood)}</small>}
        </div> : <Empty>작성된 기록이 없습니다.</Empty>)}
    </Panel>
    <Panel title={labelDate(month, { year: 'numeric', month: 'long' }) + ' 기록'}>
      <ErrorNotice error={history.error} />
      {history.isPending && <Loading />}
      {history.data?.length === 0 && <Empty>이 달에 작성한 기록이 없습니다.</Empty>}
      {history.data && <ul className="history-list">{history.data.map(item => <JournalRow key={item.id} entry={item} />)}</ul>}
    </Panel>
  </div>
}
