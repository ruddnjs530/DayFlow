import assert from 'node:assert/strict'
import test from 'node:test'
import { isBackendHealthy } from '../src/health.ts'

test('reports a healthy backend when the API is up', async (context) => {
  const request = context.mock.method(globalThis, 'fetch', async () =>
    Response.json({ status: 'UP' }),
  )

  assert.equal(await isBackendHealthy(), true)
  assert.equal(request.mock.calls[0].arguments[0], '/api/health')
})

test('reports an unavailable backend when the API returns 503', async (context) => {
  context.mock.method(globalThis, 'fetch', async () =>
    Response.json({ status: 'DOWN' }, { status: 503 }),
  )

  assert.equal(await isBackendHealthy(), false)
})

test('reports an unavailable backend when the request fails', async (context) => {
  context.mock.method(globalThis, 'fetch', async () => {
    throw new TypeError('Request failed')
  })

  assert.equal(await isBackendHealthy(), false)
})
