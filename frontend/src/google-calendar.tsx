import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './api'
import { ErrorNotice, Loading, Panel } from './ui'

const endpoint = '/api/integrations/google'

type GoogleStatus = {
  configured: boolean
  connected: boolean
  calendarId: string | null
  lastSyncedAt: string | null
  pendingCount: number
  failedCount: number
  lastSyncFailed: boolean
  reauthorizationRequired: boolean
  calendars: { id: number; name: string; color: string; primary: boolean; writable: boolean; visible: boolean }[]
}

const oauthMessages = new Map([
  ['denied', 'Google Calendar 접근을 승인하지 않았습니다.'],
  ['error', 'Google Calendar를 연결하지 못했습니다. 다시 연결해 주세요.'],
  ['sync-failed', 'Google Calendar는 연결됐지만 일정을 가져오지 못했습니다.'],
])

export function GoogleCalendarSettings({ result, timezone }: { result: string | null; timezone: string }) {
  const queries = useQueryClient()
  const statusKey = ['workspace', 'google-calendar']
  const status = useQuery({ queryKey: statusKey, queryFn: () => api<GoogleStatus>(endpoint + '/status') })
  const sync = useMutation({
    mutationFn: () => api<GoogleStatus>(endpoint + '/sync', 'POST'),
    onSuccess: async data => {
      queries.setQueryData(statusKey, data)
      await queries.invalidateQueries({ queryKey: ['workspace'] })
    },
  })
  const disconnect = useMutation({
    mutationFn: () => api<{ revocationFailed: boolean }>(endpoint, 'DELETE'),
    onSuccess: () => queries.invalidateQueries({ queryKey: statusKey }),
  })
  const visibility = useMutation({
    mutationFn: ({ id, visible }: { id: number; visible: boolean }) =>
      api<GoogleStatus>(endpoint + '/calendars/' + id + '/visibility', 'PATCH', { visible }),
    onSuccess: async data => {
      queries.setQueryData(statusKey, data)
      await queries.invalidateQueries({ queryKey: ['workspace'] })
    },
  })
  const busy = sync.isPending || disconnect.isPending || visibility.isPending
  const settings = status.data
  const message = !sync.isSuccess && !disconnect.isSuccess && result ? oauthMessages.get(result) : undefined

  return <Panel title="Google Calendar">
    {message && <p role="alert" className="notice error">{message}</p>}
    <ErrorNotice error={status.error ?? sync.error ?? disconnect.error ?? visibility.error} />
    {disconnect.data?.revocationFailed && <p role="alert" className="notice error">
      DayFlow에서 연결을 해제했습니다. Google 계정의 연결된 앱에서 DayFlow 권한을 삭제해 주세요.
    </p>}
    {status.isPending && <Loading />}
    {settings && !settings.configured && <p className="empty">Google Calendar 연동에 서버 설정이 필요합니다.</p>}
    {settings?.configured && !settings.connected && <>
      <p className="empty">Google Calendar를 연결해 접근 가능한 캘린더의 일정을 동기화할 수 있습니다.</p>
      <a className="button primary" href={endpoint + '/authorize'}>Google Calendar 연결</a>
    </>}
    {settings?.connected && <>
      <p className="empty">연결된 캘린더 {settings.calendarId}</p>
      <p className="empty" role="status">{settings.lastSyncedAt
        ? '마지막 동기화 ' + new Intl.DateTimeFormat('ko-KR', { dateStyle: 'medium', timeStyle: 'short', timeZone: timezone })
          .format(new Date(settings.lastSyncedAt))
        : '완료된 동기화가 없습니다.'}</p>
      {settings.reauthorizationRequired && <p className="notice">
        다른 캘린더를 사용하려면 기존에 연결한 Google 계정으로 새 권한을 승인해 주세요.{' '}
        <a className="text-button" href={endpoint + '/authorize'}>Google 권한 추가</a>
      </p>}
      {!!settings.calendars?.length && <fieldset className="calendar-preferences" disabled={busy}>
        <legend>DayFlow에 표시할 캘린더</legend>
        {settings.calendars.map(calendar => <label className="inline-field" key={calendar.id}>
          <input type="checkbox" checked={visibility.isPending && visibility.variables.id === calendar.id
            ? visibility.variables.visible : calendar.visible}
            onChange={event => visibility.mutate({ id: calendar.id, visible: event.target.checked })} />
          <span className="calendar-color" style={{ backgroundColor: calendar.color }} />
          <span>{calendar.name}{calendar.primary && ' · 기본'}{!calendar.writable && ' · 읽기 전용'}</span>
        </label>)}
      </fieldset>}
      {settings.pendingCount > 0 && <p role="status">Google에 보낼 일정 {settings.pendingCount}건이 대기 중입니다.</p>}
      {settings.failedCount > 0 && <p className="notice error" role="alert">
        Google에 반영하지 못한 일정이 {settings.failedCount}건 있습니다. 다시 동기화할 수 있습니다.
      </p>}
      {settings.lastSyncFailed && !message && <p className="notice error" role="alert">
        Google Calendar와 동기화하지 못했습니다. 연결이 만료된 경우 다시 연결해 주세요.
      </p>}
      <div className="form-actions">
        <button type="button" className="button primary" disabled={busy} onClick={() => sync.mutate()}>
          {sync.isPending ? '동기화 중' : '지금 동기화'}
        </button>
        <button type="button" className="button" disabled={busy} onClick={() => {
          if (window.confirm('Google Calendar 연결을 해제할까요? DayFlow의 일정은 보존됩니다.')) disconnect.mutate()
        }}>연결 해제</button>
      </div>
    </>}
  </Panel>
}
