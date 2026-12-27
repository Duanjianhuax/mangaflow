#!/usr/bin/env bash
# 服务器端一键部署：在仓库根目录执行 bash deploy/deploy.sh
# 前置：已装 Docker + Docker Compose v2；外层 Nginx 已加 deploy/mf.t8g.duanjianhua666.xyz.conf
set -euo pipefail

cd "$(dirname "$0")/.."
echo "==> 当前目录：$(pwd)"

echo "==> 拉取最新代码"
git pull --ff-only

if [ ! -f .env ]; then
  cp .env.example .env
  echo "==> 已生成 .env（请按需修改 JWT_SECRET）"
fi

echo "==> 构建并启动容器"
docker compose up -d --build

echo "==> 等待服务就绪"
# backend 不映射宿主机端口（避免撞 8081 filebrowser），健康检查走容器内
for i in $(seq 1 30); do
  if docker compose exec -T backend wget -qO- http://127.0.0.1:8081/actuator/health 2>/dev/null | grep -q UP; then
    echo "    后端 OK"
    break
  fi
  sleep 2
  [ "$i" = "30" ] && echo "    !! 后端 60 秒未就绪，查看日志：docker compose logs --tail=100 backend"
done

curl -fsS -m 3 -o /dev/null http://127.0.0.1:8390/ && echo "    前端 OK" || echo "    !! 前端未响应：docker compose logs --tail=50 frontend"

echo "==> 容器状态"
docker compose ps

echo
echo "==> 对外验证（服务器本机）"
curl -s -o /dev/null -w "    https://mf.t8g.duanjianhua666.xyz  -> %{http_code}\n" https://mf.t8g.duanjianhua666.xyz/ || true
echo "    期望 200；若是 401 说明外层 nginx 还在继承 Basic Auth（检查 auth_basic off;）"
