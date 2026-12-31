# HOJ 云端生产部署操作手册

本文面向开源部署与运维场景，提供 `heqiuyu209/heqiuyu-oj` 与独立检索引擎仓库 `heqiuyu209/AlgoYu-RAG` 从选型、环境准备、镜像构建、数据导入到上线验收的完整操作路径。所有配置示例与排障条目均经过真实 `2 核 8 GB` 云服务器验证，默认不改变任何境外/标准环境的构建行为。

## 目录

- [1. 服务器配置选型与实测基线](#1-服务器配置选型与实测基线)
- [2. 独立中台与目录结构](#2-独立中台与目录结构)
- [3. 方案 A：单机生产部署](#3-方案-a单机生产部署)
  - [3.1 准备目录与生成凭据](#31-准备目录与生成凭据)
  - [3.2 校验并启动单机栈](#32-校验并启动单机栈)
  - [3.3 境内 2C8G 轻量完整站实战配置](#33-境内-2c8g-轻量完整站实战配置)
- [4. 方案 B：双机隔离部署](#4-方案-b双机隔离部署)
- [5. 宿主机 HTTPS 反向代理](#5-宿主机-https-反向代理)
- [6. 导入公测数据包](#6-导入公测数据包)
- [7. 部署后验收与初始化](#7-部署后验收与初始化)
- [8. 升级、备份与回滚](#8-升级备份与回滚)
- [9. 常见问题与排障（FAQ）](#9-常见问题与排障faq)

---

## 1. 服务器配置选型与实测基线

### 1.1 实测内存占用参考

- **本地 8 容器空闲基线（`BGE-M3` ONNX + `mMARCO` ONNX）**：合计约 `4.77 GiB`；不含 `hoj-rag` 的 7 个基础服务约 `3.11 GiB`。
- **云端 2C8G 实测（`Ubuntu 24.04`，`BGE-M3` PyTorch CPU + `mMARCO` ONNX + 上下文投影 `r1`）**：
  - 建索引后高水位：`4.2 GiB / 7.5 GiB`（`hoj-rag` 约 `1.51 GiB`），磁盘 `33 GB / 79 GB`。
  - 日常稳态（2026-12-30 内测实测，16 账号 / 10 活跃 / 60 提交 / 34 生效文档）：8 容器合计常驻约 **`2.93 GiB`**，整机 `used 3.49 GiB / available 4.19 GiB`，磁盘 `42 GB / 79 GB`（56%），0 次 OOM，0 次容器重启。

| 容器 | 2026-12-30 稳态实测内存 | 建索引/高水位参考 | 稳态 CPU |
| --- | --- | --- | --- |
| `hoj-backend`（`-Xmx768m`） | `845 MiB` | `627~850 MiB` | `2.63%` |
| `hoj-rag` | `827 MiB` | `1.51 GiB` | `0.15%` |
| `hoj-mysql` | `623 MiB` | `566~650 MiB` | `1.28%` |
| `hoj-judgeserver`（单并发） | `303 MiB` | `334 MiB` | `0.30%` |
| `hoj-nacos` | `283 MiB` | `355 MiB` | `3.25%` |
| `hoj-planning-worker` | `38 MiB`（限额 `320 MiB`） | `89 MiB` | `0.23%` |
| `hoj-frontend` | `5.2 MiB` | `3.8~6 MiB` | `0.04%` |
| `hoj-redis` | `1.4 MiB` | `1.9 MiB` | `0.22%` |

> **Swap 预警说明**：若在 `2 核 8 GB` 生产机直接执行 `docker compose build`（Maven + Webpack）或上传数百页 PDF 建索引，瞬时内存会冲破 `8 GB` 并挤入 Swap（实测曾达 `3.25 GiB / 6 GiB`）。建议避开比赛时段构建或建索引，并在每次重建后执行 `docker image prune -f`。

### 1.2 推荐配置档位

系统盘建议 `>= 40 GB` SSD；启用离线模型与媒体文件时建议 `>= 80 GB`。以下档位与 [AlgoYu-RAG 仓库 README](https://github.com/heqiuyu209/AlgoYu-RAG#服务器配置与资源基线) 保持同步。

| 部署档位 | 适用场景 | 最低配置 | 推荐配置 |
| --- | --- | --- | --- |
| 纯 OJ 核心版（无 `hoj-rag`） | 刷题、训练、Rating 比赛、荣誉体系、外部 API AI 助教、数据大屏 | `2 核 4 GB`（必配 `2~4 GB` Swap） | `4 核 8 GB` |
| 完整学习站（含 `hoj-rag`） | 启用在线检索、ONNX 重排与 `r1` 上下文投影（本地完成视频转写后导包上云） | `2 核 8 GB`（必配 `>= 4 GB` Swap，调优见 3.3） | `4 核 16 GB` |
| 全功能一体化单机 | 线上直接跑 `faster-whisper-small` 视频转写、PDF OCR、RAG 与判题 | `4 核 16 GB` | `8 核 16 GB` |
| 双机隔离竞赛集群 | 100 至 300 人正式比赛，或同时挂载独立数据/风控/评测中台 | 业务机 `2 核 8 GB` + 判题机 `4 核 8 GB` | 业务机 `4 核 16 GB`（含 RAG）+ 判题/中台机 `4 核 8/16 GB` |

> **`2 核 4 GB` 纯 OJ 调优提醒**：请使用预构建镜像部署（不在 4 GB 机器本机编译 Maven 或 Webpack），并配置低内存参数：`hoj-backend` `-Xmx512m`、`hoj-nacos` `-Xmx256m`、`MySQL` `innodb_buffer_pool_size=256M`，同时保留 `2~4 GB Swap`。

### 1.3 上线压测验证建议

正式比赛前建议在非比赛时段使用 `k6` 或 `locust` 分四步验证目标容量（同时观察 `docker stats` 与 `vmstat 1`）：

1. **读接口与榜单并发**：阶梯加压 `50 -> 100 -> 200` 并发访问首页、题库、比赛榜单、荣誉榜与大屏接口，目标 `P95 < 500ms`、错误率 `0%`。
2. **判题队列吞吐**：用测试号按 `15 / 30 / 60 次/分钟` 提交混合 AC/WA/TLE 代码，确保目标峰值下 `30s` 内消化队列且无 `System Error`。
3. **RAG 检索并发**：并发 `5 / 10 / 20` 次调用 `/api/knowledge/search`（不调外部 LLM），目标 `P95 < 2s` 且 `hoj-rag` 不 OOM、不影响同机判题。
4. **离线结算压测**：模拟 `500` 用户 / `5,000` 条 AC / `200` 人比赛，验证单次 Rating 结算与 `POST /api/admin/honor/rebuild` 耗时 `< 5s`。

---

## 2. 独立中台与目录结构

`heqiuyu-oj` 核心底座与 `AlgoYu` 系列独立中台遵循「独立仓库、独立镜像、独立存储、签名 HTTP / Token 契约」原则，未启用时主站可降级独立运行。

- **`AlgoYu-RAG`（Python）**：离线多模态知识检索中台（已独立仓库）。
- **`AlgoYu-Judge`（Go + `go-judge`）**：规划拆分的分布式租约调度与 OJ / AI 双模沙箱评测中台。
- **`AlgoYu-Guard`（Go + Redis Lua + `tree-sitter`）**：规划拆分的实时业务安全、动态规则与反作弊风控中台。
- **`AlgoYu-Data`（Python + CDC + DuckDB / ClickHouse）**：规划拆分的四层数仓、指标字典与学情画像数据中台。

### 2.1 方式一：完全独立部署（推荐中台化方式）

将 `AlgoYu-RAG` 单独构建并运行在独立计算节点（或同机独立 Compose 项目），只暴露内网 `:8097` 给业务机：

1. 在 RAG 节点克隆 `https://github.com/heqiuyu209/AlgoYu-RAG.git`，使用其根目录 `Dockerfile.hoj` 构建运行，挂载离线模型目录与 32 字节小写 hex 共享密钥文件 `/run/hoj-rag/service.key`。
2. 在 `heqiuyu-oj` 业务机无需克隆 `AlgoYu-RAG` 源码，向 `hoj-backend` 注入 `HOJ_RAG_URL=http://<RAG内网地址>:8097` 与相同只读密钥文件 `HOJ_RAG_SHARED_KEY_FILE=/run/hoj-rag/service.key` 即可完成对接。

### 2.2 方式二：同机 Compose 叠加编排

单机同时编排主站与 RAG 时，建议按如下目录布局放置代码、模型与测试点：

```text
/opt/hoj/
├── heqiuyu-oj/          # 主仓库（代码与 Compose 编排）
├── AlgoYu-RAG/          # 仅启用 RAG 源码构建时需要（使用预构建镜像时可省略）
├── models/              # 离线模型权重，始终以 :ro 只读挂载进容器，不打入镜像
│   ├── bge-m3/          # BAAI/bge-m3 PyTorch 权重与 tokenizer
│   ├── bge-m3-onnx/     # 全量 ONNX 模式需要；PyTorch 嵌入模式可为空目录占位
│   ├── mmarco-minilm/   # cross-encoder/mmarco-mMiniLMv2-L12-H384-v1（须含 README.md 等 7 个锁定文件）
│   ├── mmarco-onnx/     # 启用上下文投影（compose.rag-context.yaml）时必配，含 model_O2.onnx
│   └── whisper-small/   # 仅启用 compose.video.yaml 在线视频转写时需要
├── testcases/           # 题目测试点宿主机绑定目录（启动前必须先创建）
└── bundles/             # 冷启动发布包与数据备份归档
```

| 启用档位 | 需要追加的环境与 Compose 覆盖文件 | 必需模型目录 |
| --- | --- | --- |
| 仅 OJ | 无 | 无 |
| OJ + 基础稠密 RAG | `--env-file /etc/hoj/rag.env -f ./HOJ-master/compose.rag.yaml` | `bge-m3`（及 ONNX 模式下 `bge-m3-onnx`） |
| OJ + 重排与上下文投影（`r1`） | 再追加 `-f ./HOJ-master/compose.rag-rerank.yaml -f ./HOJ-master/compose.rag-context.yaml` | `bge-m3`、`mmarco-minilm`、`mmarco-onnx` |
| 在线视频转写（高内存） | 再追加 `-f ./HOJ-master/compose.video.yaml` | 额外需要 `whisper-small` |

从模板复制出 `/etc/hoj/rag.env`（参考 [HOJ-master/.env.rag.example](../.env.rag.example)），填写绝对路径并保持 `HOJ_RAG_MIN_SCORE=0.52`：

```bash
cp /opt/hoj/heqiuyu-oj/HOJ-master/.env.rag.example /etc/hoj/rag.env
chmod 600 /etc/hoj/rag.env
```

---

## 3. 方案 A：单机生产部署

单机模式下，`compose.cloud-single.yaml` 会启用 `hoj-judgeserver` 并经由 Docker 内网访问 `hoj-nacos:8848`、`hoj-mysql:3306` 与 `hoj-redis:6379`。宿主机上的 `3306`、`6379`、`8848` 与 `8080` 全部绑定在 `127.0.0.1`，公网只需放行 `80` 和 `443`。

### 3.1 准备目录与生成凭据

需要 Python 3.9+ 与 `bcrypt`（Ubuntu 上可安装 `python3-bcrypt` 或 `pip3 install bcrypt`）。

```bash
sudo mkdir -p /opt/hoj/testcases /opt/hoj/bundles
cd /opt/hoj/heqiuyu-oj
python3 HOJ-master/hoj-deploy/cloud-init.py /etc/hoj --single-host --cases /opt/hoj/testcases
```

脚本会在 `/etc/hoj/`（仓库外部，权限 `0700`）生成 `app.env`、`bootstrap.sql` 和 `initial-admin`。

### 3.2 校验并启动单机栈

仅 OJ 单机启动：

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

标准完整学习站（`BGE-M3` ONNX + `mMARCO` ONNX + 上下文投影 `r1`）：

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

### 3.3 境内 2C8G 轻量完整站实战配置

在境内 `2 核 8 GB` 云服务器上，推荐采用 **「`BGE-M3` PyTorch CPU 嵌入 + `mMARCO` ONNX 重排 + 上下文投影 `r1`」** 组合：省去 `2.11 GB` 的 `bge-m3-onnx` 文件传输，同时完整保留 `r1` 索引与重排精度。

#### 步骤 1：追加 Swap（确保总 Swap `>= 4 GB`）

```bash
sudo fallocate -l 4G /swapfile_hoj
sudo chmod 600 /swapfile_hoj
sudo mkswap /swapfile_hoj
sudo swapon /swapfile_hoj
grep -q '/swapfile_hoj' /etc/fstab || echo '/swapfile_hoj none swap sw 0 0' | sudo tee -a /etc/fstab
```

#### 步骤 2：断点续传拉取模型（避开 HF API 限流）

直接走 `hf-mirror.com` 的 `/resolve/` 文件直链，绕开共享出口 IP 容易触发 `429` 的 `/api/models/` 接口；其中 `mmarco-mMiniLMv2-L12-H384-v1` **必须固定到提交 `1427fd652930e4ba29e8149678df786c240d8825` 且包含 `README.md`**，以通过 `reranker.py` 的 7 文件 SHA-256 强校验：

```bash
sudo mkdir -p /opt/hoj/models/bge-m3/1_Pooling /opt/hoj/models/bge-m3-onnx /opt/hoj/models/mmarco-minilm /opt/hoj/models/mmarco-onnx

BGE="https://hf-mirror.com/BAAI/bge-m3/resolve/main"
for f in config.json config_sentence_transformers.json modules.json sentencepiece.bpe.model sentence_bert_config.json special_tokens_map.json tokenizer.json tokenizer_config.json 1_Pooling/config.json pytorch_model.bin; do
  curl -fSL --retry 5 --retry-delay 5 -C - -o "/opt/hoj/models/bge-m3/$f" "$BGE/$f"
done

MM="https://hf-mirror.com/cross-encoder/mmarco-mMiniLMv2-L12-H384-v1/resolve/1427fd652930e4ba29e8149678df786c240d8825"
for f in README.md config.json sentencepiece.bpe.model special_tokens_map.json tokenizer.json tokenizer_config.json model.safetensors; do
  curl -fSL --retry 5 --retry-delay 5 -C - -o "/opt/hoj/models/mmarco-minilm/$f" "$MM/$f"
done
```

将本地已导出的 `model_O2.onnx`（约 `449 MB`）上传至 `/opt/hoj/models/mmarco-onnx/model_O2.onnx`。

#### 步骤 3：配置 `/etc/hoj/rag.env` 与 `/opt/hoj/compose.cloud-2c8g.yaml`

在 `/etc/hoj/app.env` 中将并发判题数调为 `HOJ_JUDGE_TASKS='1'`。在 `/etc/hoj/rag.env` 中写入：

```env
HOJ_RAG_SOURCE_DIR=/opt/hoj/AlgoYu-RAG
HOJ_RAG_MODEL_DIR=/opt/hoj/models/bge-m3
HOJ_RAG_EMBED_ONNX_DIR=/opt/hoj/models/bge-m3-onnx
HOJ_RAG_RERANK_MODEL_DIR=/opt/hoj/models/mmarco-minilm
HOJ_RAG_RERANK_ONNX_DIR=/opt/hoj/models/mmarco-onnx
HOJ_RAG_EMBED_ENGINE=pytorch
HOJ_RAG_MIN_SCORE=0.52
```

新建 `/opt/hoj/compose.cloud-2c8g.yaml`（注意显式将 `HOJ_RAG_EMBED_GRAPH_PATH` 置空，若使用宿主机 Nginx 终止 HTTPS 请移除 `0.0.0.0:80:80`）：

```yaml
services:
  hoj-frontend:
    ports: !override
      - "0.0.0.0:80:80"
      - "127.0.0.1:8080:80"
  hoj-backend:
    environment:
      JAVA_TOOL_OPTIONS: "-Xms256m -Xmx768m"
  hoj-rag:
    environment:
      HOJ_RAG_EMBED_ENGINE: "pytorch"
      HOJ_RAG_EMBED_GRAPH_PATH: ""
      OMP_NUM_THREADS: "2"
      MKL_NUM_THREADS: "2"
```

#### 步骤 4：使用国内镜像参数串行构建并启动

仓库 Dockerfile 已内置可选构建参数（默认留空不影响境外环境）：`MAVEN_MIRROR_URL`、`NPM_REGISTRY`、`PIP_INDEX_URL` 与 `TORCH_INDEX_URL`。先只拉取外部基础镜像，再串行构建本地镜像，最后以 `--no-build` 启动：

```bash
export MAVEN_MIRROR_URL="https://maven.aliyun.com/repository/public"
export NPM_REGISTRY="https://registry.npmmirror.com"
export PIP_INDEX_URL="https://mirrors.aliyun.com/pypi/simple/"

cd /opt/hoj/heqiuyu-oj
COMPOSE="docker compose --project-name hoj-prod \
  --env-file /etc/hoj/app.env --env-file /etc/hoj/rag.env \
  -f ./HOJ-master/compose.yaml \
  -f ./HOJ-master/compose.cloud.yaml \
  -f ./HOJ-master/compose.cloud-single.yaml \
  -f ./HOJ-master/compose.rag.yaml \
  -f ./HOJ-master/compose.rag-rerank.yaml \
  -f ./HOJ-master/compose.rag-context.yaml \
  -f /opt/hoj/compose.cloud-2c8g.yaml"

$COMPOSE config --quiet
$COMPOSE pull hoj-mysql hoj-redis hoj-nacos
$COMPOSE build hoj-frontend
$COMPOSE build hoj-backend
$COMPOSE build hoj-rag-identity
$COMPOSE build hoj-judgeserver
$COMPOSE up -d --no-build
```

> 若服务器直连 GitHub 超时，可在开发机使用 `git archive --format=tar.gz -o heqiuyu-oj-head.tar.gz HEAD`（`AlgoYu-RAG` 同理）打包纯净源码上传解压，既绕开网络阻断，也杜绝把 `.env.rag.local` 等本地私密文件带上云。

---

## 4. 方案 B：双机隔离部署

双机模式下，业务机不运行特权判题沙箱；判题机在另一台独立私网主机运行 `compose.judge.yaml`。示例私网 IP 为业务机 `10.5.0.2`、判题机 `10.5.0.3`。

### 4.1 生成双机凭据与共享测试点

两台主机须挂载同一套可读写测试点目录 `/opt/hoj/testcases`（如 NFS 或云共享文件系统），避免直接使用含 `lost+found` 的文件系统根目录。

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

```bash
# 业务机（如需同时启用 RAG，同方案 A 追加 rag.env 与 RAG 覆盖文件）
cd /opt/hoj/heqiuyu-oj
docker compose --project-name hoj-prod \
  --env-file /etc/hoj/app.env \
  -f ./HOJ-master/compose.yaml \
  -f ./HOJ-master/compose.cloud.yaml \
  up -d --build

# 待业务机容器健康且 hoj-backend 完成启动后，在判题机执行
cd /opt/hoj/heqiuyu-oj
docker compose --project-name hoj-judge \
  --env-file /etc/hoj/judge.env \
  -f ./HOJ-master/compose.judge.yaml \
  up -d --build
```

---

## 5. 宿主机 HTTPS 反向代理

`hoj-frontend` 在云端覆盖下仅监听 `127.0.0.1:8080`。使用 Chrome 扩展 **HOJKit**（L2 比赛监考心跳、CF/VP 插件提交与题面采集）时，站点必须通过 `https://` 域名访问，裸 `http://公网IP` 会被 Chrome MV3 安全策略拦截。

参考模板见 [HOJ-master/hoj-deploy/nginx-host-https.conf.example](../hoj-deploy/nginx-host-https.conf.example)，关键配置项如下：

- 透传 `X-Real-IP`、`X-Forwarded-For` 与 `X-Forwarded-Proto`。
- `/api/ai/chat/stream` 与 `/api/admin/data-screen/ai-analyze/stream` 必须关闭代理缓冲（`proxy_buffering off`）。
- 放开 `client_max_body_size 512m` 与视频/PDF 上传路由超时。

---

## 6. 导入公测数据包

先执行 `--dry-run` 校验压缩包 SHA-256 与表清单，再正式导入。全量包 `hoj-public-beta-bundle-v4.tar.gz` 包含 28 篇讲义、45 道编程题、240 组测试点、3 场公开训练、44 道客观题、2 套题集/试卷、18 条集训队共享 TRD 与 Qdrant 双索引。

```bash
# 1) 校验包完整性（不修改任何容器）
python3 HOJ-master/scripts/import-knowledge-bundle.py \
  --bundle /opt/hoj/bundles/hoj-public-beta-bundle-v4.tar.gz \
  --mysql-container hoj-prod-hoj-mysql-1 \
  --rag-container hoj-prod-hoj-rag-1 \
  --backend-container hoj-prod-hoj-backend-1 \
  --skip-video-media \
  --dry-run

# 2) 输出 DRY_RUN_OK 后去掉 --dry-run 执行正式导入
python3 HOJ-master/scripts/import-knowledge-bundle.py \
  --bundle /opt/hoj/bundles/hoj-public-beta-bundle-v4.tar.gz \
  --mysql-container hoj-prod-hoj-mysql-1 \
  --rag-container hoj-prod-hoj-rag-1 \
  --backend-container hoj-prod-hoj-backend-1 \
  --skip-video-media
```

纯 OJ 部署（未启动 `hoj-rag`）时，将 `--skip-video-media` 替换为 `--skip-rag --skip-video-media`。

---

## 7. 部署后验收与初始化

1. 在服务器读取 `/etc/hoj/initial-admin` 获取随机初始密码，登录 `root` 后**立即修改密码**（勿将密码粘贴到工单或聊天记录）。
2. 进入「后台 → 系统配置」设置站点名称、`baseUrl`（改为正式 `https://域名`）与邮箱 SMTP（暂不配置邮箱时关闭注册邮箱验证码开关）。
3. 进入「后台 → 系统配置 → AI 模型池」填入 DeepSeek 或 OpenAI 兼容 API Key 与每日配额（发布包不包含本地密钥卷）。
4. 若启用了 `hoj-rag`，确认 `hoj-prod-hoj-rag-1` 为 `healthy`，并在后台核对 `/api/admin/knowledge/sync-status`。
5. 运行端到端冒烟验证脚本，确认输出 `E2E_SUMMARY: 13/13 passed`：

```bash
python3 HOJ-master/scripts/verify-hoj-e2e.py \
  --base-url http://127.0.0.1:8080 \
  --username root \
  --password "<管理员密码>"
```

---

## 8. 升级、备份与回滚

- **清理旧镜像**：更新镜像后执行 `docker image prune -f` 清理悬挂镜像，**严禁执行 `docker volume prune`**。
- **停机全量备份**：使用 `HOJ-master/hoj-deploy/volume-backup.py` 打包并校验持久化卷，详见 [HOJ-master/hoj-deploy/README.md](../hoj-deploy/README.md)。
- **回滚**：保留上一个发布包的 `hoj-public-beta-bundle-*.tar.gz` 与镜像 tag，回退时先 `docker compose stop`，切回旧镜像或恢复卷后再 `up -d --no-build`。

---

## 9. 常见问题与排障（FAQ）

### Q1：境内服务器直连 GitHub 超时，或者 `docker compose build` 极慢（几 KB/s）

- **原因**：境内网络直连 `github.com`、`repo.maven.apache.org`、`registry.npmjs.org` 与 `pypi.org` 易超时或限速。
- **解决**：
  - 源码通过本地 `git archive --format=tar.gz HEAD` 打纯净归档上传解压（不要带 `.env.rag.local` 等本地私密文件）。
  - 构建前导出国内镜像构建参数（见 3.3 步骤 4）：`MAVEN_MIRROR_URL`、`NPM_REGISTRY`、`PIP_INDEX_URL`。Dockerfile 在参数为空时保持原有默认源。

### Q2：`hf-mirror.com` 下载模型报 `429 Too Many Requests`

- **原因**：`huggingface_hub` 的 `snapshot_download` 会先调用 `/api/models/...`，云厂商共享出口 IP 容易触发 API 限流。
- **解决**：绕开 HF API，改用 `curl -fSL --retry 5 -C -` 直接拉取 `https://hf-mirror.com/<repo>/resolve/<rev>/<file>` 直链（支持断点续传，见 3.3 步骤 2）。

### Q3：`hoj-rag` 启动报错 `Reranker model file identity mismatch` 或 `Unexpected reranker model file`

- **原因**：`AlgoYu-RAG` 的 `reranker.py` 会对 `mmarco-minilm` 目录下固定 **7 个文件**（包括 `README.md`，版本锁定为 `1427fd652930e4ba29e8149678df786c240d8825`）校验精确字节数与 SHA-256；漏下 `README.md` 或混入多余文件都会拒绝启动。
- **解决**：按 3.3 步骤 2 的固定 revision URL 补齐全部 7 个文件，确保目录内没有额外缓存或临时文件。

### Q4：`hoj-rag` 报错 `HOJ_RAG_EMBED_GRAPH_PATH requires the onnx embedding engine` 或 `Context projection requires dense retrieval and the pinned ONNX reranker`

- **原因**：
  1. `compose.rag.yaml` 使用 `${HOJ_RAG_EMBED_GRAPH_PATH:-/models/bge-m3-onnx/model.onnx}`，即使在 `.env` 里留空仍会被回填默认路径；切到 `HOJ_RAG_EMBED_ENGINE=pytorch` 时会触发 `service.py` 冲突校验。
  2. 开启 `HOJ_RAG_CONTEXT_PROJECTION=1`（对应 `v4` 发布包里的 `r1` 索引）时，`service.py` 强制要求重排器使用锁定版 ONNX（`model_O2.onnx`），不支持 PyTorch 重排。
- **解决**：在覆盖文件 `compose.cloud-2c8g.yaml` 中显式设置 `HOJ_RAG_EMBED_GRAPH_PATH: ""`（YAML 空字符串不会被 `:-` 覆盖），并挂载 `/opt/hoj/models/mmarco-onnx/model_O2.onnx` 同时引入 `compose.rag-context.yaml`。若确实不想上传 `model_O2.onnx`，则不要引入 `compose.rag-context.yaml` 且显式关闭上下文投影（`HOJ_RAG_CONTEXT_PROJECTION: "0"`）。

### Q5：`docker compose pull --ignore-buildable` 报 `403 Forbidden`（拉取 `hoj-rag:local` / `hoj-backend:local`）

- **原因**：`hoj-planning-worker` 与 `hoj-rag` 仅通过 `image:` 引用同栈构建的本地镜像，Compose 仍可能把它们识别为待拉取镜像去镜像仓库请求。
- **解决**：不要执行全栈 `pull`，只显式拉取外部基础镜像（`$COMPOSE pull hoj-mysql hoj-redis hoj-nacos`），再串行 `build` 四个本地镜像，最后 `$COMPOSE up -d --no-build`。

### Q6：启动前端报 `80` 端口被占用（如已有 DOMjudge 或宿主机 Nginx）

- **排查**：运行 `sudo ss -tlnp | grep ':80 '` 或 `docker ps --format '{{.Names}} | {{.Ports}}'` 确认占用进程。
- **解决**：
  - 若是宿主机 Nginx 终止 HTTPS：去掉 `compose.cloud-2c8g.yaml` 中的 `0.0.0.0:80:80`，仅保留 `127.0.0.1:8080:80`，按第 5 节反代。
  - 若是既有容器（如 DOMjudge）需要暂时让位：在原目录执行 `docker compose stop`（**不要加 `-v`，保留数据卷**）；日后切回时先停 `hoj-prod` 再 `docker compose start`。

### Q7：`import-knowledge-bundle.py` 提示找不到容器或导入后检索异常

- **原因**：使用 `--project-name hoj-prod` 时，容器名为 `hoj-prod-hoj-mysql-1` / `hoj-prod-hoj-rag-1` / `hoj-prod-hoj-backend-1`，与默认项目名不同；导入后 `hoj-rag` 需完成重启并重新加载 Qdrant 双索引。
- **解决**：先用 `docker ps --format '{{.Names}}'` 确认实际名称，显式传入 `--mysql-container`、`--rag-container`、`--backend-container`；导入结束后等待 `hoj-rag` 状态回到 `healthy`，再执行 `verify-hoj-e2e.py` 验证 `rag_positive` 与 `rag_negative_reject`。
