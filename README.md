# CDUTETC · 成理工程在线测评与智能训练平台

<p align="left">
  <img src="./HOJ-master/hoj-vue/public/cdutetc.webp" width="96" alt="CDUTETC 校徽" />
</p>

[![Java](https://img.shields.io/badge/Java-8-informational)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-2.2.6.RELEASE-success)](https://spring.io/projects/spring-boot)
[![Spring Cloud Alibaba](https://img.shields.io/badge/Spring%20Cloud%20Alibaba-2.2.1.RELEASE-success)](https://spring.io/projects/spring-cloud-alibaba)
[![MySQL](https://img.shields.io/badge/MySQL-8.0-blue)](https://www.mysql.com/)
[![Redis](https://img.shields.io/badge/Redis-5.0.9-red)](https://redis.io/)
[![Nacos](https://img.shields.io/badge/Nacos-1.4.2-267DF7)](https://nacos.io/)
[![Vue](https://img.shields.io/badge/Vue-2.6-success)](https://v2.vuejs.org/)

面向 **成理工程算法学习与 XCPC 集训** 的在线测评、本地知识库检索（RAG）与智能训练平台，基于开源 [HOJ](https://github.com/HimitZH/HOJ) 深度定制演进。当前仓库：[heqiuyu209/heqiuyu-oj](https://github.com/heqiuyu209/heqiuyu-oj)。

> 相关指南：[部署与热更新指南](./HOJ-master/hoj-deploy/README.md) · [前端说明](./HOJ-master/hoj-vue/README.md) · [数据库与迁移说明](./HOJ-master/sqlAndsetting/README.md)

---

## 一、核心能力总览

### 1. 在线测评、客观题与赛训体系
- **多语言与全题型测评**：支持 `C / C++ (11/17/20, O2) / Java / Python3 / Go / Rust / JS / PHP / Ruby / C#` 等 20 种运行环境；支持普通测评、SPJ（testlib）、交互题、子任务分组、文件 IO 与在线自测。
- **客观题与混合组卷**：支持单选、多选、判断与程序/结果填空客观题独立练习及比赛混合组卷。
- **站内 Rating 与题目难度定级**：支持计分赛 Rating 结算与榜单展示，并按提交表现与题目样本校准题目 Rating。
- **远程判题与策略收口**：支持 Codeforces / GYM / AtCoder / NowCoder 等远程题库同步与多端账号关联；比赛和训练支持按 `ALLOW_SYNC`、`ALLOW_PLUGIN_SUBMIT`、`ALLOW_PERSONAL_COOKIE`、`ALLOW_PUBLIC_POOL` 细粒度控制提交方式（全站公共池默认关闭），并修复可信代理 `X-Real-IP` / IPv6 归属地获取。

### 2. 本地知识库、异步管线与 RAG 检索
- **多格式异步入库**：支持 Markdown、TXT、PDF 原件（含扫描件逐页 OCR）及本地 MP4/WebM 视频或 **B 站 / 直链视频在线抓取**（后台异步 `DOWNLOAD → PROBE → TRANSCRIBE`，本地只读 `faster-whisper-small` 识别）。
- **确定性文本清洗与共享审查闸门**：
  - 提取/转写后自动保留代码块（```` ``` ```` / `` ` ``）与 LaTeX 公式（`$...$` / `$$...$$`），清除零宽字符、孤立页码、PDF 中文断行与多余空行。
  - 所有资料可先进入 **全管理员共享的「待审查队列」**，对照 PDF/视频原件一键清洗并人工复核后，再显式触发向量化入库与版本发布。
- **本地离线 CPU 检索**：通过只读 `bge-m3` 与 `mMARCO MiniLM (ONNX)` 重排在本地 `hoj-rag` 容器完成切片、上下文增强与检索，严格由 HOJ 服务端二次校验发布版本与访问权限。
- **可配置学习路线**：后台支持可视化维护「阶段 / 小节 / Markdown 讲义 / 关联题号 / 知识库资料引用」，并兼容保留学生历史学习进度。

### 3. AI 助教、学习记忆与出题助手
- **公共模型池与个人 Key 分级**：管理员可在「系统配置 → AI 模型池」维护团队公共 OpenAI 兼容模型（AES-GCM 加密存储、上游 `/models` 拉取与每日配额）；队员也可配置个人 Key（优先使用且不占公共额度）；比赛期间服务端强制禁用 AI 辅助。
- **学习画像与提交轨迹助教**：
  - 结合 `learning_claim` 错因记忆库与 C/C++ 代码习惯检测（未解决记忆随重判翻盘联动更新），在助教对话中提供针对性反问与讲义引用引导。
  - 自动提取同用户同题近期判题演变与精简行级 Diff 注入助教上下文。
- **出题人 AI Agent & 同学互助提问**：支持后台辅助起草题面与数据方案；首页集成讨论区「求助」分类的互助问答与最佳回答采纳。

### 4. 比赛监考、学级数据大屏与关注动态
- **比赛监考体系**：支持前台 L1 页面行为取证、配合 **HOJKit** 浏览器插件的 L2 心跳提交门禁，以及后台实时监考大屏与风险评分。
- **嵌入式数据大屏与学级对比**：统计全站及分年级（支持学号自动识别入学年份）的活跃率、人均 AC 趋势、能力雷达、黑马榜、掉队预警与算法方向王者榜。
- **用户关注与全站双语**：支持关注队员并查看公开题活跃动态；前台与管理后台全面对齐 CDUTETC 青黛浅/深色主题，并完整支持 `简体中文 / English` 一键切换。

---

## 二、仓库结构

```text
HOJ-master/                     # Git 根目录
├── README.md                   # 仓库总览（本文件）
└── HOJ-master/                 # 主应用目录
    ├── compose.yaml            # 核心基础 Compose（MySQL / Redis / Nacos / Backend / Judge / Frontend / Worker）
    ├── compose.dev.yaml        # 本地开发热更新覆盖配置
    ├── compose.rag.yaml        # 本地 RAG 服务覆盖（BGE-M3 + Qdrant）
    ├── compose.video.yaml      # 本地视频转写覆盖（faster-whisper-small）
    ├── compose.rag-rerank.yaml # 离线重排模型覆盖（mMARCO MiniLM）
    ├── compose.rag-context.yaml# 上下文投影与 ONNX 加速覆盖
    ├── hoj-springboot/         # Java 8 Maven 多模块后端（api / DataBackup / JudgeServer）
    ├── hoj-vue/                # Vue 2 + Element UI 前台与后台前端
    ├── hoj-scrollBoard/        # 比赛滚榜服务
    ├── hoj-deploy/             # Dockerfile、Nginx 反向代理与 dev.ps1 / update.ps1 脚本
    └── sqlAndsetting/          # 全量建库与幂等增量 SQL 迁移、fresh-init 校验脚本
```

---

## 三、本地开发与构建命令

### 1. 本地 Docker 开发栈（含热更新与按需启停）

在 Git 根目录 `d:\IDEA\HOJ-master` 下使用运维脚本：

```powershell
# 启动已有环境（自动保留已启用的 RAG / 视频 / 重排覆盖）
.\HOJ-master\hoj-deploy\dev.ps1 up

# 查看服务状态 / 跟踪前端开发日志
.\HOJ-master\hoj-deploy\dev.ps1 status
.\HOJ-master\hoj-deploy\dev.ps1 logs

# 停止整套服务（保留容器与持久化数据卷，切勿使用 down -v）
.\HOJ-master\hoj-deploy\dev.ps1 stop
```

如需手动以完整覆盖启动 RAG 与视频能力：

```powershell
docker compose -p hoj-master --env-file .\HOJ-master\.env.rag.local `
  -f .\HOJ-master\compose.yaml -f .\HOJ-master\compose.dev.yaml `
  -f .\HOJ-master\compose.rag.yaml -f .\HOJ-master\compose.video.yaml `
  -f .\HOJ-master\compose.rag-rerank.yaml -f .\HOJ-master\compose.rag-context.yaml up -d
```

开发模式默认访问入口：
- **OJ 前台 & 后台**：`http://localhost:8080/home`
- **后端 API 端口**：`http://127.0.0.1:6688`

### 2. 后端 Java 8 镜像重建与前端构建

```powershell
# 校验 Compose 配置
docker compose -f .\HOJ-master\compose.yaml config --quiet

# 重建 Java 8 生产后端镜像并热替换运行容器（校验 Lombok 1.16.10 与 Java 8 兼容性）
docker compose -p hoj-master --env-file .\HOJ-master\.env.rag.local `
  -f .\HOJ-master\compose.yaml -f .\HOJ-master\compose.dev.yaml `
  -f .\HOJ-master\compose.rag.yaml -f .\HOJ-master\compose.video.yaml `
  -f .\HOJ-master\compose.rag-rerank.yaml -f .\HOJ-master\compose.rag-context.yaml up -d --build --no-deps hoj-backend hoj-planning-worker

# 前端生产构建（Node 22 需启用 legacy OpenSSL provider）
Set-Location .\HOJ-master\hoj-vue
npm ci
$env:NODE_OPTIONS='--openssl-legacy-provider'
npm run build
```

### 3. SQL 迁移与全新初始化验证

所有增量库表变更统一维护在 `HOJ-master/sqlAndsetting/`（含 `USE hoj;` 与幂等检查），并挂载到 `compose.yaml` 的 `/docker-entrypoint-initdb.d/`。可使用独立无网络一次性 MySQL 容器校验全新初始化幂等性：

```powershell
python .\HOJ-master\sqlAndsetting\verify-fresh-init.py --output .\fresh-init-report
```

---

## 四、云服务器部署与「本地预处理」迁移指南

当云服务器 CPU / 内存资源有限时，**推荐在本地高配机器完成全部 PDF OCR、视频转写与向量化入库后，再整体迁移上云**：

1. **云端负载差异**：批量 PDF OCR、`faster-whisper-small` 语音转写与整书 `bge-m3` 向量化计算密集；预先在本地入库后，线上只需处理单次用户提问向量检索，压力大幅降低。
2. **迁移携带的 5 份持久化数据**：
   - **MySQL `hoj` 库导出**：包含题目、测试点元信息、用户与知识库文档/PDF 原件及发布版本状态。
   - **`hoj-local-testcases` 与 `hoj-local-files` 卷**：题目测试数据与轮播图等静态资源。
   - **`hoj-local-rag-data` 卷**：本地已构建完成的 Qdrant 向量索引与 `state.sqlite3` / `context-r1.sqlite3`（上云即用，无需重新索引）。
   - **`hoj-local-knowledge-media` 卷**：已抓取或上传的课程视频原件（如线上需提供原视频回看）。
   - **`hoj-local-ai-secrets` 与 `hoj-local-remote-secrets` 卷**：AES-GCM 主密钥卷；若迁移的 MySQL 中包含已加密的 AI 模型 Key 或个人远程判题凭据，需同步迁移以正常解密。
3. **内存建议**：线上启用 `hoj-rag`（加载约 2.27 GB `bge-m3` 权重）+ MySQL + Redis + Nacos + SpringBoot + JudgeServer 建议服务器内存 **≥ 8 GB**；低配机型若仅启用 OJ 测评与客观题，可暂不挂载 RAG 覆盖配置或将 `hoj-rag` 部署到独立计算节点。

更多生产 Nginx、HTTPS 与多节点说明见 [HOJ-master/hoj-deploy/README.md](./HOJ-master/hoj-deploy/README.md) 与 [HOJ-master/sqlAndsetting/README.md](./HOJ-master/sqlAndsetting/README.md)。

---

## 五、致谢

本项目底层评测内核与基础工程脚手架源自 [HimitZH/HOJ](https://github.com/HimitZH/HOJ)，特此致谢上游开源作者及社区贡献者。
