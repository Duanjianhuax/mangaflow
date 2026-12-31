# 上线部署（https://mf.t8g.duanjianhua666.xyz）

目标：把本项目部署到自有腾讯云服务器（<your-server-ip>），对外地址 **https://mf.t8g.duanjianhua666.xyz**。

## 架构

```
浏览器 ──HTTPS──> 外层 Nginx（服务器已有 openresty，git 站也在用它）
                     └── /  → 宿主机 8390  前端容器（nginx + dist）
                                              ├── /api/*           → backend 容器:8081（内网）
                                              ├── /placeholders/* /covers/* → backend（本地占位图/封面，前端 nginx 显式反代）
                                              └── /api/v1/dramas/N/scripts/generate → backend（SSE，前端 nginx 已关缓冲）
                                                                      └─ MySQL + Redis + relaymeter（文本经它出网）
```

- 前端容器发布到宿主机 `8390`（避开已被占用的 8088/8081）。
- **backend / relaymeter 不映射宿主机端口**，只在 compose 内网：backend 由前端容器 nginx 反代，relaymeter 由 backend 用容器名 `http://relaymeter:28091/v1` 直连 —— 避免后端裸奔，也绕开宿主防火墙（宿主 INPUT 是 DROP，裸进程绑网桥地址容器够不着）。
- SSE 统一由前端容器的 nginx 处理（对生成端点单独关 `proxy_buffering`），外层 Nginx 只需无脑转发到 8390。


## 三步上线

### 1. DNS

DNSPod 添加记录（若 `*.t8g` 通配记录已存在，可跳过）：

| 主机记录 | 类型 | 值 |
| --- | --- | --- |
| `mf.t8g` | A | `<your-server-ip>` |

### 2. 部署容器

```bash
ssh <你的服务器>            # 建议用非 root 账号 + docker 组
git clone https://<your-git-host>/<you>/mangaflow.git
cd mangaflow

# ⚠️ 仓库不含 relaymeter 二进制（.gitignore 挡），先按 deploy/relaymeter/README.md 编好放进去：
#   cp <llmrelay>/dist/relaymeter-v0.1.0-linux-amd64 deploy/relaymeter/relaymeter && chmod +x
# 并自备 ./data/relaymeter/bootstrap.yaml（含 provider key，勿提交）。

bash deploy/deploy.sh        # 自动 git pull / 建 .env / 构建启动 / 健康检查
```

> 若跳过上一步直接 `docker compose up`，会在 `COPY relaymeter` 那步构建失败——因为二进制不在仓库里。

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
4. **AI 接入**：`.env` 里文本链路设 `AI_BASE_URL=http://relaymeter:28091/v1` + `AI_MODEL=<网关别名，如 chat-text>` + `AI_API_KEY=<relaymeter bootstrap 里 keys 段签发的客户端 key>`，由 relaymeter 转发真实上游。
   - **图像链路独立**：`AI_IMAGE_PROVIDER` 与 `AI_IMAGE_BASE_URL` **必须成对改**。`AI_IMAGE_PROVIDER=openai` 却没配 `AI_IMAGE_BASE_URL` → **启动 fail-fast**（不静默回落 mock）；只用 mock 图就显式 `AI_IMAGE_PROVIDER=mock`（当前线上即此：文本真、图像 mock）。
   - `script_version.model` 存的是**网关别名**，真实上游模型由 relaymeter 映射，可在 `admin/requests` / `admin/traces` 的 `upstream_model` 看到。


## 排障速查

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| 打开是 401 登录框 | 外层 nginx 继承了 Basic Auth | 在 server 块加 `auth_basic off;` 并 reload |
| 页面能开但接口 502 | 后端容器没起来 | `docker compose logs --tail=100 backend`，多半是 MySQL 未就绪或端口占用 |
| 改代码后重启，接口 502 / 新接口 404 | **两个独立坑**：① `docker compose up -d` **不重建镜像**，跑的还是旧 jar（新接口 404）；② `--force-recreate backend` 会给 backend 换容器 IP，而 `mf-frontend` 的 nginx 把 `proxy_pass http://backend` 在**启动时解析成 IP**缓存了，IP 变了就 502 | ① 改代码后必须 `docker compose up -d --build backend`；② 重建 backend 后**必须 `docker restart mf-frontend`** 让它重新解析。根治（B 期待做）：前端 nginx 用变量 + `resolver` 动态解析上游 |
| 剧本生成卡住不动 | SSE 被缓冲 | 检查前端 nginx 生成端点那段是否关 `proxy_buffering`；外层 nginx 也应关 |
| 静态资源 404 | 前端构建失败或 dist 未打进镜像 | `docker compose build frontend --no-cache` |
| 图片位空 / 占位图返回整页 HTML | 前端 nginx 把 `/placeholders` `/covers` 兜成 SPA 的 index.html | 确认 `frontend/nginx.conf` 有对 `/placeholders/` `/covers/` 的 `proxy_pass`（已内置），改完重建 frontend |
| 登录成功但刷新后掉登录 | JWT_SECRET 每次重启变化 | `.env` 固定 `JWT_SECRET`，且 `docker compose up -d`（不要 `down`） |
