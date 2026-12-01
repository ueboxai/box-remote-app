/**
 * 中转怎么认主机带来的 key。两种（二选一）：
 *
 * - `RELAY_AUTH_URL`：拿 key 当 Bearer 去 GET 这个地址，200 就放行。还可以要求响应 JSON 里某个字段取特定值：
 *   `RELAY_AUTH_FIELD=plan.status`、`RELAY_AUTH_ALLOW=active,trialing,past_due`。
 *   官方部署用 Box Plan 的清单地址（`/v1/plan`），只放行套餐还在的 Key。
 * - `RELAY_SHARED_SECRET`：自建时用，key 必须等于它。
 *
 * 认过的 key 记 5 分钟，免得每次重连都去问。
 */

import { createHash, timingSafeEqual } from 'node:crypto'

const AUTH_CACHE_MS = 5 * 60_000

export type Authorizer = (key: string) => Promise<string | null>

export interface AuthEnv {
  RELAY_AUTH_URL?: string
  RELAY_AUTH_FIELD?: string
  RELAY_AUTH_ALLOW?: string
  RELAY_SHARED_SECRET?: string
}

function pick(value: unknown, path: string): unknown {
  return path.split('.').reduce<unknown>((current, part) => {
    return current && typeof current === 'object' ? (current as Record<string, unknown>)[part] : undefined
  }, value)
}

export function createAuthorizer(
  env: AuthEnv,
  fetchImpl: typeof fetch = fetch,
  now: () => number = Date.now
): Authorizer {
  const url = env.RELAY_AUTH_URL?.trim()
  const secret = env.RELAY_SHARED_SECRET ?? ''
  const account = (key: string): string => createHash('sha256').update(key).digest('hex')

  if (url) {
    const field = env.RELAY_AUTH_FIELD?.trim()
    const allow = new Set(
      (env.RELAY_AUTH_ALLOW ?? '')
        .split(',')
        .map((item) => item.trim())
        .filter(Boolean)
    )
    const cache = new Map<string, number>()
    return async (key) => {
      const id = account(key)
      if ((cache.get(id) ?? 0) > now()) return id
      const res = await fetchImpl(url, {
        headers: { Authorization: `Bearer ${key}` },
        signal: AbortSignal.timeout(10_000)
      })
      if (!res.ok) {
        await res.body?.cancel()
        return null
      }
      if (field) {
        const body = (await res.json().catch(() => null)) as unknown
        if (!allow.has(String(pick(body, field)))) return null
      } else {
        await res.body?.cancel()
      }
      cache.set(id, now() + AUTH_CACHE_MS)
      return id
    }
  }
  if (secret) {
    const expected = Buffer.from(secret)
    return async (key) => {
      const given = Buffer.from(key)
      return given.length === expected.length && timingSafeEqual(given, expected) ? 'shared' : null
    }
  }
  throw new Error('Set RELAY_AUTH_URL or RELAY_SHARED_SECRET')
}
