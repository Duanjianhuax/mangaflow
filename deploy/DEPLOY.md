# 上线部署（https://mf.t8g.duanjianhua666.xyz）

目标：把本项目部署到自有腾讯云服务器（119.45.24.228），对外地址 **https://mf.t8g.duanjianhua666.xyz**。

## 架构

```
浏览器 ──HTTPS──> 外层 Nginx（服务器已有，git 站也在用它）
                     ├── /            → 127.0.0.1:8088  前端容器（nginx + dist）
                     └── /api/v1/dramas/ → 127.0.0.1:8081 后端容器（SSE 直连，关缓冲）
                                                   └─ MySQL 容器 + Redis 容器
```

容器端口只绑 `127.0.0.1`，公网流量一律经外层 Nginx —— 避免后端 8081 直接裸奔。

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
sudo cp deploy/mf.t8g.duanjianhua666.xyz.conf /etc/nginx/conf.d/
# 改证书路径为你现有的通配符证书（CN=*.t8g.duanjianhua666.xyz）
sudo nginx -t && sudo nginx -s reload
```

## 必须注意的四点

1. **不要新起 nginx 容器抢 80/443**：现有 git 站已占用，冲突会把 git 服务一起打挂。
2. **`auth_basic off;` 不能省**：git 站那层 Basic Auth 会被继承，面试官点开只会看到 401 登录框。
3. **SSE 的 location 必须关 `proxy_buffering`**：否则剧本生成会"卡 20 秒再一次性刷出"，演示效果全毁。
4. **`AI_PROVIDER=mock` 保持不变**：公开演示站不接真实模型 Key，成本与泄露风险都不值得。

## 排障速查

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| 打开是 401 登录框 | 外层 nginx 继承了 Basic Auth | 在 server 块加 `auth_basic off;` 并 reload |
| 页面能开但接口 502 | 后端容器没起来 | `docker compose logs --tail=100 backend`，多半是 MySQL 未就绪或端口占用 |
| 剧本生成卡住不动 | SSE 被缓冲 | 检查 `/api/v1/dramas/` 那段 location 是否命中（`nginx -T | grep -A20 mf.t8g`） |
| 静态资源 404 | 前端构建失败或 dist 未打进镜像 | `docker compose build frontend --no-cache` |
| 登录成功但刷新后掉登录 | JWT_SECRET 每次重启变化 | `.env` 固定 `JWT_SECRET`，且 `docker compose up -d`（不要 `down`） |
