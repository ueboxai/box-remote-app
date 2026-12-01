/**
 * 中转怎么认主机带来的 key。两种（二选一）：
 *
 * - `RELAY_AUTH_URL`：拿 key 当 Bearer 去 GET 这个地址，200 就认这个账号。再看响应 JSON 里的一个字段定档位：
 *   `RELAY_AUTH_FIELD=plan.status`、`RELAY_AUTH_ALLOW=active,trialing,past_due` —— 值在名单里是 `plan`，
 *   否则是 `free`。`RELAY_FREE=0` 时不收 `free`（只放行订阅）。官方部署用 Box Plan 的清单地址（`/v1/plan`）。
 * - `RELAY_SHARED_SECRET`：自建时用，key 必须等于它。
 *
 * 认过的 key 记 5 分钟，免得每次重连都去问。
 */

import { createHash, timingSafeEqual } from 'node:crypto'

import type { Grant, Tier } from './relay.js'

const AUTH_CACHE_MS = 5 * 60_000

export type Authorizer = (key: string) => Promise<Grant | null>

export interface AuthEnv {
  RELAY_AUTH_URL?: string
  RELAY_AUTH_FIELD?: string
  RELAY_AUTH_ALLOW?: string
  RELAY_FREE?: string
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
    const allowFree = env.RELAY_FREE !== '0'
    const cache = new Map<string, { until: number; tier: Tier }>()
    return async (key) => {
      const id = account(key)
      const hit = cache.get(id)
      if (hit && hit.until > now()) return { account: id, tier: hit.tier }
      const res = await fetchImpl(url, {
        headers: { Authorization: `Bearer ${key}` },
        signal: AbortSignal.timeout(10_000)
      })
      if (!res.ok) {
        await res.body?.cancel()
        return null
      }
      let tier: Tier = 'plan'
      if (field) {
        const body = (await res.json().catch(() => null)) as unknown
        tier = allow.has(String(pick(body, field))) ? 'plan' : 'free'
        if (tier === 'free' && !allowFree) return null
      } else {
        await res.body?.cancel()
      }
      cache.set(id, { until: now() + AUTH_CACHE_MS, tier })
      return { account: id, tier }
    }
  }
  if (secret) {
    const expected = Buffer.from(secret)
    return async (key) => {
      const given = Buffer.from(key)
      return given.length === expected.length && timingSafeEqual(given, expected)
        ? { account: 'shared', tier: 'plan' }
        : null
    }
  }
  throw new Error('Set RELAY_AUTH_URL or RELAY_SHARED_SECRET')
}
