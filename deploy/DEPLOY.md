# 上线部署（https://mf.t8g.duanjianhua666.xyz）

目标：把本项目部署到自有腾讯云服务器（119.45.24.228），对外地址 **https://mf.t8g.duanjianhua666.xyz**。

## 架构

```
浏览器 ──HTTPS──> 外层 Nginx（服务器已有 openresty，git 站也在用它）
                     └── /  → 宿主机 8390  前端容器（nginx + dist）
                                              ├── /api/*           → backend 容器:8081（内网）
                                              └── /api/v1/dramas/N/scripts/generate → backend（SSE，前端 nginx 已关缓冲）
                                                                      └─ MySQL 容器 + Redis 容器
```

- 前端容器发布到宿主机 `8390`（避开已被占用的 8088/8081）。
- **backend 不映射宿主机端口**，只在 compose 内网，由前端容器 nginx 反代 —— 既避免撞宿主机 8081（filebrowser），也避免后端裸奔。
- SSE 统一由前端容器的 nginx 处理（对生成端点单独关 `proxy_buffering`），外层 Nginx 只需无脑转发到 8390。


## 三步上线

### 1. DNS

DNSPod 添加记录（若 `*.t8g` 通配记录已存在，可跳过）：

| 主机记录 | 类型 | 值 |
| --- | --- | --- |
| `mf.t8g` | A | `119.45.24.228` |

### 2. 部署容器

```bash
ssh <你的服务器>            # 建议用非 root 账号 + docker 组
git clone https://t8g.duanjianhua666.xyz/git/duanjianhua666/mangaflow.git
cd mangaflow
bash deploy/deploy.sh        # 自动 git pull / 建 .env / 构建启动 / 健康检查
```

### 3. 外层 Nginx

```bash
# 本机是 openresty 容器，vhost 走挂载目录（include ./vhost/*.conf）
cp deploy/mf.t8g.duanjianhua666.xyz.conf /data/openresty/conf/vhost/
docker exec openresty nginx -t && docker exec openresty nginx -s reload
```

> 若用的是裸机 nginx：把文件放到 `/etc/nginx/conf.d/`，改证书路径为现有通配符证书，`nginx -t && nginx -s reload`。

## 必须注意的四点

1. **不要新起 nginx 容器抢 80/443**：现有 git 站已占用，冲突会把 git 服务一起打挂。
2. **`auth_basic off;` 不能省**：git 站那层 Basic Auth 会被继承，外部访客点开只会看到 401 登录框。
3. **SSE 生成端点必须关 `proxy_buffering`**：前端 nginx 已对 `/api/v1/dramas/N/scripts/generate` 单独关缓冲；外层 Nginx 也对整站关缓冲。若改用尾斜杠 `location /api/v1/dramas/`，会让裸路径 `/api/v1/dramas` 被 301 补斜杠 → Spring Boot 3 不匹配尾斜杠 → 404。
4. **AI 接入**：`.env` 里设 `AI_PROVIDER=openai` + `AI_BASE_URL` + `AI_API_KEY` + `AI_MODEL` 接真实模型（OpenAI 兼容网关即可）；留 mock 则走内置模拟。


## 排障速查

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| 打开是 401 登录框 | 外层 nginx 继承了 Basic Auth | 在 server 块加 `auth_basic off;` 并 reload |
| 页面能开但接口 502 | 后端容器没起来 | `docker compose logs --tail=100 backend`，多半是 MySQL 未就绪或端口占用 |
| 剧本生成卡住不动 | SSE 被缓冲 | 检查前端 nginx 生成端点那段是否关 `proxy_buffering`；外层 nginx 也应关 |
| 静态资源 404 | 前端构建失败或 dist 未打进镜像 | `docker compose build frontend --no-cache` |
| 登录成功但刷新后掉登录 | JWT_SECRET 每次重启变化 | `.env` 固定 `JWT_SECRET`，且 `docker compose up -d`（不要 `down`） |
