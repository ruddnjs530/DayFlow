import assert from 'node:assert/strict'
import test from 'node:test'
import { chromium } from 'playwright-core'
import { createServer } from 'vite'

test('changing the shared date selects that date while keeping the Todo completion filter', async () => {
  const server = await createServer({ server: { host: '127.0.0.1', port: 0 } })
  try {
    await server.listen()
    const address = server.httpServer.address()
    const executablePath = process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE
    const browser = await chromium.launch(executablePath ? { executablePath } : { channel: 'chrome' })
    try {
      const page = await browser.newPage()
      await page.clock.setFixedTime(new Date('2026-12-05T03:00:00Z'))
      const todos = [
        { id: 1, title: '이전 날짜 할 일', dueAt: '2026-12-04T11:00:00', completed: false },
        { id: 2, title: '선택한 날짜 할 일', dueAt: '2026-12-06T12:00:00', completed: false },
        { id: 3, title: '이미 완료한 할 일', dueAt: '2026-12-06T15:00:00', completed: true },
        { id: 4, title: '오늘 마감 할 일', dueAt: '2026-12-05T10:00:00', completed: false },
      ].map(todo => ({ description: null, priority: 'NORMAL', completedAt: null, ...todo }))

      await page.route('**/api/**', async route => {
        const url = new URL(route.request().url())
        if (url.pathname === '/api/me') {
          await route.fulfill({ json: { id: 1, email: 'todo@example.test', displayName: '테스트',
            preferences: { timezone: 'Asia/Seoul', journalReminderTime: null } } })
        } else if (url.pathname === '/api/dashboard') {
          await route.fulfill({ json: { date: '2026-12-05', events: [], todos: [], habits: [],
            habitSummary: { completed: 0, total: 0, rate: 0 }, journal: null } })
        } else if (url.pathname === '/api/todos') {
          const date = url.searchParams.get('date')
          const completed = url.searchParams.get('completed')
          await route.fulfill({ json: todos.filter(todo => (!date || todo.dueAt.startsWith(date))
            && (completed === null || String(todo.completed) === completed)) })
        } else {
          await route.fulfill({ status: 404 })
        }
      })

      await page.goto(`http://127.0.0.1:${address.port}`)
      await page.getByRole('navigation').getByRole('button', { name: '할 일', exact: true }).click()
      await page.getByLabel('완료 상태').selectOption('open')
      assert.equal(await page.getByLabel('마감 범위').inputValue(), 'all')
      await page.getByText('이전 날짜 할 일', { exact: true }).waitFor()
      await page.getByText('선택한 날짜 할 일', { exact: true }).waitFor()
      await page.getByText('이미 완료한 할 일', { exact: true }).waitFor({ state: 'hidden' })

      await Promise.all([
        page.waitForRequest(request => {
          const url = new URL(request.url())
          return url.pathname === '/api/todos' && url.searchParams.get('date') === '2026-12-06'
            && url.searchParams.get('completed') === 'false'
        }, { timeout: 5000 }),
        page.getByLabel('선택 날짜', { exact: true }).fill('2026-12-06'),
      ])
      assert.equal(await page.getByLabel('마감 범위').inputValue(), 'selected')
      assert.equal(await page.getByLabel('완료 상태').inputValue(), 'open')
      await page.getByText('선택한 날짜 할 일', { exact: true }).waitFor()
      await page.getByText('이전 날짜 할 일', { exact: true }).waitFor({ state: 'hidden' })
      await page.getByText('이미 완료한 할 일', { exact: true }).waitFor({ state: 'hidden' })

      await page.getByLabel('마감 범위').selectOption('today')
      await page.getByText('오늘 마감 할 일', { exact: true }).waitFor()
      await page.getByLabel('마감 범위').selectOption('all')
      await page.getByText('이전 날짜 할 일', { exact: true }).waitFor()
      assert.equal(await page.getByLabel('완료 상태').inputValue(), 'open')
    } finally {
      await browser.close()
    }
  } finally {
    await server.close()
  }
})
