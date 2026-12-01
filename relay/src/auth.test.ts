import { describe, expect, it } from 'vitest'

import { createAuthorizer } from './auth'

const plan = (status: string): Response =>
  new Response(JSON.stringify({ plan: { status } }), { status: 200 })

describe('createAuthorizer', () => {
  it('按清单里的套餐状态放行，过期的不放', async () => {
    const statuses: Record<string, string> = { good: 'active', trial: 'trialing', gone: 'canceled' }
    const authorize = createAuthorizer(
      { RELAY_AUTH_URL: 'http://plan/v1/plan', RELAY_AUTH_FIELD: 'plan.status', RELAY_AUTH_ALLOW: 'active,trialing' },
      (async (_url: string, init: RequestInit) => {
        const key = String((init.headers as Record<string, string>).Authorization).slice(7)
        return statuses[key] ? plan(statuses[key]) : new Response('', { status: 401 })
      }) as typeof fetch
    )
    expect(await authorize('good')).toMatch(/^[0-9a-f]{64}$/)
    expect(await authorize('trial')).not.toBeNull()
    expect(await authorize('gone')).toBeNull()
    expect(await authorize('unknown')).toBeNull()
  })

  it('不配字段时 200 就放行，并缓存一段时间', async () => {
    let calls = 0
    let time = 0
    const authorize = createAuthorizer(
      { RELAY_AUTH_URL: 'http://plan/v1/plan' },
      (async () => {
        calls++
        return new Response('{}', { status: 200 })
      }) as typeof fetch,
      () => time
    )
    await authorize('k')
    await authorize('k')
    expect(calls).toBe(1)
    time += 6 * 60_000
    await authorize('k')
    expect(calls).toBe(2)
  })

  it('共享密钥：一字不差才放行', async () => {
    const authorize = createAuthorizer({ RELAY_SHARED_SECRET: 's3cret' })
    expect(await authorize('s3cret')).toBe('shared')
    expect(await authorize('s3cre')).toBeNull()
  })
})
