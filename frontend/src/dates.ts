const DAY = 86_400_000

export function todayIn(timezone: string) {
  const parts = new Intl.DateTimeFormat('en', {
    timeZone: timezone, year: 'numeric', month: '2-digit', day: '2-digit',
  }).formatToParts(new Date())
  return ['year', 'month', 'day'].map(type => parts.find(part => part.type === type)?.value).join('-')
}

function dateAtUtc(date: string) {
  return new Date(`${date}T00:00:00Z`)
}

export function addDays(date: string, days: number) {
  return new Date(dateAtUtc(date).getTime() + days * DAY).toISOString().slice(0, 10)
}

export function monthStart(date: string) {
  return `${date.slice(0, 7)}-01`
}

export function shiftMonth(date: string, months: number) {
  const first = dateAtUtc(monthStart(date))
  first.setUTCMonth(first.getUTCMonth() + months)
  return first.toISOString().slice(0, 10)
}

export function weekday(date: string) {
  return dateAtUtc(date).getUTCDay()
}

export function habitRange(date: string, period: 'week' | 'month') {
  if (period === 'month') return { from: monthStart(date), to: addDays(shiftMonth(date, 1), -1) }
  const from = addDays(date, -weekday(date))
  return { from, to: addDays(from, 6) }
}

export function labelDate(date: string, options: Intl.DateTimeFormatOptions) {
  return new Intl.DateTimeFormat('ko-KR', { ...options, timeZone: 'UTC' }).format(dateAtUtc(date))
}

export function overlapsDay(start: string, end: string, date: string) {
  const from = `${date}T00:00:00`
  const to = `${addDays(date, 1)}T00:00:00`
  const startAt = start.length === 16 ? `${start}:00` : start
  const endAt = end.length === 16 ? `${end}:00` : end
  return startAt < to && (endAt > from || (startAt === endAt && startAt >= from))
}
