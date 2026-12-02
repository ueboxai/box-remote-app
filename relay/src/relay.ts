/**
 * Rebox 中转（协议见 docs/PROTOCOL.md 第 6 节）。
 *
 * 桌面端（host）和手机（client）都主动连到这里，中转按主机 id 把两边的帧对上。
 * 帧的内容在两端用配对链接里的密钥加密（链接 `#` 后面那段，浏览器不会发给服务器），
 * 中转只看得到密文、主机 id 和连接时间。
 *
 * 路由：
 * - `GET  /relay/h/<hostId>/`  手机打开的页面，由主机经通道回过来（页面本身不含机密）
 * - `WS   /relay/host`         主机连上来，第一帧 `{ t: 'hello', key, hostId }`
 * - `WS   /relay/c/<hostId>`   手机连上来，之后的帧原样转给主机
 *
 * 主机 → 中转：`{ t: 'data', ch, d }` / `{ t: 'close', ch }` / `{ t: 'page', id, html }`
 * 中转 → 主机：`{ t: 'ready', tier, used, limit }` / `{ t: 'usage', used, limit }` / `{ t: 'quota', used, limit }` /
 *             `{ t: 'open', ch }` / `{ t: 'data', ch, d }` / `{ t: 'close', ch }` / `{ t: 'page', id }`
 *
 * 账号分两档：`free`（注册了就有）和 `plan`（有订阅）。档位决定同时在线的主机数、每台主机的手机数和每月流量。
 * 流量按账号、按自然月（UTC）记，两个方向的帧都算；用完后断开该账号所有手机、拒绝新的，主机保持在线并收到 `quota`。
 *
 * 主机和手机的连接每隔一阵 ping 一次，下一次 ping 前没回 pong 的直接掐掉。没了信号、换了网、
 * 合上电脑的那一头不会发 FIN，不掐的话它会一直占着名额：手机换两次网就把免费档的两个名额占满，
 * 再也连不上；睡着的电脑看着还在线，手机连上去只能干等。
 */

import { createHash, randomBytes } from 'node:crypto'
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http'
import type { Duplex } from 'node:stream'

import { WebSocketServer, type WebSocket } from 'ws'

export type Tier = 'free' | 'plan'

/** 认过的 key：账号标识和档位 */
export interface Grant {
  account: string
  tier: Tier
}

export interface TierLimits {
  hosts: number
  clients: number
  /** 每月流量，字节 */
  monthlyBytes: number
}

const GIB = 1024 ** 3

export const DEFAULT_LIMITS: Record<Tier, TierLimits> = {
  free: { hosts: 1, clients: 2, monthlyBytes: 1 * GIB },
  plan: { hosts: 3, clients: 10, monthlyBytes: 50 * GIB }
}

/** 每个账号这个月用了多少，键是账号 */
export type UsageRecord = Record<string, { month: string; bytes: number }>

/** 流量记录存哪；不给就只记在内存里，重启清零 */
export interface UsageStore {
  load(): UsageRecord
  save(record: UsageRecord): void
}

export interface RelayOptions {
  /**
   * 校验主机带来的 key：认就回账号和档位，不认回 null。
   * 回字符串也行（老写法），当作 `plan` 档的账号。
   */
  authorize(key: string): Promise<Grant | string | null>
  limits?: Partial<Record<Tier, Partial<TierLimits>>>
  usage?: UsageStore
  now?: () => number
  /** 单帧上限（字节） */
  maxFrameBytes?: number
  pageTimeoutMs?: number
  /** 多久 ping 一次主机和手机，默认 30 秒 */
  pingIntervalMs?: number
  log?: (message: string) => void
}

interface Host {
  socket: WebSocket
  account: string
  tier: Tier
  keyHash: string
  clients: Map<string, WebSocket>
  pages: Map<string, (html: string | null) => void>
}

const HOST_ID = /^[A-Za-z0-9_-]{22,64}$/
const HELLO_TIMEOUT_MS = 10_000
const PING_INTERVAL_MS = 30_000
const USAGE_SAVE_MS = 60_000

function monthOf(ms: number): string {
  return new Date(ms).toISOString().slice(0, 7)
}

const PAGE_CSP =
  "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; img-src 'self' data:"

function send(socket: WebSocket, message: unknown): void {
  if (socket.readyState === socket.OPEN) socket.send(JSON.stringify(message))
}

export function createRelayServer(options: RelayOptions): Server {
  const now = options.now ?? Date.now
  const limitsOf = (tier: Tier): TierLimits => ({ ...DEFAULT_LIMITS[tier], ...options.limits?.[tier] })
  const usage: UsageRecord = options.usage?.load() ?? {}
  let usageDirty = false
  const saveTimer = options.usage
    ? setInterval(() => {
        if (!usageDirty) return
        usageDirty = false
        options.usage?.save(usage)
      }, USAGE_SAVE_MS)
    : null
  saveTimer?.unref()

  function usedBy(account: string): number {
    const entry = usage[account]
    return entry && entry.month === monthOf(now()) ? entry.bytes : 0
  }

  function overQuota(host: Host): boolean {
    return usedBy(host.account) >= limitsOf(host.tier).monthlyBytes
  }

  /** 记一笔流量；刚好用完时断开这个账号的手机、告诉主机 */
  function count(host: Host, bytes: number): void {
    const month = monthOf(now())
    const entry = usage[host.account]
    if (!entry || entry.month !== month) usage[host.account] = { month, bytes }
    else entry.bytes += bytes
    usageDirty = true
    if (!overQuota(host)) return
    for (const other of hosts.values()) {
      if (other.account !== host.account) continue
      send(other.socket, { t: 'quota', used: usedBy(host.account), limit: limitsOf(other.tier).monthlyBytes })
      for (const client of other.clients.values()) client.close(4402, 'quota exceeded')
      other.clients.clear()
    }
  }

  const maxFrame = options.maxFrameBytes ?? 1024 * 1024
  const pageTimeout = options.pageTimeoutMs ?? 10_000
  const log = options.log ?? (() => undefined)
  const pingInterval = options.pingIntervalMs ?? PING_INTERVAL_MS
  const hosts = new Map<string, Host>()
  const wss = new WebSocketServer({ noServer: true, maxPayload: maxFrame })

  /** 上一拍 ping 过、还没回 pong 的连接 */
  const unanswered = new WeakSet<WebSocket>()

  /** 回 false 表示这条连接上一拍就没回音，已经掐掉 */
  function probe(socket: WebSocket): boolean {
    if (unanswered.has(socket)) {
      socket.terminate()
      return false
    }
    unanswered.add(socket)
    socket.ping()
    return true
  }

  function watch(socket: WebSocket): void {
    socket.on('pong', () => unanswered.delete(socket))
  }

  /**
   * 对方发来坏帧（比如帧头声明的长度超过上限）时 ws 会抛 error，没人接就是未捕获异常，整个中转跟着退出。
   * 谁都能连上来发一帧，所以每条连接一进来就接住；ws 自己会把这条连接关掉。
   */
  function guard(socket: WebSocket): WebSocket {
    socket.on('error', () => undefined)
    return socket
  }

  const server = createServer((req, res) => void handleHttp(req, res))

  async function handleHttp(req: IncomingMessage, res: ServerResponse): Promise<void> {
    const url = new URL(req.url ?? '/', 'http://relay')
    res.setHeader('Cache-Control', 'no-store')
    res.setHeader('X-Content-Type-Options', 'nosniff')
    res.setHeader('Referrer-Policy', 'no-referrer')
    if (req.method === 'GET' && url.pathname === '/relay/healthz') {
      res.writeHead(200, { 'Content-Type': 'text/plain' }).end('ok')
      return
    }
    const match = /^\/relay\/h\/([A-Za-z0-9_-]+)\/?$/.exec(url.pathname)
    if (req.method !== 'GET' || !match) {
      res.writeHead(404).end()
      return
    }
    if (!url.pathname.endsWith('/')) {
      // 页面里的相对路径按目录算，少了斜杠会算到上一级
      res.writeHead(301, { Location: `${url.pathname}/${url.search}` }).end()
      return
    }
    const host = hosts.get(match[1])
    const html = host ? await requestPage(host) : null
    if (!html) {
      res.writeHead(503, { 'Content-Type': 'text/plain; charset=utf-8' }).end('offline')
      return
    }
    res
      .writeHead(200, {
        'Content-Type': 'text/html; charset=utf-8',
        'Content-Security-Policy': PAGE_CSP
      })
      .end(html)
  }

  function requestPage(host: Host): Promise<string | null> {
    const id = randomBytes(8).toString('hex')
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        host.pages.delete(id)
        resolve(null)
      }, pageTimeout)
      host.pages.set(id, (html) => {
        clearTimeout(timer)
        host.pages.delete(id)
        resolve(html)
      })
      send(host.socket, { t: 'page', id })
    })
  }

  server.on('upgrade', (req: IncomingMessage, socket: Duplex, head: Buffer) => {
    const path = new URL(req.url ?? '/', 'http://relay').pathname
    if (path === '/relay/host') {
      wss.handleUpgrade(req, socket, head, (ws) => acceptHost(guard(ws)))
      return
    }
    const match = /^\/relay\/c\/([A-Za-z0-9_-]+)$/.exec(path)
    if (match) {
      wss.handleUpgrade(req, socket, head, (ws) => acceptClient(guard(ws), match[1]))
      return
    }
    socket.destroy()
  })

  function acceptHost(ws: WebSocket): void {
    const timer = setTimeout(() => ws.close(4001, 'hello timeout'), HELLO_TIMEOUT_MS)
    ws.once('message', async (raw) => {
      clearTimeout(timer)
      let hello: { t?: string; key?: unknown; hostId?: unknown }
      try {
        hello = JSON.parse(String(raw))
      } catch {
        ws.close(4000, 'bad hello')
        return
      }
      const key = typeof hello.key === 'string' ? hello.key : ''
      const hostId = typeof hello.hostId === 'string' ? hello.hostId : ''
      if (hello.t !== 'hello' || !key || !HOST_ID.test(hostId)) {
        ws.close(4000, 'bad hello')
        return
      }
      const granted = await options.authorize(key).catch(() => null)
      // 校验 key 的这会儿主机可能已经走了（等不到 ready 自己掐了重连）。照常登记的话会留下一台
      // 永远不下线的假主机：它的 close 早就发过了，没人来清；还会把主机新连上来的那条当旧的顶掉
      if (ws.readyState !== ws.OPEN) return
      if (!granted) {
        ws.close(4003, 'unauthorized')
        return
      }
      const { account, tier } = typeof granted === 'string' ? { account: granted, tier: 'plan' as Tier } : granted
      const limits = limitsOf(tier)
      const keyHash = createHash('sha256').update(key).digest('hex')
      const existing = hosts.get(hostId)
      // 主机 id 被别的 key 占着：不让顶掉
      if (existing && existing.keyHash !== keyHash) {
        ws.close(4009, 'host id taken')
        return
      }
      const owned = [...hosts.values()].filter(
        (host) => host.account === account && host !== existing
      )
      if (owned.length >= limits.hosts) {
        ws.close(4029, 'too many hosts')
        return
      }
      // 同一台主机重连：旧连接让位
      if (existing) {
        existing.socket.close(4010, 'replaced')
        dropHost(hostId, existing)
      }
      const host: Host = { socket: ws, account, tier, keyHash, clients: new Map(), pages: new Map() }
      hosts.set(hostId, host)
      log(`host online ${hostId.slice(0, 6)}… (${tier})`)
      send(ws, { t: 'ready', tier, used: usedBy(account), limit: limits.monthlyBytes })
      if (overQuota(host)) send(ws, { t: 'quota', used: usedBy(account), limit: limits.monthlyBytes })

      // 顺带每半分钟报一次用量（变了才报）
      let reported = usedBy(account)
      watch(ws)
      const ping = setInterval(() => {
        if (!probe(ws)) {
          // 正常会跟着来一个 close；万一没来，这里兜底把它清掉
          clearInterval(ping)
          if (hosts.get(hostId) === host) dropHost(hostId, host)
          return
        }
        for (const client of host.clients.values()) probe(client)
        const used = usedBy(account)
        if (used !== reported) {
          reported = used
          send(ws, { t: 'usage', used, limit: limits.monthlyBytes })
        }
      }, pingInterval)
      ws.on('message', (data) => onHostMessage(host, data))
      ws.on('close', () => {
        clearInterval(ping)
        if (hosts.get(hostId) === host) dropHost(hostId, host)
      })
    })
  }

  function dropHost(hostId: string, host: Host): void {
    hosts.delete(hostId)
    for (const client of host.clients.values()) client.close(4404, 'host offline')
    host.clients.clear()
    for (const resolve of host.pages.values()) resolve(null)
    log(`host offline ${hostId.slice(0, 6)}…`)
  }

  function onHostMessage(host: Host, raw: unknown): void {
    let message: { t?: string; ch?: unknown; d?: unknown; id?: unknown; html?: unknown }
    try {
      message = JSON.parse(String(raw))
    } catch {
      return
    }
    if (message.t === 'page' && typeof message.id === 'string') {
      host.pages.get(message.id)?.(typeof message.html === 'string' ? message.html : null)
      return
    }
    const client = typeof message.ch === 'string' ? host.clients.get(message.ch) : undefined
    if (!client) return
    if (message.t === 'data' && typeof message.d === 'string') {
      if (client.readyState === client.OPEN) client.send(message.d)
      count(host, message.d.length)
    } else if (message.t === 'close') {
      client.close(4000, 'closed by host')
    }
  }

  function acceptClient(ws: WebSocket, hostId: string): void {
    const host = hosts.get(hostId)
    if (!host) {
      ws.close(4404, 'host offline')
      return
    }
    if (overQuota(host)) {
      ws.close(4402, 'quota exceeded')
      return
    }
    if (host.clients.size >= limitsOf(host.tier).clients) {
      ws.close(4029, 'too many clients')
      return
    }
    const ch = randomBytes(9).toString('base64url')
    host.clients.set(ch, ws)
    watch(ws)
    send(host.socket, { t: 'open', ch })
    ws.on('message', (data) => {
      const d = String(data)
      send(host.socket, { t: 'data', ch, d })
      count(host, d.length)
    })
    ws.on('close', () => {
      if (host.clients.delete(ch)) send(host.socket, { t: 'close', ch })
    })
  }

  // 关服务时先断开所有主机和手机（升级成 WebSocket 的连接 server.close 等不到它们自己断），再把流量记录写下去
  const close = server.close.bind(server)
  server.close = ((callback?: (error?: Error) => void) => {
    if (saveTimer) clearInterval(saveTimer)
    for (const [hostId, host] of hosts) {
      for (const client of host.clients.values()) client.terminate()
      host.socket.terminate()
      dropHost(hostId, host)
    }
    wss.close()
    if (usageDirty) {
      usageDirty = false
      options.usage?.save(usage)
    }
    return close(callback)
  }) as typeof server.close

  return server
}
