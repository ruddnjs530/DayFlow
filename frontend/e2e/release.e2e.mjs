import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { mkdir } from 'node:fs/promises'
import { join } from 'node:path'
import test from 'node:test'
import { chromium } from 'playwright-core'

const releaseUrl = process.env.DAYFLOW_RELEASE_URL
const captures = process.env.DAYFLOW_RELEASE_SCREENSHOTS
const invitedEmail = process.env.DAYFLOW_RELEASE_SIGNUP_EMAIL
const inviteCode = process.env.DAYFLOW_RELEASE_SIGNUP_INVITE_CODE

test('the HTTPS release serves the app and persists core changes through MySQL', {
  skip: !releaseUrl, timeout: 90_000,
}, async () => {
  const url = new URL(releaseUrl)
  assert.equal(url.protocol, 'https:')
  const local = ['localhost', '127.0.0.1'].includes(url.hostname)
  const executablePath = process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE
  const browser = await chromium.launch(executablePath ? { executablePath } : { channel: 'chrome' })
  try {
    const context = await browser.newContext({ ignoreHTTPSErrors: local, viewport: { width: 1440, height: 900 } })
    const page = await context.newPage()
    page.setDefaultTimeout(10_000)
    const errors = []
    page.on('pageerror', error => errors.push(error.message))
    const button = name => page.getByRole('button', { name, exact: true })
    const text = value => page.getByText(value, { exact: true }).first()
    const navigate = name => page.getByRole('navigation').getByRole('button', { name, exact: true }).click()
    const endpoint = path => new URL(path, url).href

    async function act(method, path, status, click) {
      const [response] = await Promise.all([
        page.waitForResponse(response =>
          response.request().method() === method && new URL(response.url()).pathname === path),
        click(),
      ])
      assert.equal(response.status(), status, method + ' ' + path)
      return response
    }

    async function capture(name) {
      if (!captures) return
      await mkdir(captures, { recursive: true })
      await page.screenshot({ path: join(captures, name + '.png'), fullPage: true })
    }

    const health = await context.request.get(endpoint('/api/health'))
    assert.equal(health.status(), 200)
    assert.equal((await health.json()).status, 'UP')
    assert.equal((await context.request.get(endpoint('/api/me'))).status(), 401)
    const index = await page.goto(url.href)
    assert.equal(index.status(), 200)
    await page.getByRole('heading', { name: '로그인' }).waitFor()

    assert.ok(invitedEmail && inviteCode, 'Set the approved test email and invite code for the release.')
    const email = invitedEmail
    const password = randomUUID()
    const csrfHeaders = async () => {
      const response = await context.request.get(endpoint('/api/auth/csrf'))
      const { headerName, token } = await response.json()
      return { [headerName]: token }
    }
    const deniedSignup = (email, inviteCode) => context.request.post(endpoint('/api/auth/signup'), {
      headers: signupHeaders, data: { email, password, passwordConfirmation: password, inviteCode, displayName: 'Fixture' },
    })
    const signupHeaders = await csrfHeaders()
    assert.equal((await deniedSignup('uninvited-' + randomUUID() + '@example.test', inviteCode)).status(), 403)
    assert.equal((await deniedSignup(email, 'invalid-invite')).status(), 403)
    assert.equal((await deniedSignup(email)).status(), 403)
    await button('회원가입').click()
    await page.getByLabel('표시 이름').fill('DayFlow 데모')
    await page.getByLabel('이메일').fill(email)
    await page.getByLabel('비밀번호', { exact: true }).fill(password)
    await page.getByLabel('비밀번호 확인').fill('different-password')
    await button('가입하고 시작하기').click()
    await page.getByRole('alert').getByText('비밀번호가 일치하지 않습니다.').waitFor()
    await page.getByLabel('비밀번호 확인').fill(password)
    await page.getByLabel('초대 코드 (운영 환경)').fill(inviteCode)
    await act('POST', '/api/auth/signup', 201, () => button('가입하고 시작하기').click())
    await page.getByRole('heading', { name: '대시보드' }).waitFor()
    const cookie = (await context.cookies(url.href)).find(item => item.name === 'JSESSIONID')
    assert.ok(cookie?.secure && cookie.httpOnly && cookie.sameSite === 'Lax')
    const date = await page.getByLabel('선택 날짜').inputValue()

    await navigate('일정')
    await button('일정 추가').click()
    await page.getByLabel('제목').fill('프로젝트 주간 리뷰')
    await page.getByLabel('시작일시').fill(date + 'T14:00')
    await page.getByLabel('종료일시').fill(date + 'T15:00')
    const literalDescription = "이번 주의 기록 <em data-fixture='literal'>표시</em>과 O'Brien의 작업 정리"
    await page.getByLabel('설명').fill(literalDescription)
    const event = await (await act('POST', '/api/events', 201, () => button('일정 저장').click())).json()
    await button('프로젝트 주간 리뷰 편집').click()
    await page.getByLabel('제목').fill('DayFlow 주간 리뷰')
    await act('PATCH', '/api/events/' + event.id, 200, () => button('일정 저장').click())
    await text('DayFlow 주간 리뷰').waitFor()
    await text(literalDescription).waitFor()
    assert.equal(await page.locator('em[data-fixture=literal]').count(), 0)

    await navigate('할 일')
    await button('할 일 추가').click()
    await page.getByLabel('제목').fill('릴리스 체크리스트 작성')
    await page.getByLabel('마감일시').fill(date + 'T17:30')
    await page.getByLabel('우선순위').selectOption('HIGH')
    const todo = await (await act('POST', '/api/todos', 201, () => button('할 일 저장').click())).json()
    await button('릴리스 체크리스트 작성 편집').click()
    await page.getByLabel('제목').fill('릴리스 체크리스트 검토')
    await act('PATCH', '/api/todos/' + todo.id, 200, () => button('할 일 저장').click())
    await act('PATCH', '/api/todos/' + todo.id + '/complete', 200, () => button('릴리스 체크리스트 검토 완료').click())

    await navigate('습관')
    await button('습관 추가').click()
    await page.getByLabel('습관 이름').fill('30분 독서')
    const habit = await (await act('POST', '/api/habits', 201, () => button('습관 저장').click())).json()
    await button('30분 독서 편집').click()
    await page.getByLabel('설명').fill('읽은 내용을 한 문장으로 정리하기')
    await act('PATCH', '/api/habits/' + habit.id, 200, () => button('습관 저장').click())
    const checkPath = '/api/habits/' + habit.id + '/checks/' + date
    const check = button('30분 독서 ' + date + ' 체크')
    for (const completed of [true, false, true]) {
      const response = await act('PUT', checkPath, 200, () => check.click())
      assert.equal((await response.json()).completed, completed)
    }
    await page.getByRole('button', { name: '월간', exact: true }).click()
    await page.getByLabel('월간 습관 달성률 그래프').waitFor()
    await capture('habits')

    await navigate('하루 기록')
    const journalPath = '/api/journals/' + date
    const journal = page.getByLabel('그날의 기록')
    await journal.fill('오늘 계획한 작업을 마무리했다.')
    await page.getByLabel('기분').selectOption('GOOD')
    await act('PUT', journalPath, 200, () => button('기록 저장').click())
    const entry = '일정과 할 일을 정리하고 릴리스 흐름을 확인했다. 내일은 배포 절차를 복습한다.'
    await journal.fill(entry)
    await act('PUT', journalPath, 200, () => button('기록 저장').click())
    await page.getByRole('status').filter({ hasText: '저장됨' }).waitFor()
    await capture('journal')

    await page.reload()
    await text('DayFlow 주간 리뷰').waitFor()
    await text('릴리스 체크리스트 검토').waitFor()
    await text('30분 독서').waitFor()
    await text(entry).waitFor()
    await capture('dashboard')
    await navigate('일정')
    await button('DayFlow 주간 리뷰 편집').waitFor()
    await capture('calendar')

    page.once('dialog', dialog => dialog.accept())
    await act('DELETE', '/api/events/' + event.id, 204, () => button('DayFlow 주간 리뷰 삭제').click())
    await text('DayFlow 주간 리뷰').waitFor({ state: 'hidden' })
    await navigate('할 일')
    page.once('dialog', dialog => dialog.accept())
    await act('DELETE', '/api/todos/' + todo.id, 204, () => button('릴리스 체크리스트 검토 삭제').click())
    await text('릴리스 체크리스트 검토').waitFor({ state: 'hidden' })
    await navigate('습관')
    page.once('dialog', dialog => dialog.accept())
    await act('DELETE', '/api/habits/' + habit.id, 204, () => button('30분 독서 보관').click())
    await text('보관됨').waitFor()

    await act('POST', '/api/auth/logout', 204, () => button('로그아웃').click())
    await page.getByRole('heading', { name: '로그인' }).waitFor()
    assert.equal((await context.request.get(endpoint('/api/me'))).status(), 401)

    await page.getByLabel('이메일').fill(email)
    await page.getByLabel('비밀번호').fill(password)
    await act('POST', '/api/auth/login', 204, () => button('로그인').click())
    await page.getByRole('heading', { name: '대시보드' }).waitFor()
    await text(entry).waitFor()
    assert.equal((await context.request.get(endpoint('/api/me'))).status(), 200)
    const loginHeaders = await csrfHeaders()
    let limited
    for (let index = 0; index < 31; index++) {
      const response = await context.request.post(endpoint('/api/auth/login'), {
        headers: {
          ...loginHeaders, Forwarded: 'for=192.0.2.' + (index + 1),
          'X-Forwarded-For': '198.51.100.' + (index + 1),
        },
        data: { email: 'invalid email', password },
      })
      if (response.status() === 429) {
        limited = response
        break
      }
      assert.equal(response.status(), 400)
    }
    assert.ok(limited, 'Forwarded headers must not bypass the IP rate limit.')
    assert.ok(Number(limited.headers()['retry-after']) > 0)
    assert.deepEqual(errors, [])
  } finally {
    await browser.close()
  }
})
