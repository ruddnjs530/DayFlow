export async function isBackendHealthy(): Promise<boolean> {
  try {
    const response = await fetch('/api/health', {
      cache: 'no-store',
      signal: AbortSignal.timeout(5000),
    })
    if (!response.ok) {
      return false
    }

    const health: { status?: unknown } | null = await response.json()
    return health?.status === 'UP'
  } catch {
    return false
  }
}
