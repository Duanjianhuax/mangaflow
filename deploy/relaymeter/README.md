# relaymeter（可观测 LLM 网关）· 构建说明

`docker-compose.yml` 里的 `relaymeter` 服务会把本目录的 **`relaymeter` 二进制** 打进镜像（`Dockerfile: COPY relaymeter /usr/local/bin/relaymeter`）。

**这个二进制不入库**（12MB 编译产物，`.gitignore` 已挡），所以从公开仓库 clone 下来**不能直接 `docker compose up`**——必须先把它放进来，否则 `docker build` 会在 `COPY` 那步失败。

## 一次性：把二进制放进来

从 relaymeter 源码仓库（`llmrelay`）编一个静态 linux/amd64 二进制，复制到本目录并命名为 `relaymeter`：

```bash
# 1) 在 llmrelay 源码目录编译（Go 1.22+，静态、无 CGO）
cd /path/to/llmrelay
CGO_ENABLED=0 GOOS=linux GOARCH=amd64 \
  go build -trimpath -ldflags "-s -w -X main.version=v0.1.0" \
  -o dist/relaymeter-v0.1.0-linux-amd64 ./cmd/relaymeter
#   （或直接 `make release`，产物在 dist/relaymeter-v0.1.0-linux-amd64）

# 2) 拷到 mangaflow 的 deploy/relaymeter/，文件名必须是 relaymeter
cp dist/relaymeter-v0.1.0-linux-amd64 /path/to/mangaflow/deploy/relaymeter/relaymeter
chmod +x /path/to/mangaflow/deploy/relaymeter/relaymeter
```

> 用 `GOOS=linux GOARCH=amd64` 与目标服务器架构一致（arm 服务器改成 `linux/arm64`）。

## 两处运行时文件（也不入库，部署机自备）

- `./data/relaymeter/bootstrap.yaml` —— provider / model / key 的初始 seed（含 provider 的 API key，**含密，勿提交**）。格式见下。
- `./data/relaymeter/relay.db` —— SQLite 运行数据库（首次启动自动建）。

`docker-compose.yml` 把 `./data/relaymeter` 挂到容器 `/data`，`RELAYMETER_BOOTSTRAP=/data/bootstrap.yaml`、`RELAYMETER_DB_PATH=/data/relay.db`。

`bootstrap.yaml` 样例（键结构与字段）：

```yaml
providers:
  - id: p-upstream
    name: upstream
    type: openai                       # openai / anthropic / dashscope
    base_url: http://<上游>/v1/chat/completions
    api_key: sk-<上游 key>
    weight: 1
models:
  - alias: chat-text                   # 客户端用这个别名调用
    input_price: 0.5
    output_price: 1.5
targets:
  - alias: chat-text
    provider_id: p-upstream
    upstream_model: <上游真实模型名>
    weight: 1
keys:
  - name: mfapp
    tenant: mangaflow
    key: sk-<客户端 key>               # 客户端（mf-backend）用这把 key
    rpm_limit: 20                      # 每分钟请求上限（0=不限；公网演示建议设限）
    daily_budget_usd: 5                # 每日预算 USD（0=不限；公网演示建议设限）
```

> **key 只在「库为空」时 seed 一次**（`bootstrap.go: keys only seed when the store is empty`）。库里已有 key 后再改 `bootstrap.yaml` 的 `keys` 段**不会自动更新**——见下「改配额」。

## 改配额（演示站限流）

`bootstrap.yaml` 改 `keys` 只对**空库首启**生效。已有 `relay.db` 时直接改库（auth 每次请求都查库，改完即时生效，无需重启）：

```bash
# 在部署机，停 compose 之外直接改挂载出来的 db（relaymeter 用 WAL，活着也能改）
sqlite3 data/relaymeter/relay.db \
  "UPDATE api_keys SET rpm_limit=20, daily_budget_usd=5 WHERE name='mfapp';"
sqlite3 data/relaymeter/relay.db \
  "SELECT id,name,rpm_limit,daily_budget_usd FROM api_keys;"
```

同时把 `bootstrap.yaml` 的 `keys` 段也改成同样的值，保证「推倒重建库」时也带限流。

## 端口 / 网络

容器内绑 `0.0.0.0:28091`（数据面）/ `0.0.0.0:29091`（admin），但 compose **不写 `ports`、只 `expose`**——出不了宿主机，不需要也不应该发布到公网。取 `admin` 数据用 `docker exec`：

```bash
docker exec mf-relaymeter curl -fsS -H "X-Admin-Token: $T" "http://127.0.0.1:29091/admin/requests?limit=5&status=ok"
```
