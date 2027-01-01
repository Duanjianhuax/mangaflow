#!/usr/bin/env bash
# MangaFlow B 期日终对账：app(MySQL credit_ledger) 与网关(SQLite requests) 两侧各查一次，差异落 recon_daily。
# 不做跨库 join（两个库、两个语言栈、两个进程）；边查边比。
#
# 时区：stat_date 按 Asia/Shanghai；网关 requests.created_at 是 UTC unix 秒，
#       所以把「CST 当日 00:00 → 次日 00:00」换算成绝对 epoch（同一瞬间），两侧才能对上。
#
# 用法：
#   scripts/recon-daily.sh                 # 对账「昨天」(CST)
#   STAT_DATE=2026-12-31 scripts/recon-daily.sh
# 依赖：mysql 客户端、sqlite3。
# 连接可用环境变量覆盖（默认走 docker exec，适配 compose 环境）：
#   MYSQL_CMD   默认 "docker exec -i mf-mysql mysql -uroot -pmangaflow123 mangaflow -N -B"
#   GW_DB       默认 ./data/relaymeter/relay.db
#   GW_KEY_ID   默认 bootkey1（relaymeter bootstrap 的 mfapp 客户端）
set -euo pipefail

STAT_DATE="${STAT_DATE:-$(TZ=Asia/Shanghai date -d 'yesterday' +%Y-%m-%d)}"
GW_DB="${GW_DB:-./data/relaymeter/relay.db}"
GW_KEY_ID="${GW_KEY_ID:-bootkey1}"
MYSQL_CMD="${MYSQL_CMD:-docker exec -i mf-mysql mysql -uroot -pmangaflow123 mangaflow -N -B}"

# 命令必须存在
command -v sqlite3 >/dev/null || { echo "缺少 sqlite3" >&2; exit 1; }

# ---- 区间：CST 当日 [00:00, 次日 00:00) ----
NEXT_DATE="$(TZ=Asia/Shanghai date -d "$STAT_DATE +1 day" +%Y-%m-%d)"
# app 侧：DATETIME 列按 Asia/Shanghai 墙钟，直接传本地字符串
APP_FROM="$STAT_DATE 00:00:00"
APP_TO="$NEXT_DATE 00:00:00"
# 网关侧：把同一瞬间换算成 UTC epoch 秒
GW_FROM="$(TZ=Asia/Shanghai date -d "$APP_FROM" +%s)"
GW_TO="$(TZ=Asia/Shanghai date -d "$APP_TO" +%s)"

echo "[recon] stat_date(CST)=$STAT_DATE  gw_window=[$GW_FROM,$GW_TO) UTC-epoch  app_window=[$APP_FROM,$APP_TO)"

# ---- app 侧（MySQL）----
# 只用 HOLD+SETTLE 计消耗（REFUND 冲平失败笔，不计入当日花费）；tokens 取 SETTLE 行的真实值。
APP_SQL="
SELECT
  COALESCE(COUNT(DISTINCT biz_no),0),
  COALESCE(SUM(tokens_in),0),
  COALESCE(SUM(tokens_out),0),
  COALESCE(-SUM(delta),0)
FROM credit_ledger
WHERE biz_type='SCRIPT' AND kind IN ('HOLD','SETTLE')
  AND created_at >= '$APP_FROM' AND created_at < '$APP_TO';"
APP_ROW="$($MYSQL_CMD -e "$APP_SQL")"
APP_CALLS=$(echo "$APP_ROW" | awk -F'\t' '{print $1}')
APP_TIN=$(echo "$APP_ROW"   | awk -F'\t' '{print $2}')
APP_TOUT=$(echo "$APP_ROW"  | awk -F'\t' '{print $3}')
APP_CREDITS=$(echo "$APP_ROW" | awk -F'\t' '{print $4}')

# ---- 网关侧（SQLite，UTC 日切）----
GW_SQL="
SELECT
  COALESCE(COUNT(*),0),
  COALESCE(SUM(prompt_tokens),0),
  COALESCE(SUM(completion_tokens),0),
  COALESCE(SUM(cost_usd),0)
FROM requests
WHERE key_id='$GW_KEY_ID'
  AND created_at >= $GW_FROM AND created_at < $GW_TO;"
GW_ROW="$(sqlite3 -separator $'\t' "$GW_DB" "$GW_SQL")"
GW_CALLS=$(echo "$GW_ROW" | awk -F'\t' '{print $1}')
GW_TIN=$(echo "$GW_ROW"   | awk -F'\t' '{print $2}')
GW_TOUT=$(echo "$GW_ROW"  | awk -F'\t' '{print $3}')
GW_USD=$(echo "$GW_ROW"   | awk -F'\t' '{print $4}')

# ---- 差异 ----
CALL_DIFF=$(( APP_CALLS - GW_CALLS ))
TOKEN_DIFF=$(( APP_TOUT - GW_TOUT ))

# DIFF 判据：call_diff<>0 或 |token_diff|/max(gw_tokens_out,1) > 5%
DENOM=$GW_TOUT; [ "$DENOM" -lt 1 ] && DENOM=1
ABS_DIFF=${TOKEN_DIFF#-}
STATUS="OK"
if [ "$CALL_DIFF" -ne 0 ] || [ $(( ABS_DIFF * 100 )) -gt $(( DENOM * 5 )) ]; then
  STATUS="DIFF"
fi

# 归因：当天 429 次数、estimated 笔数（两边各查，写进 note）
GW_429="$(sqlite3 "$GW_DB" "SELECT COUNT(*) FROM requests WHERE key_id='$GW_KEY_ID' AND http_status=429 AND created_at >= $GW_FROM AND created_at < $GW_TO;" 2>/dev/null || echo 0)"
GW_EST="$(sqlite3 "$GW_DB" "SELECT COUNT(*) FROM requests WHERE key_id='$GW_KEY_ID' AND estimated=1 AND created_at >= $GW_FROM AND created_at < $GW_TO;" 2>/dev/null || echo 0)"
APP_EST="$($MYSQL_CMD -e "SELECT COUNT(DISTINCT biz_no) FROM credit_ledger WHERE biz_type='SCRIPT' AND kind='SETTLE' AND estimated=1 AND created_at >= '$APP_FROM' AND created_at < '$APP_TO';" 2>/dev/null || echo 0)"
NOTE="call_diff=$CALL_DIFF token_diff=$TOKEN_DIFF (app_out=${APP_TOUT} gw_out=${GW_TOUT}); gw_429=$GW_429 app_est=$APP_EST gw_est=$GW_EST"

echo "[recon] app: calls=$APP_CALLS in=$APP_TIN out=$APP_TOUT credits=$APP_CREDITS"
echo "[recon] gw : calls=$GW_CALLS in=$GW_TIN out=$GW_TOUT usd=$GW_USD"
echo "[recon] diff: $NOTE => $STATUS"

# ---- 落 recon_daily（一天一行，覆盖）----
UPSERT="
INSERT INTO recon_daily
 (stat_date,app_calls,app_tokens_in,app_tokens_out,app_credits,
  gw_calls,gw_tokens_in,gw_tokens_out,gw_usd,call_diff,token_diff,status,note,created_at)
VALUES ('$STAT_DATE',$APP_CALLS,$APP_TIN,$APP_TOUT,$APP_CREDITS,
        $GW_CALLS,$GW_TIN,$GW_TOUT,$GW_USD,$CALL_DIFF,$TOKEN_DIFF,'$STATUS','$NOTE',NOW())
ON DUPLICATE KEY UPDATE
  app_calls=VALUES(app_calls), app_tokens_in=VALUES(app_tokens_in), app_tokens_out=VALUES(app_tokens_out),
  app_credits=VALUES(app_credits), gw_calls=VALUES(gw_calls), gw_tokens_in=VALUES(gw_tokens_in),
  gw_tokens_out=VALUES(gw_tokens_out), gw_usd=VALUES(gw_usd), call_diff=VALUES(call_diff),
  token_diff=VALUES(token_diff), status=VALUES(status), note=VALUES(note), created_at=VALUES(created_at);"
echo "$UPSERT" | $MYSQL_CMD
echo "[recon] wrote recon_daily for $STAT_DATE ($STATUS)"
