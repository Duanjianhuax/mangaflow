#!/usr/bin/env bash
# MangaFlow MCP 演示脚本：不依赖 Cursor，直接在终端跑一次完整的 MCP 会话
# 用法：bash demo.sh            （默认演示工具清单 + 查剧 + 看板 + 知识库检索）
#       bash demo.sh tools      （只列工具清单，最快的 3 秒版）
#
# 前置：后端已启动在 8081
set -u
API="${MANGAFLOW_API:-http://127.0.0.1:8081/api/v1}"
DIR="$(cd "$(dirname "$0")" && pwd)"
MODE="${1:-full}"

if ! curl -s -m 3 -o /dev/null "http://127.0.0.1:8081/actuator/health" 2>/dev/null; then
  echo "后端没起来，先执行：cd ../backend && mvn spring-boot:run" >&2
  exit 1
fi

INIT='{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"demo","version":"1.0"}}}'
INITED='{"jsonrpc":"2.0","method":"notifications/initialized"}'
LIST='{"jsonrpc":"2.0","id":2,"method":"tools/list"}'

if [ "$MODE" = "tools" ]; then
  REQS=$(printf '%s\n%s\n%s\n' "$INIT" "$INITED" "$LIST")
else
  REQS=$(printf '%s\n%s\n%s\n%s\n%s\n%s\n' \
    "$INIT" "$INITED" "$LIST" \
    '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"list_dramas","arguments":{}}}' \
    '{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"get_ad_dashboard","arguments":{"days":7}}}' \
    '{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"search_knowledge_base","arguments":{"query":"抖音冷启动预算怎么控","topK":2}}}')
fi

(printf '%s\n' "$REQS"; sleep 7) | (cd "$DIR" && MANGAFLOW_API="$API" node server.js 2>/dev/null) | python3 -c '
import sys, json

for line in sys.stdin:
    try:
        m = json.loads(line)
    except Exception:
        continue
    mid = m.get("id")

    if mid == 2:
        print("1) 工具清单（AI 靠 description 判断该用哪个工具）：")
        for t in m["result"]["tools"]:
            name = t["name"]
            desc = t["description"][:56]
            print("   - %-22s %s..." % (name, desc))

    elif mid == 3:
        rows = json.loads(m["result"]["content"][0]["text"])
        print("")
        print("2) list_dramas -> 真实查到的漫剧：")
        for r in rows[:3]:
            print("   #%s %s  [%s]  剧本%s版  任务%s个" % (
                r["id"], r["title"], r["status"], r.get("scriptCount"), r.get("taskCount")))

    elif mid == 4:
        d = json.loads(m["result"]["content"][0]["text"])
        k = d["kpi"]
        print("")
        print("3) get_ad_dashboard(7天) -> 真实 KPI：")
        print("   消耗 %s / 回收 %s / ROI %s / CPA %s" % (
            k["spend"], k["revenue"], k["roi"], k["cpa"]))

    elif mid == 5:
        hits = json.loads(m["result"]["content"][0]["text"])
        print("")
        print("4) search_knowledge_base -> 语义召回片段：")
        for h in hits[:2]:
            print("   [score=%.3f] %s" % (float(h.get("score", 0)), h.get("title")))
            print("      %s..." % (str(h.get("snippet", ""))[:70]))
'
