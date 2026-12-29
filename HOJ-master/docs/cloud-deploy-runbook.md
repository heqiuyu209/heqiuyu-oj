# HOJ 云端生产部署手册（单机与双机）

本文面向开源部署场景，覆盖 `heqiuyu209/heqiuyu-oj` 与独立检索引擎仓库 `heqiuyu209/AlgoYu-RAG` 的服务器配置选型、单机部署、双机隔离部署、HTTPS 反向代理、发布包导入与部署后验收。

## 1. 服务器配置选型建议

实测本地 8 容器空闲常驻内存如下。

- **不含 `hoj-rag`（7 个基础服务）**：约 `3.11 GiB`（`hoj-backend` `1.13 GiB`、`hoj-mysql` `0.76 GiB`、`hoj-judgeserver` `0.56 GiB`、`hoj-nacos` `0.50 GiB`、`hoj-planning-worker` `0.13 GiB`、`hoj-frontend` `15 MiB`、`hoj-redis` `10 MiB`）。
- **含 `hoj-rag`（8 个服务，加载 `BGE-M3` ONNX + `mMARCO` ONNX）**：约 `4.77 GiB`（`hoj-rag` 单独常驻 `1.66 GiB`）。

基于实测基线与构建/峰值冗余，推荐按以下档位选型（系统盘建议 `>= 40 GB` SSD，启用离线模型与媒体时建议 `>= 80 GB`）。

| 部署档位 | 适用场景 | 最低配置 | 推荐配置 |
| --- | --- | --- | --- |
| 纯 OJ 轻量单机 | 不启用 `hoj-rag`，仅跑判题、训练、客观题、技能树与 TRD | `2 核 4 GB`（必配 `4 GB` Swap） | `4 核 8 GB` |
| 完整单机学习站 | 启用 `hoj-rag` 在线检索与重排（在本地完成视频转写和入库后导包上云） | `4 核 8 GB`（建议配 `4 GB` Swap） | `4 核 16 GB` |
| 全功能一体化单机 | 线上直接跑 `faster-whisper-small` 视频转写、PDF OCR、RAG 与判题 | `4 核 16 GB` | `8 核 16 GB` |
| 双机隔离竞赛集群 | 100 至 300 人正式比赛或高并发判题 | 业务机 `4 核 8 GB` + 判题机 `2 核 4 GB` | 业务机 `4 核 16 GB`（含 RAG）+ 判题机 `4 核 8 GB`（可扩多台） |

> 若单机只有 `4 GB` 内存，请先配置 `4 GB` Swap，并在构建阶段建议在本地构建镜像后导出上传，避免在云端编译 Maven 和 Webpack 时触发 OOM。

## 2. 独立中台服务对接方式（低耦合高内聚）

`heqiuyu-oj` 核心底座与 `AlgoYu` 系列独立中台完全解耦，各中台均遵循「独立仓库、独立镜像、独立存储、签名 HTTP / Token 契约」原则，未启用时主站可降级独立运行。

- **`AlgoYu-RAG`（Python）**：离线多模态知识检索中台（已独立仓库）。
- **`AlgoYu-Judge`（Go + `go-judge`）**：规划拆分的分布式租约调度与 OJ / AI 双模沙箱评测中台。
- **`AlgoYu-Guard`（Go + Redis Lua + `tree-sitter`）**：规划拆分的实时业务安全、动态规则与反作弊风控中台。
- **`AlgoYu-Data`（Python + CDC + DuckDB / ClickHouse）**：规划拆分的四层数仓、指标字典与学情画像数据中台。

### 2.1 方式一：完全独立部署（推荐中台化方式）

将 `AlgoYu-RAG` 作为独立项目单独构建与运行（可放在另一台计算节点或同机独立 Compose 项目），只暴露内网 `:8097` 给业务机：

1. 在 RAG 节点克隆 `https://github.com/heqiuyu209/AlgoYu-RAG.git` 并使用其根目录 `Dockerfile.hoj` 构建运行，挂载离线模型目录与 32 字节小写 hex 共享密钥文件 `/run/hoj-rag/service.key`。
2. 在 `heqiuyu-oj` 业务机无需克隆 `AlgoYu-RAG` 源码，只需向 `hoj-backend` 注入 `HOJ_RAG_URL=http://<RAG内网地址>:8097` 与同款只读密钥文件 `HOJ_RAG_SHARED_KEY_FILE=/run/hoj-rag/service.key` 即可完成对接。
3. 后续独立拆分的风控中台、数据中台采用相同模式接入，业务主站升级与各中台发版互不阻塞。

### 2.2 方式二：同机 Compose 叠加联编

若在单台服务器同时编排主站与 RAG，可在 `/opt/hoj` 下并排放置两个仓库与离线模型目录。

```text
/opt/hoj/
├── heqiuyu-oj/          # 主仓库（git clone https://github.com/heqiuyu209/heqiuyu-oj.git）
├── AlgoYu-RAG/          # 仅启用 RAG 源码构建时需要（使用预构建镜像时可省略）
├── models/              # 仅启用 RAG / 视频转写时需要，只读挂载进容器
│   ├── bge-m3/
│   ├── bge-m3-onnx/
│   ├── mmarco-minilm/
│   ├── mmarco-onnx/
│   └── whisper-small/   # 仅启用 compose.video.yaml 时需要
└── testcases/           # 题目测试点宿主机绑定目录（启动前必须先创建）
```

| 启用档位 | 是否需要 `AlgoYu-RAG` | 追加的 Compose 覆盖与环境文件 |
| --- | --- | --- |
| 仅 OJ | 不需要 | 无 |
| OJ + 基础稠密 RAG | 需要（镜像或源码） | `-f ./HOJ-master/compose.rag.yaml` + `--env-file /etc/hoj/rag.env`（需 `bge-m3` 与 `bge-m3-onnx`） |
| OJ + 完整重排/上下文投影（可选视频转写） | 需要（镜像或源码） | 追加 `-f ./HOJ-master/compose.rag-rerank.yaml -f ./HOJ-master/compose.rag-context.yaml`（在线转写再追加 `-f ./HOJ-master/compose.video.yaml`） |

启用 RAG 时，从模板复制出 `/etc/hoj/rag.env`（参考 [HOJ-master/.env.rag.example](../.env.rag.example)），填写绝对路径并保持 `HOJ_RAG_MIN_SCORE=0.52`。若使用预构建镜像，只需设置 `HOJ_RAG_IMAGE` 并在启动时加 `--no-build`。

```bash
cp /opt/hoj/heqiuyu-oj/HOJ-master/.env.rag.example /etc/hoj/rag.env
```

> `HOJ-master/compose.rag.yaml` 支持预构建镜像与源码构建两种方式，模型权重始终以 `:ro` 方式从宿主机挂载，不会打入镜像。

## 3. 方案 A：单机生产部署（1 台服务器）

单机模式下，`compose.cloud-single.yaml` 会重新启用 `hoj-judgeserver` 并走 Docker 内部网络访问 `hoj-nacos:8848`、`hoj-mysql:3306` 与 `hoj-redis:6379`。宿主机上的 `3306`、`6379`、`8848` 与 `8080` 全部绑定在 `127.0.0.1`，公网只需开放 `80` 和 `443`。

### 3.1 准备目录与生成随机凭据

需要 Python 3.9+ 与 `bcrypt`（例如 `pip3 install bcrypt`）。

```bash
sudo mkdir -p /opt/hoj/testcases
cd /opt/hoj/heqiuyu-oj
python3 HOJ-master/hoj-deploy/cloud-init.py /etc/hoj --single-host --cases /opt/hoj/testcases
```

命令会在 `/etc/hoj/`（仓库外部，权限 `0700`）生成 `app.env`、`bootstrap.sql` 和 `initial-admin`。

### 3.2 校验并启动单机栈

仅 OJ 单机启动命令如下。

```bash
cd /opt/hoj/heqiuyu-oj
docker compose --project-name hoj-prod \
  --env-file /etc/hoj/app.env \
  -f ./HOJ-master/compose.yaml \
  -f ./HOJ-master/compose.cloud.yaml \
  -f ./HOJ-master/compose.cloud-single.yaml \
  config --quiet

docker compose --project-name hoj-prod \
  --env-file /etc/hoj/app.env \
  -f ./HOJ-master/compose.yaml \
  -f ./HOJ-master/compose.cloud.yaml \
  -f ./HOJ-master/compose.cloud-single.yaml \
  up -d --build
```

完整单机学习站（OJ + `hoj-rag` 含重排与上下文投影）在上面命令中追加 `--env-file /etc/hoj/rag.env` 和 3 份 RAG 覆盖文件即可。

```bash
docker compose --project-name hoj-prod \
  --env-file /etc/hoj/app.env \
  --env-file /etc/hoj/rag.env \
  -f ./HOJ-master/compose.yaml \
  -f ./HOJ-master/compose.cloud.yaml \
  -f ./HOJ-master/compose.cloud-single.yaml \
  -f ./HOJ-master/compose.rag.yaml \
  -f ./HOJ-master/compose.rag-rerank.yaml \
  -f ./HOJ-master/compose.rag-context.yaml \
  up -d --build
```

## 4. 方案 B：双机隔离生产部署（业务机 + 独立判题机）

双机模式下，业务机不运行特权沙箱容器；判题机在另一台独立私网主机运行 `compose.judge.yaml`。示例私网 IP 为业务机 `10.5.0.2`、判题机 `10.5.0.3`。

### 4.1 生成双机凭据并配置共享测试点

两台主机均须挂载同一套可读写测试点目录 `/opt/hoj/testcases`（如 NFS 或云共享文件系统），避免直接使用包含 `lost+found` 的文件系统根目录。

```bash
sudo mkdir -p /opt/hoj/testcases
cd /opt/hoj/heqiuyu-oj
python3 HOJ-master/hoj-deploy/cloud-init.py /etc/hoj \
  --app-ip 10.5.0.2 \
  --judge-ip 10.5.0.3 \
  --cases /opt/hoj/testcases
```

脚本会在 `/etc/hoj/` 生成 `app.env`（已自动写入 `HOJ_NACOS_BIND_IP='10.5.0.2'`）、`judge.env`、`bootstrap.sql` 和 `initial-admin`。将 `judge.env` 安全复制到判题机的 `/etc/hoj/judge.env`。

### 4.2 安全组规则

- **业务机（`10.5.0.2`）**：公网仅放行 `80 / 443`；私网 `3306`、`6379`、`8848` **仅对判题机内网 IP（`10.5.0.3`）放行**。
- **判题机（`10.5.0.3`）**：不绑公网入站端口；私网 `8088` **仅对业务机内网 IP（`10.5.0.2`）放行**。

> 注意：内置 Nacos 1.4.2 会忽略 Nacos 2.2+ 的部分鉴权参数，严禁将 `8848` 暴露给公网或 `0.0.0.0/0`。

### 4.3 先起业务机，再起判题机

业务机启动（如需同时启用 RAG，同方案 A 追加 `--env-file /etc/hoj/rag.env` 与 RAG 覆盖文件）。

```bash
cd /opt/hoj/heqiuyu-oj
docker compose --project-name hoj-prod \
  --env-file /etc/hoj/app.env \
  -f ./HOJ-master/compose.yaml \
  -f ./HOJ-master/compose.cloud.yaml \
  up -d --build
```

确认业务机容器健康且 `hoj-backend` 完成启动后，在判题机启动判题服务。

```bash
cd /opt/hoj/heqiuyu-oj
docker compose --project-name hoj-judge \
  --env-file /etc/hoj/judge.env \
  -f ./HOJ-master/compose.judge.yaml \
  up -d --build
```

## 5. 宿主机 HTTPS 反向代理

`hoj-frontend` 在云端覆盖下仅监听 `127.0.0.1:8080`。使用 Chrome 扩展 **HOJKit**（L2 比赛监考心跳、CF/VP 插件提交与题面采集）时，站点必须通过 `https://` 域名访问，裸 `http://公网IP` 会被 Chrome MV3 安全策略拦截。

参考模板见 [HOJ-master/hoj-deploy/nginx-host-https.conf.example](../hoj-deploy/nginx-host-https.conf.example)，配置要点如下。

- 透传 `X-Real-IP`、`X-Forwarded-For` 与 `X-Forwarded-Proto`。
- `/api/ai/chat/stream` 与 `/api/admin/data-screen/ai-analyze/stream` 必须关闭代理缓冲（`proxy_buffering off`）。
- 放开 `client_max_body_size 512m` 与视频/PDF 上传路由超时。

## 6. 一键导入公测发布包

先执行 `--dry-run` 校验压缩包 SHA-256 与表清单，再正式导入。最新全量包为 `hoj-public-beta-bundle-v4.tar.gz`（含 28 篇文档、45 道编程题、240 个测试点、3 场训练、44 道客观题、2 套题集/试卷、18 条团队 TRD 与 Qdrant 向量索引）。

```bash
# 完整学习站（不跑线上 Whisper 视频转写时追加 --skip-video-media）
python3 HOJ-master/scripts/import-knowledge-bundle.py \
  --bundle ./hoj-public-beta-bundle-v4.tar.gz \
  --mysql-container hoj-prod-hoj-mysql-1 \
  --rag-container hoj-prod-hoj-rag-1 \
  --backend-container hoj-prod-hoj-backend-1 \
  --skip-video-media \
  --dry-run

# 确认输出 DRY_RUN_OK 后去掉 --dry-run 执行正式导入
python3 HOJ-master/scripts/import-knowledge-bundle.py \
  --bundle ./hoj-public-beta-bundle-v4.tar.gz \
  --mysql-container hoj-prod-hoj-mysql-1 \
  --rag-container hoj-prod-hoj-rag-1 \
  --backend-container hoj-prod-hoj-backend-1 \
  --skip-video-media
```

纯 OJ 部署（未启动 `hoj-rag`）时，添加 `--skip-rag --skip-video-media` 即可跳过向量卷与视频原件恢复。

## 7. 部署后验收与首次登录配置

1. 查看 `/etc/hoj/initial-admin` 获取随机初始密码，登录 `root` 账号并立即修改密码。
2. 进入「后台 → 系统配置」设置站点名称、`baseUrl`（改为正式 `https://域名`）和邮箱 SMTP（暂不配置邮箱时关闭注册邮箱验证码开关）。
3. 进入「后台 → 系统配置 → AI 模型池」填入线上 DeepSeek 或 OpenAI 兼容 API Key 与每日配额（发布包不包含本地密钥卷）。
4. 若启用了 `hoj-rag`，登录后台调用或访问 `/api/admin/knowledge/sync-status` 核对已发布文档同步完成。
5. 运行端到端冒烟验证脚本，确认输出 `E2E_SUMMARY: 13/13 passed`（纯 OJ 未启 `hoj-rag` 时 `rag_positive` 按预期跳过或需单独检查）。

```bash
python3 HOJ-master/scripts/verify-hoj-e2e.py \
  --base-url http://127.0.0.1:8080 \
  --username root \
  --password "<管理员密码>"
```

## 8. 升级与安全维护

- 更新镜像后运行 `docker image prune -f` 清理旧悬挂镜像，**严禁执行 `docker volume prune`**。
- 停机全量备份与校验使用 `HOJ-master/hoj-deploy/volume-backup.py`，详见 [HOJ-master/hoj-deploy/README.md](../hoj-deploy/README.md)。
