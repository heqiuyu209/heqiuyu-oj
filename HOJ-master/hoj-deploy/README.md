# 本地 OJ 开发环境

目标：在真实的本地 HOJ 数据和接口上修改 UI，保存前端代码即可看到变化。入口为 **http://localhost:8080/home**。

开发入口使用 `compose.yaml` + `compose.dev.yaml`，并从已有本地容器识别、保留已启用的 RAG / 视频 / 重排 / 上下文覆盖文件（`compose.learning-replay.yaml` 仅在显式传入 `-AllowLearningReplay` 时加载，`update.ps1` 会传递而 `dev.ps1` 默认不加载）。原 `compose.yaml` 仍负责生产镜像构建。开发配置启用前端热更新，并让题目助教连接宿主机上的意图模型。

云上办赛或开放题目助教时，见 [云服务器部署方案](#云服务器部署方案)。

采集、校对和批量入库 Codeforces 题面，见 [CPOS 题面导入教程](#cpos-批量导入-codeforces-题面)。

## 启动、查看与停止

先启动 Docker Desktop（Linux containers），在 Git 根目录 `D:\IDEA\HOJ-master` 执行：

```powershell
# 启动现有 OJ 配置（已启用 RAG 时一并保留），等待前端与网站接口就绪
.\HOJ-master\hoj-deploy\dev.ps1 up

# 仅启动已有容器（不重建容器配置，保留现有容器 ID/镜像）
.\HOJ-master\hoj-deploy\dev.ps1 start

# 查看状态 / 查看前端日志（Ctrl+C 退出日志查看，不停止服务）
.\HOJ-master\hoj-deploy\dev.ps1 status
.\HOJ-master\hoj-deploy\dev.ps1 logs

# 停止核心服务（hoj-mysql/redis/nacos/rag/backend/judgeserver/frontend），保留容器与数据卷（不含 hoj-planning-worker）
.\HOJ-master\hoj-deploy\dev.ps1 stop
```

如果 PowerShell 阻止执行本地脚本，可以只对此次命令使用：

```powershell
powershell -ExecutionPolicy Bypass -File .\HOJ-master\hoj-deploy\dev.ps1 up
```

需要 Docker Compose 2.24.4 以上；本机已核对为 2.40.3。脚本固定项目名 `hoj-master`，复用已有 `hoj-master_hoj-local-mysql-data-v2` 等卷。它使用 `--no-build`，不会悄悄重建 Java 镜像。前提是现有 `hoj-backend:local`、`hoj-judgeserver:local` 镜像和已初始化的数据库/Nacos 仍在；这份开发配置不是空电脑的数据库初始化流程。

第一次启动需要下载 Node 22 镜像、安装锁文件中的 Linux 依赖并编译前端。以后复用两个独立 Docker 卷：前端 `node_modules` 和 npm 缓存，不会把 Windows 的依赖目录拿进 Linux 使用。停止时不要使用 `down -v`，它会删除数据卷。

## 哪些修改能自动显示

| 修改内容 | 操作与效果 |
| --- | --- |
| `hoj-vue/src/` 内的 Vue、CSS、JS 和引用的图片 | 保存后自动重新编译，支持的模块直接热替换；某些模块会触发浏览器刷新。无需构建 Docker 镜像 |
| `hoj-vue/public/` 静态文件 | 开发服务监听变动，必要时刷新浏览器 |
| `hoj-scrollBoard/` 滚榜静态文件 | 直接读取本地文件，刷新 `/scrollBoard/` 查看 |
| `package.json` / `package-lock.json` | 执行下方 `restart-frontend`；启动时检测指纹，变化后按锁文件重新 `npm ci` |
| `vue.config.js`、环境变量或开发启动脚本 | 重启前端；修改 Compose 配置则重新运行 `dev.ps1 up` |
| Java 后端或 JudgeServer 源码 | 本轮没有启用 Java 自动编译/热重启，仍需编译并替换对应服务，见下方命令 |
| 数据库结构或 Nacos 配置 | 需要单独迁移/配置，不会因保存源码自动改变数据库 |

```powershell
.\HOJ-master\hoj-deploy\dev.ps1 restart-frontend
```

镜像本身不会随源文件改变。这里利用 [Docker bind mount](https://docs.docker.com/engine/storage/bind-mounts/) 把本地代码映射给开发容器，再由 Vue 开发服务器检测改动。源目录对容器只读，依赖缓存位于可写卷；Windows Docker Desktop 使用 1 秒轮询，避免文件事件丢失。容器仅发布到 `127.0.0.1`。

开发配置使用 [Compose 覆盖规则](https://docs.docker.com/reference/compose-file/merge/#replace-value) 删除前端的镜像构建步骤、替换端口映射，使原 `8080` 入口直接运行开发服务器。`CDUTETC_LOCAL_ASSETS=1` 使 UI 运行库来自本地依赖，减少 CDN 对本地预览的影响。

## 服务地址和数据

| 服务 | 本机地址 / 使用方式 |
| --- | --- |
| OJ（含原管理后台） | http://localhost:8080/home，使用原账号；管理员从头像菜单进入后台 |
| 独立滚榜静态页面 | http://localhost:8080/scrollBoard/ |
| 后端 API | http://localhost:6688；前端 `/api` 代理到 Docker 内的 `hoj-backend:6688` |
| Nacos | http://localhost:8848/nacos |
| MySQL | `127.0.0.1:13306`，沿用原本地配置 |
| Redis / 判题 / 沙箱 | Docker 内部访问，不增加宿主机端口 |

这里显示的是原数据库中的真实本地数据，空列表保留空态。按需保留的演示题、客观题/混合卷、站内 Rating 与 AI 助教/知识库均通过当前后端接口与数据库迁移驱动。真实集成检查会创建随机临时账号并清理自己的数据，不重置原账号密码。已有数据库需先执行相应 [增量迁移](../sqlAndsetting/README.md)，再更新后端镜像。

## 节省内存的镜像更新

### AI 助教学习操作 Worker

学生在助教对话中明确要求安排学习、调整番茄钟或创建训练清单时，`hoj-planning-worker` 用学生配置的模型处理本轮指令。后端写入账户待办或训练清单，番茄钟由当前浏览器执行。Worker 和业务后端共用镜像。应用待办增量迁移后，在相同 Compose 项目中一并重建 `hoj-backend` 和 `hoj-planning-worker`。Worker 默认有 4 个模型请求线程和 320 MiB 容器内存上限，挂载的 AI 密钥目录为只读。

### 题目助教的意图模型

本地后端默认连接 Docker 容器可达的 `http://host.docker.internal:11434`。启动宿主机上的 Ollama，执行 `ollama pull qwen2.5:1.5b`。已有后端容器需要应用 `compose.dev.yaml` 新环境变量后重新创建一次。部署到其他环境时，由运维通过 `HOJ_AI_INTENT_URL` 指定站内 Ollama 地址，通过 `HOJ_AI_INTENT_MODEL` 选择已下载的模型。可用 `HOJ_AI_INTENT_CONCURRENT` 和 `HOJ_AI_TUTORING_CONCURRENT` 调整两阶段的全站并发，默认分别为 2 和 12。题目助教先调用这个站内模型判断意图，回答模型仍由学生在助教设置里配置。

### Java 和 RAG 镜像

修改 Java 后端、判题或已验收的 RAG 源码后，用统一入口更新。前端开发模式保存 Vue/CSS/JS 即可热更新，无需构建镜像。

```powershell
# 只读预检：识别完整覆盖文件，核对原镜像、数据卷与环境配置
.\HOJ-master\hoj-deploy\update.ps1 -Service hoj-backend,hoj-judgeserver -PauseRag -Plan

# 停止选中的 Java 服务并暂时暂停 RAG，逐个构建，成功后逐个替换并检查
.\HOJ-master\hoj-deploy\update.ps1 -Service hoj-backend,hoj-judgeserver -PauseRag

# 只更新后端；不带 PauseRag 时，知识库继续运行
.\HOJ-master\hoj-deploy\update.ps1 -Service hoj-backend
```

先停止服务就能释放运行内存。脚本停止全部选中服务后，按顺序一次构建一个镜像，再由 Compose 替换旧容器；不用手工删除容器。Java 构建默认 Maven 堆上限为768MiB；该值不是整个 BuildKit 或 Docker 的总内存上限。`-PauseRag` 会临时释放本地模型的运行内存，结束或失败后恢复原 RAG 容器并等待健康；暂停期间知识库暂不可用。

脚本保留命名数据卷和现有全部覆盖文件。更新和清理共用一把本地锁，不执行数据库迁移、删卷或构建缓存清理。构建失败会停止后续构建，恢复原镜像标签和容器运行状态。替换启动失败会尝试恢复旧镜像。恢复失败会明确报错并保留临时备份。

#### 自动轮换镜像备份

默认每个选中服务保留 **1 个不同于当前镜像的回滚版本**。例如后端从 A 更新到 B，再更新到 C，`hoj-backend:local` 指向 C，`hoj-update-backup/hoj-backend:previous` 指向 B。构建得到相同镜像 ID 时，保留原来的回滚版本。

更新前，脚本根据容器实际使用的完整镜像 ID 建立 `pending-<ID>` 标签。所有选中服务检查通过、暂停的 RAG 恢复健康后，才轮换 `previous` 并按需删除旧标签。更新失败或 RAG 恢复失败时跳过轮换。更新成功后若清理失败，脚本会告警并保留已部署的版本，可单独预览后重试。

```powershell
# 更新后端，保留最近两个回滚版本。保留数按本次调用生效，最小为 1
.\HOJ-master\hoj-deploy\update.ps1 -Service hoj-backend -KeepBackups 2

# 更新判题机并记录回滚版本，这次不删除标签
.\HOJ-master\hoj-deploy\update.ps1 -Service hoj-judgeserver -SkipCleanup

# 只预览三个服务的过期备份。核对清单后去掉 -Plan 执行，不停服、不构建
.\HOJ-master\hoj-deploy\update.ps1 -Service hoj-backend,hoj-judgeserver,hoj-rag -CleanupOnly -Plan
```

`-Service` 默认只选后端。`-CleanupOnly` 不能与 `-SkipCleanup` 或 `-PauseRag` 同用。普通 `-Plan` 按更新成功且镜像 ID 变化进行预测，执行时重新核对。实际清理只在 `hoj-update-backup/<服务名>` 中按完整标签操作，保留容器引用的历史镜像（包括已停止容器）、手动命名的标签和无法确认有其他引用的临时备份。请将 `previous`、`pending-<ID>`、`history-<UTC时间>-<ID>` 及旧脚本的 32 位小写 UUID v4 标签留给脚本。旧 UUID 没有时间信息，只有已保留足够的新版本时才清理。手工测试镜像、其他项目和 Docker 虚拟盘不在清理范围内。

此入口更新源码镜像；若环境变量或命名卷配置改变，预检会拒绝，须单独审查配置变更。构建可能在依赖缺失时访问软件仓库，但启动阶段使用 `--no-build --pull never`，不会隐式构建或拉取镜像。

RAG 更新使用 `-Service hoj-rag`，脚本实际构建共享镜像的 `hoj-rag-identity` 定义，仅替换 RAG 服务，保留身份容器及凭据卷。`compose.rag-context.yaml` 已将默认重排引擎设为 `HOJ_RAG_RERANK_ENGINE: onnx`；普通 `restart` 不会加载新镜像。

无需真实 Docker 的脚本故障回归：

```powershell
.\HOJ-master\hoj-deploy\tests\update.Tests.ps1
.\HOJ-master\hoj-deploy\tests\dev.Tests.ps1
```

## 切回生产构建预览

需要检查压缩后的生产产物时，在 Git 根目录执行：

```powershell
docker compose -p hoj-master -f .\HOJ-master\compose.yaml build hoj-frontend
# 确认构建成功后，使用基础配置替换前端
docker compose -p hoj-master -f .\HOJ-master\compose.yaml up -d --no-deps --no-build hoj-frontend
```

入口仍是 `8080`，但此时不再热更新。再次运行 `dev.ps1 up` 即回到开发模式。开发与生产前端不会同时占用这个端口。

## 验证与接续

2026-10-16 历史验证记录：客观题及混合卷增量迁移、Java 8 后端和判题镜像更新已完成，前端保留开发模式；以下表格保留 2026-10-14 的环境检查点。

2026-10-14：开发环境已启动，待用户实际登录验收。前端、后端、MySQL、Redis、Nacos、判题六个服务均运行；有健康探测的五个服务均为 healthy，后端以真实 API 响应核验。一键启动脚本退出码为 0。Git 提交由用户自行完成。

| 验证项 | 实际结果 |
| --- | --- |
| Compose 合并与脚本 | 配置校验通过；生产基础配置未改，前端开发映射仅 `127.0.0.1:8080 → 8066`；PowerShell / JavaScript 语法检查通过 |
| 真实匿名页面与接口 | 首页、题库、训练、比赛、讨论、团队可打开；网站配置、题库、语言接口返回 200；浏览器未捕获异常为 0 |
| 热更新 | 临时加入 CSS 属性后自动反映到浏览器，恢复后自动移除；两次都保留同一个页面状态，测试文件内容已恢复 |
| 滚榜路径 | `/scrollBoard/`、实际 JS 与 CSS 均返回 200 且类型正确；无斜杠路径 301 跳转，查询参数保留 |
| 判题服务连接与登记 | 后端容器请求判题 `/version` 返回 200；本次动态地址为 `172.18.0.6:8088`，与 Nacos 健康实例及数据库新登记一致；未把该地址写入配置 |
| 持久化与范围 | 复用原数据卷，没有删除卷或创建样例业务数据；Java 服务使用原有本地镜像；未重建/发布生产前端 |

数据库中此前的 `127.0.0.1:8088` 和 `172.18.0.7:8088` 登记仍保留，未擅自删除；失效记录清理属于后续部署维护工作。没有把登记一致性当作本轮 AC/WA/TLE 已重新验证。

本轮排查经验：Vue 开发服务对 `/home` 的页面回退依赖请求头，Node 健康探测应检查实际生成的 `/index.html`；滚榜静态资源通过当前 webpack-dev-server 的 `contentBase` 配置提供，不依赖项目未直接安装的 Express 包。

在 `HOJ-master/hoj-vue` 下可复查真实环境：

```powershell
npm run test:dev
# 额外验证热更新：临时添加一条不可见 CSS 属性，自动恢复，不写业务数据
npm run test:dev -- --hmr
```

此检查需要 Node 22 与 Chrome；默认访问 `http://127.0.0.1:8080`，可通过 `UI_REVIEW_URL` 修改。默认报告和首页截图输出到系统临时目录 `hoj-dev-review`，可通过 `DEV_REVIEW_OUTPUT` 修改。此命令不拦截 API、不创建测试用户、不提交题目；它和 `npm run test:browser` 的模拟接口 UI 回归用途不同。

混合试卷浏览器回归：`npm run test:paper` 拦截全部 API，验证混排、草稿、两种判题方式、组卷和手机布局；`PAPER_REVIEW_OUTPUT` 可指定报告/截图目录。真实本地集成另用 `$env:HOJ_LOCAL_PAPER_TEST='1'; npm run test:paper:local`，仅访问 `127.0.0.1:6688` 与本地 Compose 项目 `hoj-master`。它会创建两个随机临时账号，调用实际录题/组卷/练习/判题接口，验证普通编程 AC/WA/TLE，并在 finally 中清理自己的测试数据；不调整原有账号、题目或站点开关。运行前须已迁移混合卷结构并同时重建后端与 JudgeServer。报告区分通过与清理失败；失败时先查报告，不要反复执行。

页面验证、真实账号联调、用户验收和正式发布分别记录；当前结果见上述任务记录。原判题环境、原数据卷和权限规则继续沿用；没有升级 Java 或前端依赖版本，也没有开放到公网。

站内 Rating 浏览器回归：设置 `$env:PAPER_REVIEW_CASE='rating'` 后运行 `node tests/paper-browser.cjs`，使用隔离接口样例验证两种榜单、历史、搜索分页、数值区间和管理字段。真实 Rating 联调另用 `$env:HOJ_LOCAL_RATING_TEST='1'; node tests/rating-local-integration.cjs`；须先完成 `site-rating.sql` 迁移并更新 Java 服务。该脚本仅连接上述本地服务，创建三个随机临时账号和各自的题目、试卷、计分赛，等待后台交卷与 Rating 结算，验证重复通过仅计一次、升降分、题库筛选和个人主页，最后清理自己的数据；预计需要一至两分钟。`PAPER_REVIEW_OUTPUT` 指定报告目录，默认输出到系统临时目录 `hoj-rating-review`；报告中的 `validated` 和 `cleaned` 分别表示业务验证与清理结果。真实混合比赛回归使用 `$env:HOJ_LOCAL_MIXED_CONTEST_TEST='1'; node tests/mixed-contest-local-integration.cjs`，需要已有演示试卷 3；不设置 `HOJ_SEED_MIXED_DEMO` 时仅清理自身临时数据，不新增保留样例。

## CPOS 批量导入 Codeforces 题面

管理员在自己的 Windows 电脑上采集，登录目标 HOJ 后批量导入。每道待导入的新题需要在浏览器正常打开一次，已采集的题可以复用文件。同一批采集文件可以分别导入本机和云端 HOJ。学生在 HOJ 查看已开放的题面。

### 1. 安装采集扩展

1. 在 Windows 本机的 VS Code 按 `Ctrl+Shift+X`，搜索 `sohamaggarwal.cpos-vscode`，安装 **CPOS**。如果提示重新加载窗口，按提示操作。 [VS Code 扩展商店](https://marketplace.visualstudio.com/items?itemName=sohamaggarwal.cpos-vscode)
2. 在日常用来打开 Codeforces 的 Edge 或 Chrome 安装 **CPOS Companion**。Edge 若提示「允许来自其他商店的扩展」，选「允许」后添加扩展。 [浏览器扩展商店](https://chromewebstore.google.com/detail/cpos-companion/gjnbapmjonegeeamdeahcoojgokeogmm) · [Edge 安装说明](https://support.microsoft.com/zh-cn/edge/add-turn-off-or-remove-extensions-in-microsoft-edge)
3. 在 VS Code 选择 **文件 → 打开文件夹**，打开一个单独的采集工作目录，例如 `D:\CPOS-Capture`，并保持窗口打开。CPOS 会在工作目录生成代码模板。上述两个扩展即可完成题面采集。 [CPOS 快速开始](https://cpos.sohamaggarwal.com/docs#quick-start)

### 2. 采集一题并检查文件

1. 用安装了 Companion 的浏览器打开 [Codeforces 2290A 英文题面](https://codeforces.com/problemset/problem/2290/A?locale=en)。等英文正文和样例显示。若标签页是在安装扩展前打开的，刷新一次。
2. 等浏览器显示 `CPOS: Captured … → VS Code`，或在 VS Code 的 CPOS 面板中核对当前题的 **Statement** 和 **Tests**。用同样的方式打开这一批需要入库的其他题页。 [CPOS 浏览器采集说明](https://cpos.sohamaggarwal.com/docs#how-it-works)
3. 按 `Win+R`，输入 `%USERPROFILE%\.cpos-vscode`，确认有下面两个子目录。每题的文件在两个目录里使用同一个文件名。 [CPOS 缓存实现](https://github.com/Soham109/cpos/blob/main/extensions/vscode/src/extension.ts#L1456-L1482)

   ```text
   .cpos-vscode/
   ├── problems/    题面 JSON
   └── samples/     样例 JSON
   ```

### 3. 导入本地 HOJ

1. 本地 HOJ 已运行时，打开 [本机 HOJ](http://localhost:8080/home)。第一次搭站先完成 [数据库初始化](../sqlAndsetting/README.md)，已有本地实例按 [本地启动说明](#启动查看与停止) 启动。前后端都应包含 CPOS 导入功能（提交 `b4ca1be`）。如果本地后端需要更新，在 Git 根目录运行 `.\HOJ-master\hoj-deploy\update.ps1 -Service hoj-backend`。如果使用生产前端镜像，按 [生产前端构建说明](#切回生产构建预览) 更新前端。
2. 登录管理员账号，从头像菜单进管理后台。打开 **题库 → 远程题目 → Codeforces**，确认能搜到 `2290A`。如果目录里还没有这题，点 **更新目录**，等同步完成后再搜。
3. 在页面上方点 **从 CPOS 批量导入 → 选择采集目录**，选择包含 `problems` 和 `samples` 的整个 `.cpos-vscode` 目录。浏览器弹出目录上传确认时确认选择。核对可导入条数后点 **导入 N 条采集记录**。
4. 导入结束后，在 **原文与译文** 核对英文正文、输入输出、样例和时空限制。需要中文题面时，在这里校对并保存译文。新题入库后为「待检查 / 未公开」。确认内容后点 **检查与开放**，把权限设为公开并保存，再用普通账号打开题目确认可见。

只选一条新题记录试导时，结果应显示「导入 1」。如果该题已有原文，则会显示在「已有原文」计数中。每批导入使用所选目录中的配对记录。如果只想导入其中几题，可以另建临时目录，保留 `problems` 和 `samples` 两个子目录，并把目标题的同名文件分别复制进去。题面 JSON 的 `id` 字段可用于核对题号。

### 4. 部署到云端 HOJ 并导入

1. 云上初次安装 HOJ 时，从 [仓库总览与部署说明](../../README.md) 准备 Linux 基础服务，并按 [数据库初始化与升级说明](../sqlAndsetting/README.md) 初始化数据库。采集扩展和采集文件留在管理员电脑上。
2. 给云端部署同一版本的 HOJ 前端和后端，版本应包含 `5010557`（网页 HTML 导入）和 `b4ca1be`（CPOS 批量导入）。云端从 Git 更新时，先把这些提交发布到部署分支。CPOS 沿用现有题面表。对于已经运行、且从本仓库 Compose 构建前后端的站点，在云端包含 `compose.yaml` 的目录执行下列命令。站点使用了项目名、环境文件或生产覆盖文件时，在两条命令上沿用原来的 `-p`、`--env-file` 和 `-f` 参数。 [Docker Compose 更新说明](https://docs.docker.com/reference/cli/docker/compose/up/)

   ```bash
   docker compose -f compose.yaml up -d --build --no-deps hoj-backend hoj-frontend
   docker compose -f compose.yaml ps hoj-backend hoj-frontend
   ```

3. 在采集电脑上打开云端 HOJ 的 HTTPS 域名，按 [导入本地 HOJ](#3-导入本地-hoj) 的第 2 到第 4 步操作。网页文件选择框读取的是这台电脑的 `.cpos-vscode`。在云端题目目录核对新增原文、样例和开放权限，再用普通账号验证访问。

本地和云端分别写入各自的 MySQL。云端重新导入同一份 CPOS 采集文件，会保存英文原文和样例。本地已保存的译文、原文修订与开放状态随本地数据库保存。线上已有原文时会跳过该题。

### 常见问题

| 现象 | 处理 |
| --- | --- |
| CF 页面有正文，CPOS 没有采集 | 保持 Windows 本机的 VS Code 和采集工作目录打开。在 VS Code 按 `Ctrl+Shift+P`，运行 `CPOS: Start Capture Server`，再刷新题页。 [CPOS 排查说明](https://cpos.sohamaggarwal.com/docs#troubleshooting) |
| 找不到目录或提示缺少配对样例 | 按第二节检查采集是否完成，确认选中了包含两个子目录的根目录。缺失的题重新采集。 |
| 云端找不到题号或导入提示题目不在目录 | 在目标 HOJ 的 Codeforces 目录点「更新目录」，等题号出现后重试导入。 |
| HOJ 的「获取题面」显示 HTTP 403 | 从本机浏览器打开英文题面，等正文正常显示后采集，回 HOJ 使用「从 CPOS 批量导入」。这条路径使用采集文件，目标 HOJ 的 CF 目录仍需有该题。 |
| 找不到「从 CPOS 批量导入」 | 确认当前登录的是管理员账号，进入远程题目的 Codeforces 标签页，并核对前后端部署版本。 |

本地浏览器和 HTTP/MySQL 导入已用合成采集文件验证，真实 CF 采集与云端部署按上述步骤验收即可。

## 浏览器自动采集题面

1. 新站随 MySQL 初始化（`hoj.sql`）自动建表，然后部署包含浏览器采集队列的前后端版本。
2. 超管进入「后台 → 远程题目 → 浏览器采集队列」，打开自动导入。功能默认暂停。比赛开始前可在同一处暂停，待导入题面会留在队列里。
3. Chrome 或 Edge 加载 HOJKit 浏览器扩展。已有解压扩展可在扩展管理页重新加载。登录目标 HOJ，在「我的设置 → 浏览器题面采集」生成并复制完整密钥。打开扩展右上角的「设置」，将密钥粘贴到「连接 HOJ」，扩展会识别站点并显示连接状态。语言和本地采集文件夹也在同一个设置页。
4. 打开公开的 Codeforces 题面或带英文原文的 AtCoder 题面。HOJ 通过源站目录确认题号，并按 `CF-4A` 或 `AC-abc086_a` 检查题库。同题只接受一份待导入原文与样例。
5. 管理员在「浏览器采集队列」预览并导入，一批最多 30 题。通过的题以原文在题库开放。密钥支持在账号设置里更换和撤销。

### 将 Codeforces 整场导入训练

1. 在 Edge 或 Chrome 的扩展管理中重新加载本地 HOJKit，确认版本为 0.17.11 或更新，并刷新 HOJ 的训练管理页。
2. 在「导入 CF 整场」输入比赛编号，点「读取题单」。缺少题面时选择训练分类，再点「采集并创建草稿」。
3. 如果 CF 题面没有正常显示，在同一个浏览器窗口打开「CF 整场题面」，按源站页面提示操作。正文出现后保留该页面，回 HOJ 再点采集。也可以用「导入整场 HTML」读取保存的整场网页。

## 使用 HOJKit 提交 Codeforces 练习

1. 已有 HOJ 数据库先依次执行 [codeforces-sync.sql](../sqlAndsetting/codeforces-sync.sql)、[codeforces-browser-submit-scope.sql](../sqlAndsetting/codeforces-browser-submit-scope.sql) 和 [wave1-remote-policy.sql](../sqlAndsetting/wave1-remote-policy.sql)，再更新后端和前端。新库由 Compose 初始化自动建表（`codeforces_browser_submit` 已包含在 `hoj.sql`）。从早期同步版本升级也需要重跑 `codeforces-sync.sql`，该脚本会补齐提交语言、运行时间和内存字段，旧记录在同步到对应提交后补全。
2. 更新并重新加载 HOJKit，在扩展设置里确认连接的是当前 HOJ。云端 HTTPS 站点需要在同一页点击「启用 Codeforces 桥接（提交 / 整场导入）」，允许访问该站点后刷新 HOJ。
3. 在 HOJ 的「个人设置 → 跨平台账号关联」验证个人 Codeforces 账号。在同一浏览器登录相同的 Codeforces 账号。
4. 打开 HOJ 的公开题库、训练或允许 `ALLOW_PLUGIN_SUBMIT` 策略的比赛 CF 题目（赛中与训练远程提交方式由管理员通过 `remote_submit_methods` 的 `ALLOW_SYNC` / `ALLOW_PLUGIN_SUBMIT` / `ALLOW_PERSONAL_COOKIE` / `ALLOW_PUBLIC_POOL` 控制，全站公共池默认关闭），在编辑器选 C++17、C++20 或 C++23，写好代码后点击「远程提交」。扩展会在后台打开 Codeforces 标签页并提交；结果确认后会出现在「我的提交」并自动同步状态。
5. 如果扩展尚未领取任务，点击「重新连接 HOJKit」可以继续交接同一条任务。若提示「提交待核对」，按题页链接检查 Codeforces 的提交历史。手动在 Codeforces 提交后，也可以回到 HOJ 点击「同步 CF 记录」。

## 云服务器部署方案

### 新站部署

业务机运行前端、后端、规划 Worker、MySQL、Redis 和 Nacos。判题机运行独立的特权 JudgeServer。以下命令从包含 `compose.yaml` 的目录执行，使用支持 `!override` 的 Docker Compose。示例私网地址分别为 `10.5.0.2` 和 `10.5.0.3`。

1. 两台 Linux 主机挂载同一个可读写的测试数据目录，确认目录和权限，建议将 `HOJ_CASES_DIR` 指向独立数据盘挂载点下的子目录（如 `/mnt/data/hoj-cases`），避免直接使用包含 `lost+found` 的文件系统根目录。ZIP 导入的题目需要原始测试文件。限制业务机的 3306、6379、8848 端口仅对判题机开放，判题机的 8088 仅对业务机开放。业务机用 HTTPS 反向代理转发到本机 `127.0.0.1:8080`：需透传 `X-Forwarded-For` / `X-Real-IP`（配合内层 `nginx.conf` 的私网可信代理 `set_real_ip_from`），对流式聊天路径关闭代理缓冲，并同步放开大文件请求体与超时限制（视频上传 `/api/admin/knowledge/video-imports` 为 `1024m / 600s`、链接抓取 `/api/admin/knowledge/video-imports/url` 为 `600s`、PDF 上传 `/api/admin/knowledge/documents/*pdf*` 为 `128m`）。
2. 在业务机用 Python 3.9+ 和 bcrypt 生成一次凭据。目标目录须位于仓库外且尚未创建。将 `judge.env` 安全复制到判题机的 `/etc/hoj/judge.env`。保管整套配置和 `initial-admin`，首次登录站点 root 账号后更换密码。MySQL 的业务用户和注册中心用户分别只授权到各自库。
3. 两台主机使用同一版本代码。先启动业务机，确认后端已向 Nacos 发布配置，再启动判题机。云端覆盖默认关闭个人远程代提交，业务机不启动特权容器。

```bash
# 业务机
python3 hoj-deploy/cloud-init.py /etc/hoj --app-ip 10.5.0.2 --judge-ip 10.5.0.3 --cases /srv/hoj-cases
docker compose -p hoj-site --env-file /etc/hoj/app.env -f compose.yaml -f compose.cloud.yaml config --quiet
docker compose -p hoj-site --env-file /etc/hoj/app.env -f compose.yaml -f compose.cloud.yaml up -d --build

# 判题机
docker compose -p hoj-judge --env-file /etc/hoj/judge.env -f compose.judge.yaml up -d --build
```

以上凭据初始化只在 MySQL 空卷首次启动执行。旧站升级先备份并按[增量迁移说明](../sqlAndsetting/README.md)补表。切换已有数据库的账号和口令时，先核对数据库授权和 Nacos 用户，再使用与它们匹配的环境文件。新生成的口令只适用于对应的新库。

### 停机备份与恢复

先暂停出题和提交，等判题队列清空，再停止判题机、业务机及使用共享目录的其他进程。备份机和恢复机预先准备相同版本的 MySQL 8.0 镜像。下列示例在业务机执行。

```bash
python3 hoj-deploy/volume-backup.py backup hoj-site /secure/hoj-snapshot
python3 hoj-deploy/volume-backup.py verify hoj-site /secure/hoj-snapshot
```

工具按 Compose 项目标签读取 MySQL、Redis、文件、测试数据、AI 密钥和远程凭据卷，自动纳入已配置的 RAG 索引、服务身份与视频原件卷。它会比对文件、所有者与权限，写入 SHA-256 清单。备份包含私有数据和密钥，应保存在加密存储中。另行保管 `/etc/hoj`、镜像版本、模型文件和反代配置。判题机的运行目录、日志和编译缓存可重新生成。

在隔离的恢复环境还原配套凭据和配置，准备**单独的空测试数据挂载**，用相同覆盖文件创建空卷。恢复程序检查所有目标卷为空且项目已停止，校验完整备份后才写入。若恢复中断，保留失败现场并用另一组空卷重试。

```bash
docker compose -p hoj-restore --env-file /etc/hoj/app.env -f compose.yaml -f compose.cloud.yaml create
python3 hoj-deploy/volume-backup.py restore hoj-restore /secure/hoj-snapshot
python3 hoj-deploy/volume-backup.py verify hoj-restore /secure/hoj-snapshot
```

启动恢复站后核对旧账号、上传文件、旧题重判、已保存的模型设置，以及启用的讲义和视频。记录从停止写入到恢复服务所需的时间。

### 学习与比赛验收

学习站按需追加 [RAG 配置](../compose.rag.yaml)，在环境文件中设置 `HOJ_RAG_SOURCE_DIR` 和 `HOJ_RAG_MODEL_DIR`。可选覆盖及必填环境变量：
- [重排](../compose.rag-rerank.yaml)：需设置 `HOJ_RAG_RERANK_MODEL_DIR`。
- [上下文与 ONNX 重排](../compose.rag-context.yaml)：需设置 `HOJ_RAG_RERANK_ONNX_DIR`。
- [视频转写](../compose.video.yaml)：需设置 `HOJ_VIDEO_MODEL_DIR`。
- [判题回放](../compose.learning-replay.yaml)：仅在回放演练时按需开启（`update.ps1` 传 `-AllowLearningReplay`）。

有站内意图模型时配置 `HOJ_AI_INTENT_URL`，未配置或意图并发已满时使用本地规则。全站样例试跑并发 `HOJ_AI_SAMPLE_CONCURRENT` 默认 1，设为 0 可暂停试跑。模型回答并发 `HOJ_AI_TUTORING_CONCURRENT` 默认 12。根据目标机混合负载测试调整。

正式比赛可用现有全站比赛模式 `ai_site_policy.contest_mode`。同时检查普通选手和虚拟参赛账号的助教、试跑、知识库请求及开赛前已打开的流式对话，赛后复核恢复情况。上线前用普通账号完成登录、报名、已知 AC、WA、TLE、查榜、人工改判和取消操作。集中提交时同时发起查榜、检索和试跑，记录正式判题等待时间、模型及检索限流率和错误率。

### 2026-12-12 本机隔离验证

基于 `abe9596` 的本轮工作区通过 Java 8 后端和判题镜像构建、Vue 生产构建及 163 项定向测试，含 MySQL 改判与取消事务、Redis 试跑并发、流式输出期间开赛和知识库引用校验。独立 Docker 网络使用临时新库和生成的账号，后端、Worker、MySQL、Redis、Nacos 启动，JudgeServer 注册成功。普通账号提交三份 C++ 程序分别得到 AC、WA、TLE。管理员将 WA 改为 AC 后重试同一操作，核对到一份回执。

另一次演练把六个基础卷恢复到独立空卷，比对通过，恢复后的 MySQL 成功读取原账号密码摘要和测试记录。文件和密钥卷使用合成数据。两台云主机之间的私网和共享目录、恢复后真实密钥解密、正式比赛榜单、目标机混合负载及真实课堂讲义召回率仍待验收。
