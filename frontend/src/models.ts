export type Profile = {
  id: number
  email: string
  displayName: string
  preferences: { timezone: string; journalReminderTime: string | null }
}

export type EventItem = {
  id: number
  title: string
  description: string | null
  startAt: string
  endAt: string
  allDay: boolean
  source: string
  googleCalendar?: { id: number; name: string; color: string; writable: boolean; visible: boolean } | null
}

export type Priority = 'LOW' | 'NORMAL' | 'HIGH'

export type Todo = {
  id: number
  title: string
  description: string | null
  dueAt: string | null
  priority: Priority
  completed: boolean
  completedAt: string | null
}

export type Habit = {
  id: number
  name: string
  description: string | null
  active: boolean
  startedOn: string
  archivedOn: string | null
}

export type DayHabit = Pick<Habit, 'id' | 'name' | 'description' | 'active'> & { completed: boolean }

export type HabitDay = { date: string; completed: number; total: number; rate: number }

export type HabitStats = {
  from: string
  to: string
  daily: HabitDay[]
  habits: { habitId: number; currentStreak: number; totalCompleted: number; completedDates: string[] }[]
}

export type Journal = { id: number; date: string; content: string; mood: string | null }

export type Dashboard = {
  date: string
  events: EventItem[]
  todos: Todo[]
  habits: DayHabit[]
  habitSummary: HabitDay
  journal: Journal | null
}
