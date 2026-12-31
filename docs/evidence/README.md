# A 期证据 · 1a「文本链路确实经 relaymeter 网关」

`/admin/requests`、`/admin/traces` 是有保留期的可观测数据，会滚掉；此处把当时拿到的原始返回**原样**存档，便于三个月后复现。

| 文件 | 来源 | 说明 |
| --- | --- | --- |
| `A-1a-00-destination-proof.json` | 运行实例 `/proc/<pid>/environ` + `ss -ltnp` | 应用 `AI_BASE_URL` 的 host:port == relaymeter 数据面监听端口，且该端口 socket owner 就是 relaymeter 二进制。**「发给谁」的目的地证明**（key 已遮） |
| `A-1a-01-script-version.json` | `SELECT id, model, LEFT(prompt,40) p, created_at FROM script_version ORDER BY id DESC LIMIT 1` | 落库那一行：`model=openai-compat:chat-text` |
| `A-1a-02-relaymeter-requests.json` | `GET /admin/requests?limit=5&status=ok` 原始返回 | 命中行 `id=10ba88b2...`，`alias=chat-text`、`upstream_model=claude-3-haiku-20240307`、`stream=true`、`status=ok` |
| `A-1a-03-relaymeter-trace.json` | `GET /admin/traces?id=10ba88b2...` 原始返回 | `request_preview` 含 `SCRIPT_SYSTEM` 前 30 字、`events=[attempt,done]`、`request_sha256` |
| `A-1a-04-triple-alignment.json` | 程序化比对结果 | 模型名链 / prompt 逐字 / trace 归属三项自检，`verdict=PASS` |

## 复现命令（取证实例：AI_PROVIDER=openai，AI_BASE_URL 指向本地 relaymeter）

```bash
# 目的地：应用配的 base_url 就是 relaymeter 监听端口
ss -ltnp | grep 28091                     # → relaymeter-v0.1.0 pid
tr '\0' '\n' < /proc/<app_pid>/environ | grep AI_BASE_URL

# 1) 落库行
# 2) 网关请求
curl -s -H "X-Admin-Token: $T" "http://127.0.0.1:29091/admin/requests?limit=5&status=ok"
# 3) 该请求的 trace
curl -s -H "X-Admin-Token: $T" "http://127.0.0.1:29091/admin/traces?id=10ba88b228a4c3f957346f4fdf6c2e57"
```

## 两点如实说明

- **不依赖 ±2s 时间窗**：`script_version.created_at` 与 relaymeter `created_at` 相差约 7.5s（DB 写入晚于网关记录），故以 payload 逐字 + trace 归属取代时间对齐。
- **`request_preview` 截断到 200 字符**（`llmrelay/internal/trace/trace.go:31 previewRunes=200`），结尾落在 system prompt 段内，故比对对象取 system prompt 开头，而非 user prompt 开头。
- 本目录不含任何 API Key / Admin Token（已脱敏）。
