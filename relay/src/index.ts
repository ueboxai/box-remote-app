#!/usr/bin/env node
/**
 * 启动中转。环境变量：
 *
 * - `PORT`（默认 8790）、`HOST`（默认 127.0.0.1，放在反向代理后面）
 * - 校验主机：`RELAY_AUTH_URL`（可配 `RELAY_AUTH_FIELD`、`RELAY_AUTH_ALLOW`）或 `RELAY_SHARED_SECRET`，见 auth.ts
 * - 档位上限：`RELAY_LIMITS`，JSON，如 `{"free":{"monthlyBytes":2147483648}}`，没写的用 relay.ts 的默认值
 * - `RELAY_DATA_DIR`（默认 ./data）：每月流量记在这里的 usage.json，重启不清零
 */

import { mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

import { createAuthorizer } from './auth.js'
import { createRelayServer, type UsageRecord } from './relay.js'

const dataDir = process.env.RELAY_DATA_DIR || 'data'
const usageFile = join(dataDir, 'usage.json')
mkdirSync(dataDir, { recursive: true })

const port = Number(process.env.PORT) || 8790
const host = process.env.HOST || '127.0.0.1'
const server = createRelayServer({
  authorize: createAuthorizer(process.env),
  limits: process.env.RELAY_LIMITS ? JSON.parse(process.env.RELAY_LIMITS) : undefined,
  usage: {
    load: (): UsageRecord => {
      try {
        return JSON.parse(readFileSync(usageFile, 'utf8')) as UsageRecord
      } catch {
        return {}
      }
    },
    save: (record) => {
      writeFileSync(`${usageFile}.tmp`, JSON.stringify(record))
      renameSync(`${usageFile}.tmp`, usageFile)
    }
  },
  log: (message) => console.log(`[relay] ${message}`)
})
server.listen(port, host, () => console.log(`[relay] listening on ${host}:${port}`))
// 停机时把流量记录写下去
for (const signal of ['SIGINT', 'SIGTERM'] as const) {
  process.on(signal, () => server.close(() => process.exit(0)))
}
