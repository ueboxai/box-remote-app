/**
 * @vitest-environment node
 */
import type { AddressInfo } from 'node:net'
import type { Server } from 'node:http'

import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import WebSocket from 'ws'

import { createRelayServer, type RelayOptions } from './relay'

const HOST_ID = 'host_abcdefghijklmnopqrstuvwxyz'
let server: Server
let origin: string

beforeEach(async () => {
  server = createRelayServer({
    authorize: async (key) => (key.startsWith('good') ? key.slice(0, 6) : null),
    limits: { plan: { hosts: 1 } },
    pageTimeoutMs: 500,
    pingIntervalMs: 60
  })
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', () => resolve()))
  origin = `127.0.0.1:${(server.address() as AddressInfo).port}`
})

afterEach(async () => {
  server.closeAllConnections()
  await new Promise<void>((resolve) => server.close(() => resolve()))
})

/** 换一台别的配置的中转来测 */
async function restart(options: RelayOptions): Promise<void> {
  server.closeAllConnections()
  await new Promise<void>((resolve) => server.close(() => resolve()))
  server = createRelayServer(options)
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', () => resolve()))
  origin = `127.0.0.1:${(server.address() as AddressInfo).port}`
}

const sleep = (ms: number): Promise<void> => new Promise((resolve) => setTimeout(resolve, ms))

interface Socket {
  ws: WebSocket
  messages: unknown[]
  closed: Promise<number>
  next(): Promise<unknown>
}

async function open(path: string, autoPong = true): Promise<Socket> {
  const ws = new WebSocket(`ws://${origin}${path}`, { autoPong })
  const messages: unknown[] = []
  const waiters: Array<() => void> = []
  ws.on('message', (raw) => {
    const text = String(raw)
    try {
      messages.push(JSON.parse(text))
    } catch {
      messages.push(text)
    }
    waiters.splice(0).forEach((wake) => wake())
  })
  const closed = new Promise<number>((resolve) => ws.on('close', (code) => resolve(code)))
  await new Promise<void>((resolve, reject) => {
    ws.on('open', () => resolve())
    ws.on('error', reject)
  })
  let read = 0
  const next = async (): Promise<unknown> => {
    while (messages.length <= read) await new Promise<void>((wake) => waiters.push(wake))
    return messages[read++]
  }
  return { ws, messages, closed, next }
}

async function host(key = 'good-1', hostId = HOST_ID, autoPong = true): Promise<Socket> {
  const socket = await open('/relay/host', autoPong)
  socket.ws.send(JSON.stringify({ t: 'hello', key, hostId }))
  return socket
}

describe('relay', () => {
  it('没回音的手机被掐掉、名额让出来，主机收到 close；有回音的不受影响', async () => {
    const h = await host()
    await h.next()
    const gone = await open(`/relay/c/${HOST_ID}`, false)
    const { ch } = (await h.next()) as { ch: string }
    const alive = await open(`/relay/c/${HOST_ID}`)
    await h.next()

    expect(await gone.closed).toBe(1006)
    await expect.poll(() => h.messages).toContainEqual({ t: 'close', ch })
    await new Promise((resolve) => setTimeout(resolve, 200))
    expect(alive.ws.readyState).toBe(WebSocket.OPEN)
    expect(h.ws.readyState).toBe(WebSocket.OPEN)
  })

  it('没回音的主机被掐掉：它的手机收到 4404，新来的手机马上知道电脑不在线', async () => {
    const h = await host('good-1', HOST_ID, false)
    await h.next()
    const phone = await open(`/relay/c/${HOST_ID}`)
    expect(await phone.closed).toBe(4404)
    expect(await h.closed).toBe(1006)
    const late = await open(`/relay/c/${HOST_ID}`)
    expect(await late.closed).toBe(4404)
  })

  it('校验 key 的时候主机走了：不登记成在线，也不顶掉它新连上来的那条', async () => {
    let calls = 0
    await restart({
      authorize: async (key) => {
        // 只有第一次校验慢
        if (calls++ === 0) await sleep(150)
        return key
      }
    })
    const gone = await host()
    await sleep(20)
    gone.ws.terminate()
    const back = await host()
    expect(await back.next()).toMatchObject({ t: 'ready' })

    // 等第一条的校验回来
    await sleep(250)
    expect(back.ws.readyState).toBe(WebSocket.OPEN)
    const phone = await open(`/relay/c/${HOST_ID}`)
    expect(await back.next()).toMatchObject({ t: 'open' })
    phone.ws.close()
  })

  it('校验 key 的时候主机走了、之后也没再来：手机知道电脑不在线', async () => {
    await restart({
      authorize: async (key) => {
        await sleep(100)
        return key
      }
    })
    const gone = await host()
    await sleep(20)
    gone.ws.terminate()
    await sleep(200)
    const phone = await open(`/relay/c/${HOST_ID}`)
    expect(await phone.closed).toBe(4404)
  })

  it('发来超长的帧：只断开这一条，中转照常干活', async () => {
    await restart({ authorize: async (key) => key, maxFrameBytes: 1024 })
    // 还没报到的主机
    const stranger = await open('/relay/host')
    stranger.ws.send('x'.repeat(4096))
    expect(await stranger.closed).toBe(1009)

    const h = await host()
    expect(await h.next()).toMatchObject({ t: 'ready' })
    const phone = await open(`/relay/c/${HOST_ID}`)
    await h.next()
    phone.ws.send('x'.repeat(4096))
    expect(await phone.closed).toBe(1009)
    expect(await h.next()).toMatchObject({ t: 'close' })

    // 主机自己发超长的也一样
    h.ws.send('x'.repeat(4096))
    expect(await h.closed).toBe(1009)
    const again = await host()
    expect(await again.next()).toMatchObject({ t: 'ready' })
  })

  it('key 不认就断开', async () => {
    const h = await host('bad')
    expect(await h.closed).toBe(4003)
  })

  it('手机和主机之间原样转发，两边谁关都通知另一边', async () => {
    const h = await host()
    expect(await h.next()).toMatchObject({ t: 'ready', tier: 'plan', used: 0 })

    const phone = await open(`/relay/c/${HOST_ID}`)
    const opened = (await h.next()) as { t: string; ch: string }
    expect(opened.t).toBe('open')

    phone.ws.send('sealed-from-phone')
    expect(await h.next()).toEqual({ t: 'data', ch: opened.ch, d: 'sealed-from-phone' })

    h.ws.send(JSON.stringify({ t: 'data', ch: opened.ch, d: 'sealed-from-host' }))
    expect(await phone.next()).toBe('sealed-from-host')

    phone.ws.close()
    expect(await h.next()).toEqual({ t: 'close', ch: opened.ch })
    h.ws.close()
  })

  it('主机不在线时手机连不上、页面回 503', async () => {
    const phone = await open(`/relay/c/${HOST_ID}`)
    expect(await phone.closed).toBe(4404)
    expect((await fetch(`http://${origin}/relay/h/${HOST_ID}/`)).status).toBe(503)
  })

  it('页面由主机经通道回过来', async () => {
    const h = await host()
    await h.next()
    h.ws.on('message', (raw) => {
      const message = JSON.parse(String(raw)) as { t: string; id: string }
      if (message.t === 'page')
        h.ws.send(JSON.stringify({ t: 'page', id: message.id, html: '<p>x</p>' }))
    })
    const res = await fetch(`http://${origin}/relay/h/${HOST_ID}/`)
    expect(res.status).toBe(200)
    expect(await res.text()).toBe('<p>x</p>')
    expect(res.headers.get('content-security-policy')).toContain("default-src 'none'")
    h.ws.close()
  })

  it('主机 id 被别的 key 占着时不让顶掉；同一账号超过主机数上限被拒', async () => {
    const first = await host('good-1')
    await first.next()

    const thief = await host('good-2')
    expect(await thief.closed).toBe(4009)

    const second = await host('good-1', 'host_zyxwvutsrqponmlkjihgfedcba')
    expect(await second.closed).toBe(4029)
    first.ws.close()
  })
})

describe('档位和流量', () => {
  let relay: Server
  let relayOrigin: string
  let saved: Record<string, { month: string; bytes: number }> = {}

  async function start(monthlyBytes: number): Promise<void> {
    relay = createRelayServer({
      authorize: async (key) =>
        key === 'free-key' ? { account: 'acct-free', tier: 'free' } : key === 'plan-key' ? { account: 'acct-plan', tier: 'plan' } : null,
      limits: { free: { clients: 1, monthlyBytes } },
      usage: { load: () => ({}), save: (record) => (saved = JSON.parse(JSON.stringify(record))) },
      now: () => Date.UTC(2026, 11, 2)
    })
    await new Promise<void>((resolve) => relay.listen(0, '127.0.0.1', () => resolve()))
    relayOrigin = `127.0.0.1:${(relay.address() as AddressInfo).port}`
  }

  afterEach(async () => {
    relay.closeAllConnections()
    await new Promise<void>((resolve) => relay.close(() => resolve()))
  })

  async function connect(path: string): Promise<{ ws: WebSocket; messages: Record<string, unknown>[]; closed: Promise<number> }> {
    const ws = new WebSocket(`ws://${relayOrigin}${path}`)
    const messages: Record<string, unknown>[] = []
    ws.on('message', (raw) => {
      try {
        messages.push(JSON.parse(String(raw)))
      } catch {
        messages.push({ raw: String(raw) })
      }
    })
    const closed = new Promise<number>((resolve) => ws.on('close', (code) => resolve(code)))
    await new Promise<void>((resolve, reject) => {
      ws.on('open', () => resolve())
      ws.on('error', reject)
    })
    return { ws, messages, closed }
  }

  const until = async (check: () => boolean): Promise<void> => {
    for (let i = 0; i < 100 && !check(); i++) await new Promise((r) => setTimeout(r, 10))
    expect(check()).toBe(true)
  }

  it('免费档：告诉主机档位和额度，手机数按档位限', async () => {
    await start(1024 ** 3)
    const h = await connect('/relay/host')
    h.ws.send(JSON.stringify({ t: 'hello', key: 'free-key', hostId: HOST_ID }))
    await until(() => h.messages.length > 0)
    expect(h.messages[0]).toEqual({ t: 'ready', tier: 'free', used: 0, limit: 1024 ** 3 })

    await connect(`/relay/c/${HOST_ID}`)
    const second = await connect(`/relay/c/${HOST_ID}`)
    expect(await second.closed).toBe(4029)
  })

  it('流量用完：断开手机、告诉主机、新手机连不上；用量会存下来', async () => {
    await start(10)
    const h = await connect('/relay/host')
    h.ws.send(JSON.stringify({ t: 'hello', key: 'free-key', hostId: HOST_ID }))
    await until(() => h.messages.some((m) => m.t === 'ready'))
    const phone = await connect(`/relay/c/${HOST_ID}`)
    await until(() => h.messages.some((m) => m.t === 'open'))
    phone.ws.send('x'.repeat(16))
    expect(await phone.closed).toBe(4402)
    await until(() => h.messages.some((m) => m.t === 'quota'))
    expect(h.messages.find((m) => m.t === 'quota')).toEqual({ t: 'quota', used: 16, limit: 10 })

    const late = await connect(`/relay/c/${HOST_ID}`)
    expect(await late.closed).toBe(4402)

    relay.closeAllConnections()
    await new Promise<void>((resolve) => relay.close(() => resolve()))
    expect(saved['acct-free']).toEqual({ month: '2026-12', bytes: 16 })
    await start(10)
  })
})
