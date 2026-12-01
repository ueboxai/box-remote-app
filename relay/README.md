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
| `RELAY_AUTH_URL`      |             | GET this URL with the host's key as a Bearer token; 200 allows it |
| `RELAY_AUTH_FIELD`    |             | Optional: a dot path in that JSON response, e.g. `plan.status`    |
| `RELAY_AUTH_ALLOW`    |             | Values of that field that are allowed, comma-separated            |
| `RELAY_SHARED_SECRET` |             | For self-hosting: the host's key must equal this              |
| `RELAY_MAX_HOSTS`     | `3`         | Hosts online per key                                          |
| `RELAY_MAX_CLIENTS`   | `10`        | Clients per host                                              |

Set exactly one of `RELAY_AUTH_URL` or `RELAY_SHARED_SECRET`. The official UEBox relay uses
`RELAY_AUTH_URL=…/v1/plan`, `RELAY_AUTH_FIELD=plan.status` and `RELAY_AUTH_ALLOW=active,trialing,past_due`,
so any Box Plan with an active subscription can use it.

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
`RELAY_AUTH_URL` 校验 Box Plan Key，开了任一档都能用；自建时用 `RELAY_SHARED_SECRET`，并在桌面应用里填中转地址和这串密钥。
