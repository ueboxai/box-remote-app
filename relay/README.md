# rebox-relay

[中文说明见下](#中文)

Reference relay for the [Rebox protocol](../docs/PROTOCOL.md) (section 6). Hosts (desktop apps) and
clients (Rebox) both connect out to it; it pairs them by host id and forwards frames that are
end-to-end encrypted with a key it never sees.

## Run

```bash
npm ci
npm run build
RELAY_SHARED_SECRET=<a long random string> PORT=8790 npm start
```

| Variable              | Default     | What                                                          |
| --------------------- | ----------- | ------------------------------------------------------------- |
| `PORT`                | `8790`      | Port to listen on                                             |
| `HOST`                | `127.0.0.1` | Address to listen on. Put it behind a reverse proxy for HTTPS |
| `RELAY_AUTH_URL`      |             | GET this URL with the host's key as a Bearer token; 200 accepts the account |
| `RELAY_AUTH_FIELD`    |             | Optional: a dot path in that JSON response, e.g. `plan.status`    |
| `RELAY_AUTH_ALLOW`    |             | Values of that field that mean the `plan` tier, comma-separated   |
| `RELAY_FREE`          | `1`         | `0` turns away accounts that are not on the `plan` tier           |
| `RELAY_SHARED_SECRET` |             | For self-hosting: the host's key must equal this. It gets the `plan` tier |
| `RELAY_LIMITS`        |             | JSON overriding the tier limits, e.g. `{"free":{"monthlyBytes":2147483648}}` |
| `RELAY_DATA_DIR`      | `./data`    | Where `usage.json` (traffic per account per month) is kept       |

Set exactly one of `RELAY_AUTH_URL` or `RELAY_SHARED_SECRET`. The official UEBox relay uses
`RELAY_AUTH_URL=…/v1/plan`, `RELAY_AUTH_FIELD=plan.status` and `RELAY_AUTH_ALLOW=active,trialing,past_due`.

### Tiers

Every account the auth URL accepts gets the `free` tier; accounts whose field value is in `RELAY_AUTH_ALLOW` get `plan`.

| Tier   | Hosts per account | Phones per host | Traffic per month |
| ------ | ----------------- | --------------- | ----------------- |
| `free` | 1                 | 2               | 1 GB              |
| `plan` | 3                 | 10              | 50 GB             |

Traffic counts both directions. When an account runs out, the relay closes its phones with code `4402`, sends the host
`{"t":"quota"}` and turns new phones away until the next month. The `ready` frame carries `tier`, `used` and `limit`;
`usage` frames update the last two. The host forwards each request with `x-rebox-route: relay` and `x-rebox-tier`, so
the box can hold back costly features (full-size images, uploads, output downloads) on the `free` tier; see the protocol, section 6.

With Docker: `docker build -t rebox-relay .`, or see [docker-compose.example.yml](docker-compose.example.yml).

## Reverse proxy

Forward `/relay/` and allow WebSocket upgrades:

```nginx
location /relay/ {
  proxy_pass http://127.0.0.1:8790;
  proxy_http_version 1.1;
  proxy_set_header Upgrade $http_upgrade;
  proxy_set_header Connection "upgrade";
  proxy_read_timeout 3600s;
}
```

In the desktop app, enter the relay's address (e.g. `https://relay.example.com`) and the shared secret.

## Develop

```bash
npm test
npm run typecheck
```

---

## 中文

[Rebox 协议](../docs/PROTOCOL.zh-CN.md)第 6 节的中转参考实现。桌面应用和 Rebox 都主动连到这里，中转按主机 id
把两边对上，只转发端到端加密的帧，拿不到密钥。

运行、环境变量、反向代理配置同上。`RELAY_AUTH_URL` 和 `RELAY_SHARED_SECRET` 二选一：官方中转用
`RELAY_AUTH_URL` 校验 Box Plan Key；自建时用 `RELAY_SHARED_SECRET`，并在桌面应用里填中转地址和这串密钥。

档位：认得的账号都是 `free`（1 台主机、每台 2 部手机、每月 1 GB），订阅了的是 `plan`（3 台、10 部、50 GB），
上限可用 `RELAY_LIMITS` 改，`RELAY_FREE=0` 只放行订阅。流量按账号按月记在 `RELAY_DATA_DIR/usage.json`。
用完后手机被以 `4402` 断开、主机收到 `quota`，下个月恢复。主机转发请求时带 `x-rebox-route: relay` 和 `x-rebox-tier`，
免费档的大图、传文件和下载产出由桌面端拦下。
