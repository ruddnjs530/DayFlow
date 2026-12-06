import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { createHash, randomUUID } from 'node:crypto'
import { createServer } from 'node:http'
import { resolve } from 'node:path'
import test from 'node:test'
import { chromium } from 'playwright-core'
import { createServer as createVite } from 'vite'

const jar = process.env.DAYFLOW_GOOGLE_BROWSER_JAR
const googlePath = '/api/integrations/google'
const fixtureDate = '2026-12-05'

function listen(server) {
  return new Promise((resolve, reject) => {
    server.once('error', reject)
    server.listen(0, '127.0.0.1', () => resolve(server.address().port))
  })
}

function close(server) {
  return new Promise(resolve => server.close(resolve))
}

function remoteEvent(id, summary, etag) {
  return { id, etag, summary, start: { date: fixtureDate }, end: { date: '2026-12-06' } }
}

async function mockGoogle() {
  const state = { created: new Map(), changes: [], failCreate: false, createIds: [], revoked: false,
    channels: new Map(), stoppedChannels: [], cursorRequests: 0, fullRequests: 0,
    planned: remoteEvent('google-original', '계획 캘린더 일정', 'plan-1') }
  const server = createServer(async (request, response) => {
    const url = new URL(request.url, 'http://fixture')
    const reply = (body, status = 200) => {
      response.writeHead(status, { 'Content-Type': 'application/json' })
      response.end(JSON.stringify(body))
    }
    try {
      if (url.pathname === '/favicon.ico') return reply({}, 404)
      const chunks = []
      for await (const part of request) chunks.push(part)
      const body = Buffer.concat(chunks).toString()
      if (url.pathname === '/authorize') {
        state.challenge = url.searchParams.get('code_challenge')
        assert.equal(url.searchParams.get('code_challenge_method'), 'S256')
        assert.deepEqual(url.searchParams.get('scope').split(' '), [
          'https://www.googleapis.com/auth/calendar.events',
          'https://www.googleapis.com/auth/calendar.calendarlist.readonly',
        ])
        const callback = new URL(url.searchParams.get('redirect_uri'))
        callback.searchParams.set('state', url.searchParams.get('state'))
        callback.searchParams.set('code', 'fixture-code')
        response.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' })
        response.end('<a href="' + callback.href.replaceAll('&', '&amp;') + '">테스트 접근 승인</a>')
        return
      }
      if (url.pathname === '/token') {
        const form = new URLSearchParams(body)
        if (form.get('grant_type') === 'authorization_code') {
          assert.equal(form.get('code'), 'fixture-code')
          assert.equal(createHash('sha256').update(form.get('code_verifier')).digest('base64url'), state.challenge)
          return reply({ access_token: 'fixture-access', refresh_token: 'fixture-refresh' })
        }
        assert.equal(form.get('refresh_token'), 'fixture-refresh')
        return reply({ access_token: 'fixture-access' })
      }
      if (url.pathname === '/revoke') {
        assert.equal(new URLSearchParams(body).get('token'), 'fixture-refresh')
        state.revoked = true
        return reply({})
      }
      assert.equal(request.headers.authorization, 'Bearer fixture-access', url.pathname)
      if (url.pathname === '/users/me/calendarList') {
        if (!url.searchParams.has('pageToken')) {
          return reply({ items: [{ id: 'dayflow-browser@example.test', primary: true, summary: '일정',
            accessRole: 'owner', backgroundColor: '#3366ff' }], nextPageToken: 'calendar+two=' })
        }
        assert.equal(url.searchParams.get('pageToken'), 'calendar+two=')
        return reply({ items: [
          { id: 'planning@example.test', summary: '계획', accessRole: 'writer', backgroundColor: '#449955' },
          { id: 'ko.south_korea#holiday@group.v.calendar.google.com', summary: '대한민국의 휴일',
            accessRole: 'reader', backgroundColor: '#bb3355' },
          { id: 'notion@example.test', summary: 'Notion', accessRole: 'writerWithoutPrivateAccess', backgroundColor: '#aa5500' },
        ] })
      }
      const events = '/calendars/dayflow-browser@example.test/events'
      const path = decodeURIComponent(url.pathname)
      const planning = '/calendars/planning@example.test/events'
      if (path.endsWith('/events/watch') && request.method === 'POST') {
        const watch = JSON.parse(body)
        assert.equal(watch.address, 'https://dayflow.example.test' + googlePath + '/webhook')
        assert.equal(watch.type, 'web_hook')
        const channel = { id: watch.id, token: watch.token, resource: 'resource-' + watch.id }
        assert.equal(await state.notify(channel, 1, 'sync'), 204)
        state.channels.set(path.replace(/\/watch$/, ''), channel)
        return reply({ id: channel.id, resourceId: channel.resource, expiration: Date.now() + 86_400_000 })
      }
      if (path === '/channels/stop' && request.method === 'POST') {
        const stopped = JSON.parse(body)
        state.stoppedChannels.push(stopped.id)
        return reply({})
      }
      if (path === planning && request.method === 'GET') {
        assert.ok(!url.searchParams.has('syncToken') || url.searchParams.get('syncToken') === 'plan-cursor')
        return reply({ items: state.planned ? [state.planned] : [], nextSyncToken: 'plan-cursor' })
      }
      if (path === planning + '/google-original') {
        if (request.method === 'PATCH') {
          state.planned = { ...state.planned, ...JSON.parse(body), etag: 'plan-2' }
          return reply({ etag: 'plan-2' })
        }
        if (request.method === 'DELETE') {
          state.planned = null
          return reply({})
        }
      }
      if (path === '/calendars/ko.south_korea#holiday@group.v.calendar.google.com/events' && request.method === 'GET') {
        return reply({ items: [remoteEvent('google-original', '공휴일 일정', 'holiday-1')], nextSyncToken: 'holiday-cursor' })
      }
      if (path === '/calendars/notion@example.test/events' && request.method === 'GET') {
        return reply({ items: [remoteEvent('notion-original', 'Notion 캘린더 일정', 'notion-1')], nextSyncToken: 'notion-cursor' })
      }
      if (path === events && request.method === 'GET') {
        const cursor = url.searchParams.get('syncToken')
        if (cursor) {
          assert.equal(cursor, 'cursor+one=')
          state.cursorRequests++
          if (state.invalidCursor) {
            state.invalidCursor = false
            return reply({}, 410)
          }
          if (state.failPull) {
            state.failPull = false
            return reply({}, 503)
          }
          return reply({ items: state.changes.splice(0), nextSyncToken: cursor })
        }
        if (url.searchParams.has('pageToken')) {
          assert.equal(url.searchParams.get('pageToken'), 'page+two=')
          return reply({ items: [remoteEvent('google-remove', 'Google에서 삭제할 일정', 'etag-1')], nextSyncToken: 'cursor+one=' })
        }
        state.fullRequests++
        if (state.fullEvents) {
          return reply({ items: state.fullEvents, nextSyncToken: 'cursor+one=' })
        }
        return reply({ items: [remoteEvent('google-original', 'Google 원본 일정', 'etag-1')], nextPageToken: 'page+two=' })
      }
      if (path === events && request.method === 'POST') {
        const event = JSON.parse(body)
        state.createIds.push(event.id)
        if (state.created.has(event.id)) return reply({}, 409)
        state.created.set(event.id, event)
        if (state.failCreate) return reply({}, 503)
        return reply({ etag: 'created' })
      }
      if (path.startsWith(events + '/')) {
        const id = path.slice(events.length + 1)
        assert.ok(state.created.has(id))
        if (request.method === 'PATCH') {
          state.created.set(id, { ...state.created.get(id), ...JSON.parse(body) })
          return reply({ etag: 'updated' })
        }
        if (request.method === 'DELETE') {
          state.created.delete(id)
          return reply({})
        }
      }
      reply({}, 404)
    } catch (error) {
      state.error = error
      reply({}, 500)
    }
  })
  const port = await listen(server)
  return { state, origin: 'http://127.0.0.1:' + port, close: () => close(server) }
}

async function awaitHealth(origin, backend, output) {
  for (let i = 0; i < 90; i++) {
    if (backend.exitCode !== null) throw new Error('Test backend exited.\n' + output())
    try {
      const response = await fetch(origin + '/api/health', { signal: AbortSignal.timeout(1000) })
      if (response.ok && (await response.json()).status === 'UP') return
    } catch { /* The backend is still starting. */ }
    await new Promise(resolve => setTimeout(resolve, 750))
  }
  throw new Error('Test backend did not become healthy.\n' + output())
}

async function withGoogleBrowser(automatic, scenario, webhook = automatic) {
  const google = await mockGoogle()
  const reserved = createServer()
  const backendPort = await listen(reserved)
  await close(reserved)
  const backendOrigin = 'http://127.0.0.1:' + backendPort
  google.state.notify = async (channel, message, state = 'exists') => {
    const result = await fetch(backendOrigin + googlePath + '/webhook', {
      method: 'POST', headers: {
        'X-Goog-Channel-ID': channel.id, 'X-Goog-Resource-ID': channel.resource,
        'X-Goog-Channel-Token': channel.token, 'X-Goog-Message-Number': String(message),
        'X-Goog-Resource-State': state,
      },
    })
    return result.status
  }
  let vite, backend, browser
  try {
    vite = await createVite({ cacheDir: 'node_modules/.vite-google-browser',
      server: { host: '127.0.0.1', port: 0, proxy: { '/api': backendOrigin } } })
    await vite.listen()
    const origin = 'http://127.0.0.1:' + vite.httpServer.address().port
    const java = process.env.JAVA_HOME ? resolve(process.env.JAVA_HOME, 'bin', 'java') : 'java'
    backend = spawn(java, ['-jar', resolve(jar), '--server.port=' + backendPort, '--server.address=127.0.0.1',
      '--dayflow.google.authorize-url=' + google.origin + '/authorize',
      '--dayflow.google.token-url=' + google.origin + '/token',
      '--dayflow.google.revoke-url=' + google.origin + '/revoke',
      '--dayflow.google.calendar-url=' + google.origin, '--spring.main.banner-mode=off',
      '--dayflow.google.auto-sync.enabled=' + automatic,
      '--dayflow.google.auto-sync.webhook-url=' + (webhook ? 'https://dayflow.example.test' + googlePath + '/webhook' : ''),
      '--dayflow.google.auto-sync.tick-millis=500', '--dayflow.google.auto-sync.poll-seconds=' + (webhook ? 60 : 1),
      '--dayflow.google.auto-sync.retry-seconds=2'],
    { cwd: resolve('../backend'), windowsHide: true, env: {
      ...process.env, GOOGLE_CLIENT_ID: 'browser-fixture', GOOGLE_CLIENT_SECRET: 'browser-fixture',
      GOOGLE_TOKEN_ENCRYPTION_KEY: Buffer.alloc(32, 7).toString('base64'), GOOGLE_REDIRECT_URI: origin + googlePath + '/callback',
    } })
    let output = ''
    backend.on('error', error => { output += String(error) })
    for (const stream of [backend.stdout, backend.stderr]) {
      stream.on('data', chunk => { output = (output + chunk.toString()).slice(-6000) })
    }
    await awaitHealth(backendOrigin, backend, () => output)
    const executablePath = process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE
    browser = await chromium.launch(executablePath ? { executablePath } : { channel: 'chrome' })
    const page = await browser.newPage()
    page.setDefaultTimeout(12_000)
    const navigate = name => page.getByRole('navigation').getByRole('button', { name, exact: true }).click()
    const button = name => page.getByRole('button', { name, exact: true })
    const text = value => page.getByText(value, { exact: true }).first()
    const response = (method, path) => page.waitForResponse(r => r.request().method() === method && new URL(r.url()).pathname === path)

    await page.goto(origin)
    await button('회원가입').click()
    await page.getByLabel('표시 이름').fill('Phase 03 브라우저 검증')
    await page.getByLabel('이메일').fill(randomUUID() + '@google-browser.example.test')
    const password = randomUUID()
    await page.getByLabel('비밀번호', { exact: true }).fill(password)
    await page.getByLabel('비밀번호 확인').fill(password)
    await button('가입하고 시작하기').click()
    await navigate('외부 연동')
    await page.getByRole('link', { name: 'Google Calendar 연결' }).click()
    await page.getByRole('link', { name: '테스트 접근 승인' }).click()
    await text('연결된 캘린더 dayflow-browser@example.test').waitFor()
    await scenario({ google, page, navigate, button, text, response, origin })
    assert.ifError(google.state.error)
  } finally {
    await browser?.close()
    if (backend?.pid && backend.exitCode === null && backend.signalCode === null) {
      const stopped = new Promise(resolve => backend.once('exit', resolve))
      backend.kill()
      await stopped
    }
    await vite?.close()
    await google.close()
  }
}

test('Chrome and MySQL synchronize with a local Google OAuth and Calendar fixture', { skip: !jar, timeout: 150_000 }, () =>
  withGoogleBrowser(false, async ({ google, page, navigate, button, text, response }) => {
    const planVisibility = page.getByRole('checkbox', { name: '계획', exact: true })
    async function setPlanVisibility(visible) {
      assert.equal(await planVisibility.isChecked(), !visible)
      const [saved] = await Promise.all([
        page.waitForResponse(r => r.request().method() === 'PATCH' && new URL(r.url()).pathname.endsWith('/visibility')),
        planVisibility.click(),
      ])
      assert.equal(saved.status(), 200)
      await planVisibility.and(page.locator(visible ? ':enabled:checked' : ':enabled:not(:checked)')).waitFor()
    }
    await setPlanVisibility(false)
    await navigate('일정')
    await page.getByLabel('선택 날짜').fill(fixtureDate)
    await text('Google 원본 일정').waitFor()
    await text('Google에서 삭제할 일정').waitFor()
    await text('Google에서 가져옴').waitFor()
    await text('공휴일 일정').waitFor()
    await text('Notion 캘린더 일정').waitFor()
    await text('계획 캘린더 일정').waitFor({ state: 'hidden' })
    assert.equal(await button('공휴일 일정 편집').count(), 0)
    assert.equal(await button('공휴일 일정 삭제').count(), 0)
    await page.reload()
    await navigate('외부 연동')
    await setPlanVisibility(true)
    await navigate('일정')
    await page.getByLabel('선택 날짜').fill(fixtureDate)
    await text('계획 캘린더 일정').waitFor()
    await button('계획 캘린더 일정 편집').click()
    await page.getByLabel('제목').fill('수정한 계획')
    await button('일정 저장').click()
    await text('수정한 계획').waitFor()
    assert.equal(google.state.planned.summary, '수정한 계획')
    page.once('dialog', dialog => dialog.accept())
    await button('수정한 계획 삭제').click()
    await text('수정한 계획').waitFor({ state: 'hidden' })
    assert.equal(google.state.planned, null)

    google.state.changes.push(remoteEvent('google-original', 'Google에서 수정한 일정', 'etag-2'), { id: 'google-remove', status: 'cancelled' })
    await navigate('외부 연동')
    const imported = response('POST', googlePath + '/sync')
    await button('지금 동기화').click()
    assert.equal((await imported).status(), 200)
    await navigate('일정')
    await text('Google에서 수정한 일정').waitFor()
    await text('Google에서 삭제할 일정').waitFor({ state: 'hidden' })
    assert.equal(google.state.createIds.length, 0)

    google.state.failCreate = true
    await button('일정 추가').click()
    await page.getByLabel('제목').fill('브라우저에서 만든 일정')
    await button('일정 저장').click()
    await text('브라우저에서 만든 일정').waitFor()
    await navigate('외부 연동')
    await page.getByRole('alert').filter({ hasText: 'Google에 반영하지 못한 일정이 1건' }).waitFor()
    google.state.failCreate = false
    const retried = response('POST', googlePath + '/sync')
    await button('지금 동기화').click()
    assert.equal((await (await retried).json()).failedCount, 0)
    assert.equal(google.state.createIds.length, 2)
    assert.equal(new Set(google.state.createIds).size, 1)
    const id = google.state.createIds[0]
    assert.equal(google.state.created.get(id).start.dateTime, '2026-12-05T00:00:00Z')

    await navigate('일정')
    await button('브라우저에서 만든 일정 편집').click()
    await page.getByLabel('제목').fill('브라우저에서 수정한 일정')
    await button('일정 저장').click()
    await text('브라우저에서 수정한 일정').waitFor()
    assert.equal(google.state.created.get(id).summary, '브라우저에서 수정한 일정')
    page.once('dialog', dialog => dialog.accept())
    await button('브라우저에서 수정한 일정 삭제').click()
    await text('브라우저에서 수정한 일정').waitFor({ state: 'hidden' })
    assert.equal(google.state.created.size, 0)

    await navigate('외부 연동')
    page.once('dialog', dialog => dialog.accept())
    await button('연결 해제').click()
    await page.getByRole('link', { name: 'Google Calendar 연결' }).waitFor()
    assert.equal(google.state.revoked, true)
    await navigate('일정')
    await text('Google에서 수정한 일정').waitFor()
  }))

async function until(predicate) {
  const deadline = Date.now() + 15_000
  while (Date.now() < deadline) {
    const found = await predicate()
    if (found) return found
    await new Promise(resolve => setTimeout(resolve, 150))
  }
  throw new Error('Automatic synchronization did not reach the expected state.')
}

test('Google watch notifications automatically update Chrome and MySQL without duplicating events', {
  skip: !jar, timeout: 150_000,
}, () => withGoogleBrowser(true, async ({ google, page, navigate, button, text, origin }) => {
  const state = google.state
  const channel = await until(() => state.channels.size === 4 && state.channels.get('/calendars/dayflow-browser@example.test/events'))
  const status = () => page.request.get(origin + googlePath + '/status').then(reply => reply.json())
  const events = () => page.request.get(origin + '/api/events?from=2026-12-05T00:00:00&to=2026-12-06T00:00:00')
    .then(reply => reply.json())
  const autoEvent = remoteEvent('automatic-new', '자동으로 추가한 일정', 'auto-1')
  const current = state.cursorRequests
  assert.equal(await state.notify({ ...channel, token: 'A'.repeat(43) }, 2), 403)
  assert.equal(await state.notify({ ...channel, resource: 'invalid' }, 2), 403)
  assert.equal(state.cursorRequests, current)
  state.changes.push(autoEvent)
  assert.equal(await state.notify(channel, 2), 204)
  await until(async () => (await events()).some(event => event.title === autoEvent.summary))

  state.failPull = true
  state.changes.push(remoteEvent('automatic-new', '자동으로 수정한 일정', 'auto-2'))
  assert.equal(await state.notify(channel, 3), 204)
  await until(async () => (await status()).lastSyncFailed)
  await until(async () => (await events()).some(event => event.title === '자동으로 수정한 일정'))
  assert.equal(await state.notify(channel, 3), 204)
  await navigate('일정')
  await page.getByLabel('선택 날짜').fill(fixtureDate)
  await text('자동으로 수정한 일정').waitFor()
  assert.equal((await events()).filter(event => event.title === '자동으로 수정한 일정').length, 1)

  state.changes.push({ id: 'automatic-new', status: 'cancelled' })
  assert.equal(await state.notify(channel, 4), 204)
  await until(async () => (await events()).every(event => event.title !== '자동으로 수정한 일정'))
  state.invalidCursor = true
  state.fullEvents = [remoteEvent('google-original', 'Google 원본 일정', 'etag-1'),
    remoteEvent('full-recovery', '커서 복구 일정', 'recovery-1')]
  const fullRequests = state.fullRequests
  assert.equal(await state.notify(channel, 5), 204)
  await until(async () => state.fullRequests > fullRequests
    && (await events()).some(event => event.title === '커서 복구 일정'))
  await page.reload()
  await navigate('일정')
  await page.getByLabel('선택 날짜').fill(fixtureDate)
  await text('Google 원본 일정').waitFor()
  await text('커서 복구 일정').waitFor()
  assert.equal(await text('자동으로 수정한 일정').count(), 0)
  assert.equal(state.createIds.length, 0)

  await navigate('외부 연동')
  page.once('dialog', dialog => dialog.accept())
  await button('연결 해제').click()
  await page.getByRole('link', { name: 'Google Calendar 연결' }).waitFor()
  assert.equal(state.stoppedChannels.length, 4)
  assert.equal(await state.notify(channel, 6), 403)
}))

test('Google Calendar synchronizes by polling when the webhook address is empty', {
  skip: !jar, timeout: 150_000,
}, () => withGoogleBrowser(true, async ({ google, page, navigate, button, text, origin }) => {
  const disabled = await page.request.post(origin + googlePath + '/webhook')
  assert.equal(disabled.status(), 404)
  google.state.changes.push(remoteEvent('automatic-poll', '주기적으로 가져온 일정', 'poll-1'))
  await until(async () => {
    const result = await page.request.get(origin + '/api/events?from=2026-12-05T00:00:00&to=2026-12-06T00:00:00')
    assert.equal(result.status(), 200)
    return (await result.json()).some(event => event.title === '주기적으로 가져온 일정')
  })
  await navigate('일정')
  await page.getByLabel('선택 날짜').fill(fixtureDate)
  await text('주기적으로 가져온 일정').waitFor()
  assert.equal(google.state.channels.size, 0)
  await navigate('외부 연동')
  page.once('dialog', dialog => dialog.accept())
  await button('연결 해제').click()
  await page.getByRole('link', { name: 'Google Calendar 연결' }).waitFor()
}, false))
