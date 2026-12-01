#!/usr/bin/env node
/**
 * 启动中转。环境变量：
 *
 * - `PORT`（默认 8790）、`HOST`（默认 127.0.0.1，放在反向代理后面）
 * - 校验主机：`RELAY_AUTH_URL`（可配 `RELAY_AUTH_FIELD`、`RELAY_AUTH_ALLOW`）或 `RELAY_SHARED_SECRET`，见 auth.ts
 * - `RELAY_MAX_HOSTS`（每个账号的主机数，默认 3）、`RELAY_MAX_CLIENTS`（每台主机的手机数，默认 10）
 */

import { createAuthorizer } from './auth.js'
import { createRelayServer } from './relay.js'

const port = Number(process.env.PORT) || 8790
const host = process.env.HOST || '127.0.0.1'
const server = createRelayServer({
  authorize: createAuthorizer(process.env),
  maxHostsPerAccount: Number(process.env.RELAY_MAX_HOSTS) || 3,
  maxClientsPerHost: Number(process.env.RELAY_MAX_CLIENTS) || 10,
  log: (message) => console.log(`[relay] ${message}`)
})
server.listen(port, host, () => console.log(`[relay] listening on ${host}:${port}`))
