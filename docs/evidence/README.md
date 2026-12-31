# A 期证据 · 1a「文本链路确实经 relaymeter 网关」

`/admin/requests`、`/admin/traces` 是有保留期的可观测数据，会滚掉；此处把当时拿到的原始返回**原样**存档，便于三个月后复现。

分两组：
- **`-deployed`（权威）**：从**线上部署实例** mf.t8g 取。这是产品真实链路。
- **能力证据（无后缀）**：早期在本地取证实例上跑的，留作能力已具备的旁证，不作产品链路结论。

## deployed 组（线上部署实例，relaymeter 容器化后）

| 文件 | 来源 | 说明 |
| --- | --- | --- |
| `A-1a-00-destination-proof-deployed.json` | 部署实例 `docker ps` + backend 容器 `env` + DNS | backend `AI_BASE_URL=http://relaymeter:28091/v1`，`relaymeter` 解析到容器 IP，`mf-relaymeter` 无 ports 映射（仅内部 28091）。**「发给谁」闭合**（key 已遮） |
| `A-1a-01-script-version-deployed.json` | `SELECT id, model, LEFT(prompt,40), created_at FROM script_version ORDER BY id DESC LIMIT 1`（utf8mb4） | 落库行 `id=13`，`model=openai-compat:chat-text` |
| `A-1a-02-relaymeter-requests-deployed.json` | 部署实例 `GET /admin/requests?limit=3&status=ok` 原始返回 | 命中 `id=70c61ef9...`，`alias=chat-text`、`upstream_model=claude-3-haiku-20240307`、`stream=true`、`status=ok` |
| `A-1a-03-relaymeter-trace-deployed.json` | 部署实例 `GET /admin/traces?id=70c61ef9...` 原始返回 | `request_preview` 含 `SCRIPT_SYSTEM` 前 30 字、`events=[attempt,done]`、`request_sha256` |
| `A-1a-04-triple-alignment-deployed.json` | 程序化比对 | 模型名链 / prompt 逐字 / trace 归属 / 时间首尾咬合（0.18s）四项自检，`verdict=PASS` |

**复现（部署实例，relaymeter 不对外发布，用 docker exec）：**

```bash
docker ps --filter name=mf-
docker exec mf-backend sh -c 'tr "\0" "\n" < /proc/1/environ | grep AI_'
docker exec mf-relaymeter curl -fsS -H "X-Admin-Token: $T" "http://127.0.0.1:29091/admin/requests?limit=3&status=ok"
docker exec mf-relaymeter curl -fsS -H "X-Admin-Token: $T" "http://127.0.0.1:29091/admin/traces?id=70c61ef9ef8cee1960c65db31a6d2808"
docker exec mf-mysql mysql --default-character-set=utf8mb4 -uroot -p*** -e \
  "SELECT id,model,LEFT(prompt,40),created_at FROM mangaflow.script_version ORDER BY id DESC LIMIT 1;"
```

## 能力证据组（无后缀，早期本地取证实例）

| 文件 | 说明 |
| --- | --- |
| `A-1a-00-destination-proof.json` | 早期：应用 `AI_BASE_URL` 的 host:port == 本地 relaymeter 监听端口（非线上） |
| `A-1a-01-script-version.json` / `02` / `03` / `04` | 同一逻辑在本地取证实例上的返回 |

> 注意：**能力证据不等于产品链路**。线上真实链路以 `-deployed` 组为准。

## 三点如实说明

- **`script_version.model` 是网关别名**（`openai-compat:chat-text`），不是上游模型；上游 `claude-3-haiku` 由 relaymeter 映射，在 `admin/requests` / `traces` 的 `upstream_model` 里可见。
- **时间首尾咬合**：gateway `created_at=1798716284`（19:24:44），`total_ms=6820` → 上游响应结束 ≈ 19:24:50.82；`script_version.created_at=19:24:51` 正是**流结束后落库**，相差 **0.18 秒**。这是同一次请求的首尾（网关发起 → DB 落库），配合 payload 逐字 + 模型链，四重闭合。
- **`request_preview` 截断到 200 字符**（`llmrelay/internal/trace/trace.go:31 previewRunes=200`），结尾落在 system prompt 段内，故比对对象取 system prompt 开头。
- 本目录不含任何 API Key / Admin Token（已脱敏；非 deployed 组里 relaymeter dist 绝对路径也已替换为 `<RELAYMETER_DIST_DIR>`）。
