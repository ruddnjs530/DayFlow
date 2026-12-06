import assert from 'node:assert/strict'
import test from 'node:test'
import { chromium } from 'playwright-core'
import { createServer } from 'vite'

test('the selected civil date controls journal reads, and only today can be saved', async () => {
  const server = await createServer({ server: { host: '127.0.0.1', port: 0 } })
  try {
    await server.listen()
    const address = server.httpServer.address()
    const executablePath = process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE
    const browser = await chromium.launch(executablePath ? { executablePath } : { channel: 'chrome' })
    try {
      const page = await browser.newPage({ timezoneId: 'America/Los_Angeles', viewport: { width: 1200, height: 800 } })
      page.setDefaultTimeout(7000)
      await page.clock.setFixedTime(new Date('2026-12-04T16:00:00Z'))
      const writes = []
      const long = `기록의 시작 ${'한 줄로 읽는 긴 하루 기록 '.repeat(22)}기록의 끝`
      const records = new Map([['2026-12-04', { id: 1, date: '2026-12-04', content: long, mood: 'GOOD' }]])
      await page.route('**/api/**', async route => {
        const request = route.request()
        const path = new URL(request.url()).pathname
        if (path === '/api/me') {
          await route.fulfill({ json: { id: 1, email: 'journal@example.test', displayName: '테스트',
            preferences: { timezone: 'Asia/Seoul', journalReminderTime: null } } })
        } else if (path === '/api/dashboard') {
          await route.fulfill({ json: { date: '2026-12-05', events: [], todos: [], habits: [],
            habitSummary: { completed: 0, total: 0, rate: 0 }, journal: null } })
        } else if (path === '/api/auth/csrf') {
          await route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'fixture' } })
        } else if (path === '/api/journals') {
          await route.fulfill({ json: [...records.values()] })
        } else if (path.startsWith('/api/journals/')) {
          const date = path.slice('/api/journals/'.length)
          if (request.method() === 'PUT') {
            writes.push(date)
            const entry = { id: 2, date, ...request.postDataJSON() }
            records.set(date, entry)
            await route.fulfill({ json: entry })
          } else if (records.has(date)) {
            await route.fulfill({ json: records.get(date) })
          } else {
            await route.fulfill({ status: 404 })
          }
        } else {
          await route.fulfill({ status: 404 })
        }
      })

      await page.goto(`http://127.0.0.1:${address.port}`)
      await page.getByRole('navigation').getByRole('button', { name: '하루 기록', exact: true }).click()
      const date = page.getByLabel('선택 날짜', { exact: true })
      const current = page.locator('.journal-layout .panel').first()
      const editor = current.getByLabel('그날의 기록')
      const save = current.getByRole('button', { name: '기록 저장' })
      assert.equal(await date.inputValue(), '2026-12-05')
      await page.getByText('2026-12-05 (토)', { exact: true }).waitFor()
      await editor.fill('짧은 오늘 기록')
      await save.click()
      await current.getByRole('status').filter({ hasText: '저장됨' }).waitFor()
      await editor.fill('짧은 기록 수정')
      await save.click()
      await current.getByRole('status').filter({ hasText: '저장됨' }).waitFor()

      await date.fill('2026-12-04')
      await current.getByRole('heading', { name: '12월 4일 기록' }).waitFor()
      await current.getByText(long, { exact: true }).waitFor()
      await page.getByText('2026-12-04 (금)', { exact: true }).waitFor()
      assert.equal(await editor.count(), 0)

      for (const [selected, heading, weekday] of [['2026-12-03', '12월 3일 기록', '목'], ['2026-12-06', '12월 6일 기록', '일']]) {
        await date.fill(selected)
        await current.getByRole('heading', { name: heading }).waitFor()
        await current.getByText('작성된 기록이 없습니다.', { exact: true }).waitFor()
        await page.getByText(`${selected} (${weekday})`, { exact: true }).waitFor()
        assert.equal(await editor.count(), 0)
        assert.equal(await save.count(), 0)
      }
      assert.deepEqual(writes, ['2026-12-05', '2026-12-05'])
      await page.getByRole('button', { name: '오늘', exact: true }).click()
      await current.getByRole('heading', { name: '오늘 기록', exact: true }).waitFor()
      assert.equal(await editor.inputValue(), '짧은 기록 수정')

      const longRow = page.getByRole('group', { name: '2026-12-04 기록 본문' })
      const shortRow = page.getByRole('group', { name: '2026-12-05 기록 본문' })
      assert.equal(await longRow.textContent(), long)
      assert.equal(await shortRow.evaluate(el => el.scrollWidth === el.clientWidth), true)
      const bounds = await longRow.boundingBox()
      assert.ok(bounds)
      await page.mouse.move(bounds.x + bounds.width - 15, bounds.y + 8)
      await page.mouse.down()
      await page.mouse.move(bounds.x - 25, bounds.y + 8, { steps: 8 })
      await page.mouse.up()
      assert.ok(await longRow.evaluate(el => el.scrollLeft) > 50)
      assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth), true)
    } finally {
      await browser.close()
    }
  } finally {
    await server.close()
  }
})
