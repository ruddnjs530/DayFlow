export class ApiError extends Error {
  constructor(readonly status: number, readonly code?: string) {
    super(`HTTP ${status}`)
  }
}

export function apiPath(path: string, params: Record<string, string | boolean | undefined>) {
  const query = new URLSearchParams()
  for (const [name, value] of Object.entries(params)) {
    if (value !== undefined) query.set(name, String(value))
  }
  return query.size ? `${path}?${query}` : path
}

export async function api<T>(path: string, method = 'GET', body?: unknown): Promise<T> {
  const headers = new Headers()
  if (method !== 'GET') {
    const csrf = await api<{ headerName: string; token: string }>('/api/auth/csrf')
    headers.set(csrf.headerName, csrf.token)
  }
  if (body !== undefined) headers.set('Content-Type', 'application/json')

  const response = await fetch(path, {
    method, headers, credentials: 'same-origin', cache: 'no-store',
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (!response.ok) {
    if (response.status === 401 && path !== '/api/me' && !path.startsWith('/api/auth/')) {
      window.dispatchEvent(new Event('dayflow:session-expired'))
    }
    const error: { code?: string } | null = await response.json().catch(() => null)
    throw new ApiError(response.status, error?.code)
  }
  if (response.status === 204) return undefined as T
  return response.json() as Promise<T>
}

export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.code === 'JOURNAL_WRITE_DATE_INVALID') return '오늘 날짜의 기록만 작성하거나 수정할 수 있습니다.'
    if (error.status === 400) return '입력한 값과 날짜 범위를 확인해 주세요.'
    if (error.status === 401) return '로그인 정보를 확인해 주세요.'
    if (error.status === 403) return '요청을 처리할 수 없습니다. 화면을 새로 고친 뒤 다시 시도해 주세요.'
    if (error.status === 404) return '요청한 기록을 찾을 수 없습니다.'
    if (error.status === 409) return '이미 사용 중인 이메일이거나 현재 상태에서 수정할 수 없습니다.'
    if (error.status === 429) return '요청 횟수가 너무 많습니다. 잠시 후 다시 시도해 주세요.'
  }
  return '서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.'
}
