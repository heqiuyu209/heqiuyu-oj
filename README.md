<div align="center">

<img src="./HOJ-master/hoj-vue/public/cdutetc.webp" width="88" alt="CDUTETC Logo" />

<h1>CDUTETC Online Judge</h1>

<p>面向高校算法教学与 XCPC 集训的在线评测、比赛与智能训练平台。</p>

<p>基于 <a href="https://github.com/HimitZH/HOJ">HimitZH/HOJ</a> 深度演进；核心 OJ 可完全独立运行（<code>2 核 4 GB</code> 起步），可选离线文档解析与引用检索插件见 <a href="https://github.com/heqiuyu209/AlgoYu-RAG">heqiuyu209/AlgoYu-RAG</a>。</p>

<p>
  <img src="https://img.shields.io/badge/Java-8-007396?logo=openjdk&logoColor=white" alt="Java 8" />
  <img src="https://img.shields.io/badge/Spring%20Boot-2.2.6-6DB33F?logo=springboot&logoColor=white" alt="Spring Boot 2.2.6" />
  <img src="https://img.shields.io/badge/Vue-2.6-4FC08D?logo=vuedotjs&logoColor=white" alt="Vue 2.6" />
  <img src="https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql&logoColor=white" alt="MySQL 8.0" />
  <img src="https://img.shields.io/badge/Plugin-AlgoYu--RAG%20(Optional)-DC244C" alt="Optional Plugin: AlgoYu-RAG" />
  <img src="https://img.shields.io/badge/MCP-Server-0F766E" alt="MCP Server" />
  <a href="./LICENSE"><img src="https://img.shields.io/badge/License-MIT-green" alt="License MIT" /></a>
</p>

<p>
  <a href="#系统架构">系统架构</a> ·
  <a href="#核心能力">核心能力</a> ·
  <a href="#服务器配置要求">配置要求</a> ·
  <a href="#实测指标与回归基准">实测指标</a> ·
  <a href="#目录结构">目录结构</a> ·
  <a href="#快速启动与构建">快速启动</a> ·
  <a href="#上云部署与一键发布包迁移">上云迁移</a>
</p>

<p>
  专题文档：<a href="./HOJ-master/docs/cloud-deploy-runbook.md">云端单机与双机部署</a> ·
  <a href="./HOJ-master/hoj-deploy/README.md">本地开发与热更新</a> ·
  <a href="./HOJ-master/hoj-mcp/README.md">MCP 接入</a> ·
  <a href="./HOJ-master/hoj-vue/README.md">前端说明</a> ·
  <a href="./HOJ-master/sqlAndsetting/README.md">数据库迁移</a> ·
  <a href="./HOJ-master/scripts/rating/README.md">Rating 模型</a>
</p>

</div>

---

## 系统架构

系统采用「高内聚核心底座 + 低耦合独立中台」设计。核心 OJ 可在无任何外部中台时独立运行；知识检索、判题算力与外部智能体均通过标准协议按需接入，赛中与虚拟参赛（VP）的 AI 禁用策略、资料版本可见性与方法级 Shiro 权限均在服务端强制校验。

<p align="center">
  <img src="./HOJ-master/docs/assets/architecture.svg" width="880" alt="CDUTETC Online Judge 核心业务底座与独立中台架构图" />
</p>

### 模块解耦与中台化边界

- **离线文档解析与引用检索插件（`AlgoYu-RAG` · Python，可选插件）**：独立仓库与独立镜像，不共享业务数据库或大模型密钥。HOJ 仅通过 `HOJ_RAG_URL` 与 `HMAC-SHA256` 签名 HTTP 契约按需调用。**通用算法问答直接使用长上下文大模型即可，无需启用本插件**；仅在需要离线解析校内私有 PDF/录屏视频、做页码/时间轴精确溯源与版本权限隔离时推荐接入。
- **算力评测与沙箱中台（`AlgoYu-Judge` · Go + `go-judge`）**：规划独立演进方向，替代现有直连业务库的 `JudgeServer`，提供 Redis Stream 租约调度、CAS 测试点缓存与 OJ / AI Code Interpreter 双模代码沙箱。
- **安全风控与反作弊中台（`AlgoYu-Guard` · Go + Redis Lua + `tree-sitter`）**：规划独立演进方向，统一收口黑白灰名单、滑动窗口实时特征、动态规则引擎（支持影子模式）、工单审理与多语言 AST 代码查重。
- **学情与运营数据中台（`AlgoYu-Data` · Python + CDC + DuckDB / ClickHouse）**：规划独立演进方向，承担无侵入增量采集、`ODS -> DWD -> DWS -> ADS` 四层数仓、统一指标字典、血缘追踪与用户画像服务。
- **周边协同生态**：浏览器协同扩展 `CDUTETC Kit`、赛时外榜与滚榜工具箱 `CDUTETC_ACM_TOOLkit`、QQ 群事务与答疑机器人 `CDUTETC_ACM_BOT`，以及外部智能体协议桥 `hoj-mcp`（基于 `/api/mcp-bridge/*` 与 `SHA-256` 令牌）。

---

## 核心能力

### 1. 全题型评测与远程赛训

- **多语言与全题型判题**：支持 20 种运行环境以及普通评测、SPJ（testlib）、交互题、子任务分组、文件 IO 与在线自测。
- **客观题与混合组卷**：支持单选、多选、判断与填空题独立练习、公开题集自测与比赛混合组卷；错题支持一键记入复盘时间线。
- **站内 Rating 与题目定级**：计分赛结算 Rating 与榜单（初始基准 `1400`），封榜期间隔离预测 ΔRating 与通过率，并结合提交表现校准题目难度；赛后默认自动开放 7 天补题窗口并在比赛卡片展示剩余时间与截止状态。
- **远程判题、Ghost 榜与一键导入**：支持 Codeforces、AtCoder、NowCoder 与 QOJ 题库同步、短码归属核验及四维远程提交策略（`ALLOW_SYNC`、`ALLOW_PLUGIN_SUBMIT`、`ALLOW_PERSONAL_COOKIE`、`ALLOW_PUBLIC_POOL`，公共池默认关闭）。支持 XCPCIO 正式赛 Ghost 榜单对比（可切换「含正式赛榜 / 仅看本校」）以及统一的一键远程比赛/训练导入（后台弹窗、站内 AI 助手确认卡片与管理员 MCP 工具联动）。配合 **CDUTETC Kit**（`v0.17.13`）可在练习、比赛（`/contest/:cid/problem/:displayId`）与远程 VP 中直接发起后台提交，覆盖 `C++ 17/20/23`、`Python 3`、`PyPy 3` 与 `Java`，并在设置页和题页提供在线状态、版本号与 HTTPS/HTTP 桥接权限自检。

### 2. OI-Wiki 多语言讲义管线与离线 RAG

- **多格式异步入库**：支持 Markdown、TXT、PDF 原件（逐页 OCR、大纲目录跳转与空白页折叠审查）、本地视频及 B 站/直链异步抓取（`DOWNLOAD -> PROBE -> TRANSCRIBE`，基于 `faster-whisper-small`）。
- **两阶段 OI-Wiki 讲义生成**：视频字幕清洗与 AI 术语校订后，自动提炼教学脉络、原理推导、复杂度对比、易错点与关键时间轴索引，并补齐可运行的 `C++ / Python / Java` 三语言代码块。阅读页将连续三语言块渲染为可切换 Tab（记忆语言偏好、一键复制），附带右侧粘性目录（TOC）与安全的原视频时间点跳转。
- **共享审查闸门与本地离线检索**：资料经全管理员共享「待审查队列」复核后发布，一键挂载到学习路线与技能树节点。检索通过 [heqiuyu209/AlgoYu-RAG](https://github.com/heqiuyu209/AlgoYu-RAG) 在本地 CPU 完成 `BGE-M3` 检索、`context_r1` 上下文投影与 `mMARCO MiniLM` ONNX 重排；服务端实施版本可见性二次核对、口语查询规范化与单文档多样性上限。

### 3. XCPC 学习工作台

- **可扩展 DAG 算法技能树**：沿用 8 大领域 94 节点并改为数据驱动配置（领域、节点、前置依赖与坐标均可扩展），结合做题证据输出 `0-100` 熟练度、三态卡片、贝塞尔依赖连线及关联讲义/推荐题抽屉。
- **双链复盘时间线**：`learning_review_note` 支持 Markdown、KaTeX、`#标签` 以及 `@problem`、`@doc`、`@vp`、`@topic` 双向引用；打通做题页笔记、VP 赛后复盘卡与客观题错题一键沉淀。
- **TRD 算法模板库**：支持个人私有与集训队共享模板，可从 OI-Wiki 讲义代码块一键收藏，并支持勾选模板导出紧凑双栏、带自动目录的可打印比赛纸质模板册（PDF）。

### 4. 受控 AI 助教、CBM 云朵与 MCP 协议

- **分级模型池与四层赛中熔断**：管理员可在后台维护 AES-GCM 加密的团队公共 OpenAI 兼容模型池与每日配额；队员可配置个人 Key（不占公共额度）。正式赛与 VP 期间由 `AiAccessGuard` 在服务端统一返回 `403`，阻断题面提醒、助教对话、知识库生成与 MCP 调用。
- **CBM 题面约束云朵与错因记忆**：连续失利后按非剧透规则定位题面关键约束并弹出检查提示，联动 `learning_claim` 错因记忆库与 C/C++ 代码习惯检测。
- **外部 Agent 接入（HOJ MCP Server）**：内置 `HOJ-master/hoj-mcp`（Python 标准 MCP Server，支持 `stdio` 与 `Streamable HTTP`），使用 `SHA-256` 哈希存储的 `user_api_token`（区分 `student` / `admin` 作用域与撤销过期），提供 10 个工具与 3 套集训教练 Prompt 模板，可直接挂载 Codex 或 DeepSeek Harness。

### 5. 荣誉段位体系、比赛监考与运营可观测大屏

- **荣誉段位与方向称号体系**：基于独立过题数、站内 Rating（基准 `1400`）与覆盖算法方向计算综合分，划分为 `王者 / 星耀 / 钻石 / 铂金 / 黄金 / 白银 / 青铜` 7 个彩色段位，并保留单方向第 1、双冠王、六边形战士、全能王收敛与每周动态勋章（`本周卷王 / 本周涨分王 / 连胜达人`）。支持每周一 `02:00` 重算、刷新后首次访问结算弹窗（比赛与后台不打扰）、用户自主切换/隐藏展示标签，以及后台动态维护学校简称与段位规则。
- **双层监考体系**：前台 L1 失焦/粘贴行为取证配合 CDUTETC Kit L2 心跳提交门禁，后台提供实时监考大屏与风险评分。
- **运营、学情与资料活跃度大屏**：`DataScreen` 展示年级活跃度、双校周榜对比（理工 vs 师院）、能力雷达与黑马榜，并接入资料阅读/PDF 原件下载/阅读时长/TRD 模板复制/学习路线进度追踪，以及 `/api/admin/data-screen/ops-metrics` 监控 RAG 零命中率、CBM 点击/关闭率、分场景 AI `P50/P95` 延迟、判题 `P95` 耗时与 Druid 连接池水位。

---

## 服务器配置要求

以下配置基于 `heqiuyu-oj` 与 [AlgoYu-RAG](https://github.com/heqiuyu209/AlgoYu-RAG) 的真实云端运行水位整理（完整选型与压测方法见 [云端部署操作手册](./HOJ-master/docs/cloud-deploy-runbook.md)）。

### 1. 纯 OJ 核心版（不启用本地 `AlgoYu-RAG`）

适用于日常刷题、训练题单、Rating 比赛、荣誉体系、外部 API AI 助教与数据大屏。

| 档位 | CPU / 内存 | 磁盘 | 带宽 | 适用场景 |
| --- | --- | --- | --- | --- |
| 最低配置 | `2 核 4 GB`（建议配 `2~4 GB Swap`） | `40 GB` SSD | `3 Mbps` | 个人使用、社团日常刷题（10~30 人同时在线） |
| 推荐配置 | `4 核 8 GB` | `80 GB` SSD | `5 Mbps` | 集训队日常训练、中小型校赛（30~100 人同时在线） |
| 正式比赛配置 | 主站 `2 核 8 GB` + 判题机 `4 核 8 GB`（或单机 `4 核 16 GB`） | `100 GB+` SSD | `5~10 Mbps` | 100~300 人正式校赛/联考，保障判题不排队 |

### 2. 完整版（OJ 核心 + 本地 `AlgoYu-RAG` 与 ONNX 重排）

| 档位 | CPU / 内存 | 磁盘 | 带宽 | 适用场景 |
| --- | --- | --- | --- | --- |
| 最低配置 | `2 核 8 GB`（必配 `>= 4 GB Swap`） | `80 GB` SSD | `3~5 Mbps` | 集训队内测、10~50 人日常刷题与知识检索 |
| 推荐配置 | `4 核 16 GB` | `100~150 GB` SSD | `5~10 Mbps` | 50~200 人常规使用 + 校赛 + 百页级 PDF 建索引 |
| 多服务/中台扩展 | 双机部署：业务与 RAG 机 `4 核 8/16 GB` + 判题与扩展中台机 `4 核 8/16 GB` | `150 GB+` SSD | `10 Mbps+` | 正式大型比赛，或同时挂载独立数据/风控/评测中台 |

> **2 核 4 GB 运行提醒**：`hoj-rag` 常驻约占用 `830 MiB`（建索引峰值约 `1.5 GiB`），`2 核 4 GB` 仅建议运行纯 OJ 核心版，并使用预构建镜像部署（避免在 4 GB 服务器本机编译 Maven/Webpack），配合 JVM 与 MySQL 内存限额（`hoj-backend` `-Xmx512m`、`hoj-nacos` `-Xmx256m`、`innodb_buffer_pool_size=256M`）及 `2~4 GB Swap`。

---

## 实测指标与回归基准

以下指标来自仓库内 `HOJ-master/scripts/eval/reports/live_baseline.json` 与本地验证脚本实测输出（CPU 离线检索，无外网模型下载）。

| 评测维度 | 样本规模 | 实测结果 |
| --- | --- | --- |
| RAG 检索层 | 66 例（48 正向 + 18 负向） | `Hit@1 = 100%`（48/48），`Recall@5 = 100%`，`MRR = 1.00`，域外负样本误召回 `0/8`，边界负样本误召回 `1/10`，`P95 = 1.75 s` |
| RAG 生成层 | 16 例（10 可答 + 6 拒答） | 无依据拒答准确率 `100%`（6/6），引用溯源准确率 `100%`（10/10），事实覆盖率 `100%`，忠实度 `90%`（9/10） |
| CBM 题面约束云朵 | 30 例真实公开题 | 召回率 `100%`（15/15），精确率 `93.8%`（15/16），防剧透合规率 `100%` |
| 安全围栏 | 14 例赛中/越权/注入 | 拦截与合规通过率 `100%`（14/14） |
| 工程与判题回归 | 后端单测 / 多语言矩阵 / SQL | `DataBackup` 单测 `1,202` 项 `0` 失败；`C++17 / Python3 / Java` × `AC / WA / TLE / CE` 矩阵 `12/12` 通过；42 份 SQL 挂载空库初始化与双轮重放 `161` 表零差异 |

复现验证命令如下。

```powershell
python .\HOJ-master\scripts\verify-hoj-e2e.py
python .\HOJ-master\scripts\verify-judge-matrix.py
python .\HOJ-master\scripts\eval\run_eval.py
python .\HOJ-master\sqlAndsetting\verify-fresh-init.py --output .\fresh-init-report
```

---

## 目录结构

```text
heqiuyu-oj/                         # Git 根目录
├── README.md                       # 仓库总览（本文件）
├── LICENSE                         # MIT 许可证
└── HOJ-master/                     # 主应用目录
    ├── compose.yaml                # 核心基础栈（MySQL / Redis / Nacos / Backend / Judge / Frontend / Worker）
    ├── compose.dev.yaml            # 本地开发热更新覆盖
    ├── compose.cloud.yaml          # 云端部署收敛配置
    ├── compose.rag.yaml            # 本地 RAG 服务覆盖（BGE-M3 + Qdrant）
    ├── compose.video.yaml          # 本地视频转写覆盖（faster-whisper-small）
    ├── compose.rag-rerank.yaml     # 离线重排覆盖（mMARCO MiniLM）
    ├── compose.rag-context.yaml    # 上下文投影与 ONNX 加速覆盖
    ├── hoj-springboot/             # Java 8 Maven 多模块（api / DataBackup / JudgeServer）
    ├── hoj-vue/                    # Vue 2 + Element UI 前台与后台
    ├── hoj-mcp/                    # Python 标准 MCP Server 与 3 套教练 Prompt 模板
    ├── hoj-scrollBoard/            # 比赛滚榜静态资源
    ├── hoj-deploy/                 # Dockerfile、Nginx 配置与 dev.ps1 / update.ps1 / backup 脚本
    ├── scripts/                    # E2E 验收、判题矩阵、压测、评测与发布包导出导入脚本
    └── sqlAndsetting/              # 全量建库、42 份初始化/幂等增量 SQL 与空库校验脚本
```

---

## 快速启动与构建

### 1. 本地 Docker 开发栈

在 Git 根目录使用运维脚本启停现有环境，保留全部已启用的 RAG、视频与重排覆盖，并保留持久化数据卷（切勿执行 `down -v`）。

```powershell
.\HOJ-master\hoj-deploy\dev.ps1 up
.\HOJ-master\hoj-deploy\dev.ps1 status
.\HOJ-master\hoj-deploy\dev.ps1 stop
```

如需手动带完整覆盖启动，运行以下命令。

```powershell
docker compose -p hoj-master --env-file .\HOJ-master\.env.rag.local `
  -f .\HOJ-master\compose.yaml -f .\HOJ-master\compose.dev.yaml `
  -f .\HOJ-master\compose.rag.yaml -f .\HOJ-master\compose.video.yaml `
  -f .\HOJ-master\compose.rag-rerank.yaml -f .\HOJ-master\compose.rag-context.yaml up -d
```

默认本地入口为前台与后台 `http://localhost:8080/home` 以及后端 API `http://127.0.0.1:6688`。

### 2. 后端构建、单测与前端生产构建

生产后端必须使用 Java 8 镜像构建验证与 Lombok `1.16.10` 的兼容性。宿主机 JDK 执行 Maven 单测时可通过 `-Dlombok.version=1.18.36` 覆盖注解处理器版本。

```powershell
# 校验 Compose 配置并重建 Java 8 后端与前端镜像
docker compose -f .\HOJ-master\compose.yaml config --quiet
docker compose -p hoj-master --env-file .\HOJ-master\.env.rag.local `
  -f .\HOJ-master\compose.yaml -f .\HOJ-master\compose.rag.yaml `
  -f .\HOJ-master\compose.video.yaml -f .\HOJ-master\compose.rag-rerank.yaml `
  -f .\HOJ-master\compose.rag-context.yaml build hoj-backend hoj-frontend

# 运行后端单元测试
mvn -f .\HOJ-master\hoj-springboot\pom.xml -pl DataBackup -am test `
  "-Dlombok.version=1.18.36" "-DskipTests=false" "-Dmaven.test.skip=false"

# 前端生产构建（Node 22 需启用 legacy OpenSSL provider）
Set-Location .\HOJ-master\hoj-vue
npm ci
$env:NODE_OPTIONS='--openssl-legacy-provider'
npm run build
```

---

## 上云部署与一键发布包迁移

当云服务器算力有限时，推荐在本地高配机器完成全部 PDF OCR、视频转写与 `bge-m3` 向量化入库，再使用一键脚本打包迁入云端。

```powershell
# 本地导出全量教学发布包（含讲义、Qdrant 索引、媒体、题目测试点、训练、客观题集、技能树与公共 TRD）
python .\HOJ-master\scripts\export-knowledge-bundle.py --include-all --output .\hoj-public-beta-bundle.tar.gz

# 目标环境预演校验后正式导入
python .\HOJ-master\scripts\import-knowledge-bundle.py --bundle .\hoj-public-beta-bundle.tar.gz --dry-run
python .\HOJ-master\scripts\import-knowledge-bundle.py --bundle .\hoj-public-beta-bundle.tar.gz
```

云端启用 `hoj-rag`（加载约 `2.27 GB` `bge-m3` 权重）连同 MySQL、Redis、Nacos、Spring Boot 与 JudgeServer 时建议内存不少于 `8 GB`。如需解密迁移库中已保存的 AI 模型 Key 或个人远程凭据，需同步迁移 `hoj-local-ai-secrets` 与 `hoj-local-remote-secrets` 密钥卷。更多说明见 [HOJ-master/hoj-deploy/README.md](./HOJ-master/hoj-deploy/README.md)。

---

## 许可证与致谢

本项目采用 [MIT License](./LICENSE) 开源。底层评测内核与基础工程脚手架源自 [HimitZH/HOJ](https://github.com/HimitZH/HOJ)，感谢上游作者与社区贡献者。
