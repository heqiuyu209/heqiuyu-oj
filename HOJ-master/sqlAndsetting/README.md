> 这是 HOJ 数据库初始化文件、增量结构与服务配置文件。

训练题单内浏览器远程提交扩展与团队公共 AI 模型池需要依次执行可重复迁移 [codeforces-browser-submit-scope.sql](codeforces-browser-submit-scope.sql)（为 `codeforces_browser_submit` 增加可空 `tid`、`gid`）和 [ai-shared-quota.sql](ai-shared-quota.sql)（新增 `ai_shared_model` 与 `ai_shared_quota_usage`）。基础 Compose 空库启动自动加载编号 18、19 两份脚本。

2026-12-16 用户算法方向称号：已有库执行可重复的 `user-algorithm-title.sql`（自带 `USE hoj`），只新增 `user_algorithm_title` 一表，周一凌晨 `UserTitleJob` 全量重建，不改题目 / 提交 / 排名数据；空库由 Compose 的 `22-user-algorithm-title.sql`（位于 `20-learning-claim.sql`、`21-diag-replay.sql` 之后）挂载加载同一 DDL。演示灌数脚本 `demo-data.sql` 含硬编码演示账号与 `SET FOREIGN_KEY_CHECKS=0`，为防误入正式库已移出版本库，仅本地保留。

人工改判与取消功能要求先执行 [memory-semantic.sql](memory-semantic.sql)，再执行 [judge-manual-receipt.sql](judge-manual-receipt.sql)。两份脚本均指定 `hoj` 库，适用于已备份的旧库，可重复运行。基础 Compose 空库启动按顺序自动加载 16、17 两份脚本。升级后核对 `judge_verdict_state`、`verdict_change_outbox`、`judge_manual_receipt` 和改判弹窗，复核改判后榜单。已有卷仅执行对应增量。

在隔离 MySQL 8.0 使用 `verify-fresh-init.py` 校验全新初始化幂等性（当前覆盖 36 份可重复迁移的两轮重放；`compose.yaml` 共挂载 30 份编号 `/docker-entrypoint-initdb.d/` 脚本）。在 Git 根目录运行复验命令：`python .\HOJ-master\sqlAndsetting\verify-fresh-init.py --output <新报告目录>`。云端引导和恢复流程见 [部署说明](../hoj-deploy/README.md#云服务器部署方案)。

公共题库标签归并。已有库先备份标签、题目关联、标签分类和算法目录相关表，再暂停导题及编辑题目，执行可重复运行的 `algorithm-topics.sql` 并更新业务后端和前端。脚本复用预置标签的 ID，将公共标签的等义写法及同名重复项归并到同一 ID，迁移题目关联并保存旧 ID 的重定向。无算法标签的远程题由题库筛选显示来源。团队自定义标签按团队使用。新库从 `hoj.sql` 初始化时包含这套词表。

等义词表维护在 DataBackup 的 `src/main/resources/problem-tag-aliases.json`。新增别名后运行 `scripts/generate-algorithm-topics.py` 同步 SQL，再重跑增量脚本。相关算法仍使用各自的标签，例如最短路和 Dijkstra。

2026-12-01 本地 MySQL 迁移核对了 45 条算法标签关联和 13 个旧标签 ID 的重定向。独立 MySQL 通过首次初始化、两轮增量重放和并发导入测试。Chrome 验证了分类标题、别名搜索、跨题库筛选和旧筛选链接。

助教与账户待办。已有库先应用学习清单和题目助教依赖的迁移，再依次应用 `learning-agent.sql`、`learning-account-todos.sql`、`learning-chat-plan.sql` 和 `learning-diagram.sql`，随后更新后端、Worker 和前端。新库由 Compose 依次加载编号 11 至 14 的脚本。对话中的学习方案在确认前保留 30 分钟，每次修改重新计时。确认时整份方案写入账户待办。知识图预览保留 30 分钟，加入草稿板后的图保存在当前浏览器。比赛期间可用 `ai_site_policy` 中 ID 为 1 的 `contest_mode` 暂停全站 AI。默认按账号的参赛状态限制。

2026-11-26 Codeforces 成绩同步：已有库在 `external-learning.sql` 之后执行可重复的 `codeforces-sync.sql`，再更新业务后端和前端。新库由 Compose 自动加载 `07-codeforces-sync.sql`。同步从已完成的公开记录扫描补入关联题目、训练、比赛和答卷，通过源站提交编号去重。

CF 整场训练导入也使用 `codeforces-sync.sql`。旧库执行该脚本新增比赛编号与训练草稿的关联表，以防重复导入。需要采集缺题时，更新 HOJKit 浏览器扩展并刷新训练管理页。

训练分类与来源升级。已有库在 `algorithm-topics.sql` 和 `codeforces-sync.sql` 之后执行可重复运行的 `training-catalogue.sql`，再更新前后端。脚本增加训练来源，补齐基础语法与综合训练分类，并归类可识别的 CF 整场训练。原有分类关联保留。新库由 Compose 自动加载 `08-training-catalogue.sql`。

2026-11-05 CF账号分页一致性升级：已有库先执行 `external-cf-pagination.sql`，再更新业务后端。脚本仅向 `external_sync_job` 添加可空 `cf_head_hash CHAR(64)`，可重复执行，不清空游标、账号、提交或其他平台数据；新库的 `hoj.sql` / `external-learning.sql` 已包含此列。不要对旧库重跑完整初始化或删除数据卷。

新CF扫描按500条请求、相邻页重叠1条校验原始ID；遇到短尾页或增量checkpoint后，进入内部 `VERIFY_STATUS` 阶段重取首屏，核验后才更新成功时间、checkpoint并按全量语义清理未见提交。ghost参与位置校验但不计学习证据；空历史也要复核两次。漂移时保留缓存、换扫描世代并退避至少1分钟，从PROFILE重新开始；成功PROFILE/RATING会重置临时失败计数，不承诺跨多轮漂移退避逐轮增长。旧的无首屏指纹在途游标会自动重开。公开API不是原子快照，此机制校验遍历边界与首屏稳定性，不保证任意并发来源修改下的瞬时完整历史。

若回滚到不识别VERIFY_STATUS的旧后端，应先停止后端，再仅重排尚未完成的CF作业（保留checkpoint及全部缓存），之后启动旧镜像；无需删除新列。以下是回滚接续步骤，不属于正常升级时要执行的SQL：

```sql
UPDATE external_sync_job j JOIN external_account a ON a.id=j.account_id
SET j.stage='PROFILE',j.from_index=1,j.working_high_id=0,j.last_page_min_id=NULL,
    j.cf_head_hash=NULL,j.scan_token=UUID(),j.lease_token=NULL,j.lease_until=NULL,
    j.next_run_at=NOW(3),j.failures=0,j.last_error=NULL
WHERE a.platform='CODEFORCES' AND j.stage<>'DONE';
```

实际迁移与本地并发/部署状态以仓库当前测试及运行环境为准，未执行的步骤不因出现在历史记录中而视为已执行。

2026-10-27 牛客专项与试卷记录升级：已有库在 `external-learning.sql` 之后执行可重复的 `nowcoder-practice.sql`，再更新业务后端与前端。仅新增 `external_nowcoder_practice_job`、`external_nowcoder_practice_record` 两表，按账号级联清理；不修改编程提交、通过题数、比赛成绩或 Rating。空库由 Compose 新增的 `06-nowcoder-practice.sql` 包装器（对应仓库中的 [nowcoder-practice-init.sql](nowcoder-practice-init.sql)）加载同一 DDL；保留已有全部 SQL 挂载，不对旧库重跑 `hoj.sql` 或删除数据卷。下述 10-21 首次初始化是新增两表之前的历史检查点。

2026-10-27 已从准确提交快照复验首次初始化：独立、断网、无主机端口 / 持久卷的 MySQL 创建 99 张表、51 张功能表、94 个完整关联的知识点。`verify-fresh-init.py` 现将 `nowcoder-practice.sql` 纳入 23 份可重复迁移，每份重放两次后列 / 索引 / 外键结构与自定义项保持，临时容器已清理。证据在 D:/learning-OS-RAG/data/hoj-app-release-20261027/fresh-init；这仍是数据库初始化与重放证据，不能替代全新整栈部署验收。

2026-10-21 最新首次初始化已在独立空 MySQL 数据目录验证：复用 Compose 实际 9 个 SQL 挂载和服务器参数，创建 HOJ 97 张表，其中 49 张新增功能表齐全（含训练清单），Nacos 库及初始管理员存在；94 个预置算法知识点的题目标签 / 训练分类 / 标签组关联完整。21 份可重复迁移各执行两轮后，列 / 索引 / 外键结构不变，自定义题目标签与训练分类保留。一次性 ALTER 脚本没有重放，只检查其字段已包含在新库。此检查验证数据库首次初始化，不代表全新前后端 / Nacos / Judge / RAG 整栈已验收。最新证据见任务记录；此前 7 挂载 / 96 表报告保留为历史。

训练清单升级：已有库只执行可重复的 `learning-training-plan.sql`，再更新业务后端和前端；新增本人清单表，不修改原题目 / 答卷 / 判题记录。新库由 Compose 的 `05-learning-training-plan.sql` 包装器（对应仓库中的 [learning-training-plan-init.sql](learning-training-plan-init.sql)）加载同一 DDL，不需要手工运行或重跑 `hoj.sql`，不删除已有数据卷。

可用仓库脚本复验，无额外 Python 包依赖；前提是本机 Docker 可用且已有 Compose 指定的 MySQL 镜像。从 Git 根目录运行，`--output` 使用新的证据目录：

```powershell
python HOJ-master/sqlAndsetting/verify-fresh-init.py --output D:/learning-OS-RAG/data/hoj-fresh-init-next
```

脚本只启动唯一命名 / 标签的临时容器，禁用网络、不发布端口、使用 tmpfs、不挂载现有数据库卷；结束核对名称和标签后删除该临时容器，拒绝覆盖已有报告。Compose 渲染后的凭据只在内存中，不写入报告；测试使用独立随机密码。结果及精确源码哈希见 fresh-init.json / source-hashes.json；本次证据在 D:/learning-OS-RAG/data/hoj-fresh-init-evidence-20261021/portable，validated / cleaned=true。现有服务和数据卷没有重建。

2026-10-20 扫描 PDF：已有知识库五表的库先执行 `knowledge-ocr.sql`，给原件增加 extraction_mode，旧行默认 NATIVE；脚本已在本地 MySQL 连续执行两次。新库由 knowledge-base.sql 直接创建该字段。模式为 NATIVE / OCR / OCR_REVIEWED；OCR 校订生成新版本、保留原件及旧发布，不重建卷、不重跑 hoj.sql。新后端使用该字段，需先迁移再更新；详细契约与验证边界见 RAG 文档及 TODO。

2026-10-20 牛客比赛上下文：已有 `external-learning.sql` / `nowcoder-learning.sql` 的库先执行 `nowcoder-context.sql`，再更新业务后端与前端；JudgeServer 和 RAG 无需更新。脚本新增独立任务、参赛摘要、题号映射、来源提交关联四表，已在本地 MySQL 重复执行，不改原提交账本或总通过题数。Compose 空库初始化通过 `nowcoder-context-init.sql` 选择 `hoj` 并 `SOURCE` 同一份 DDL。无需重跑 `hoj.sql` 或删除数据卷；独立每日扫描沿用 `hoj.external-sync.enabled` 开关。

知识库资料业务：已有库先在 `hoj` schema 执行 `knowledge-base.sql`（如旧库此前按 8 MiB 创建过，需同步执行 `knowledge-pdf-capacity.sql` 扩容为 `LONGBLOB`），可重复执行；该文件共维护 `knowledge_document`、`knowledge_version`、`knowledge_command`、`knowledge_job`、`knowledge_source`、`knowledge_lecture_source`、`knowledge_pdf_layout`、`knowledge_learning_progress` **8 张表**，不重写已有题目或卷子。`knowledge_source` 以资料 / 版本为主键，`LONGBLOB` 保存不可变原件（上限随前端与 Nginx 配置为 128 MiB）及哈希 / 文件名 / 物理页信息，与版本和入库任务同事务写入；逻辑删除撤回访问并清理索引，原件仍随历史版本保留。新建 Compose 数据卷通过 `knowledge-base-init.sql` 包装器选择 `hoj`，再 `SOURCE /opt/hoj/knowledge-base.sql`，核心 DDL 统一维护在同一文件。不要在已有卷重跑 `hoj.sql` 或 `nacos.sql`。基础 Compose 默认不配置内部 RAG；本地可通过可选 `compose.rag.yaml` 等覆盖层接通常驻 CPU 服务、独立共享凭据卷与索引卷（详细命令见 [部署说明](../hoj-deploy/README.md)）。资料索引成功后仍须管理员显式发布，用户模型 Key 不交给 Python。

2026-10-18 用户提交入口不新增 SQL；继续要求完成上述个人任务迁移。`request_hash` 已用于完整提交请求去重，旧记录可保持 NULL；AtCoder 仍要求可信目录中的比赛范围。先迁移、更新两端镜像，再启用后端入口与判题执行器；保留原密钥卷。

2026-10-17 会话授权更新无需新增 SQL：个人凭据的新密文使用 `s1:` 并绑定会话用途，旧 `v1:` 密码显示需重新授权，不可作为新个人任务的凭据；前缀不可互换。保存前只读核对源站登录账号，保存不触发代码提交。业务后端和前端应同步更新，保留原密钥卷。

个人远程任务（执行器与用户入口已接入）：已有库先执行 `personal-remote-tasks.sql`，再执行可重复的 `personal-remote-dispatch.sql`，后者补 `source_contest` 和 `request_hash`；新建库初始化段已有两列。源站比赛范围固定在任务内，旧任务缺少范围时停止，不推断或重投。任务不保存密码 / Cookie；账号锁按平台与规范 handle 保留，解绑不自动释放不确定提交。

业务后端与 JudgeServer 均通过 `hoj.personal.remote.enabled=true`（环境变量 `HOJ_PERSONAL_REMOTE_ENABLED=true`）启用独立执行器，默认关闭；先迁移，再更新业务后端与判题端。判题端需要连接与业务后端相同的 Redis，执行器的 CF 请求与公开同步共享门控；Redis 不可用时不请求源站。Compose 已设置本地连接并将 `hoj-local-remote-secrets` 挂载到判题端 `/hoj/secrets/remote:ro`；不得换成另一个密钥卷。自动 Cookie 轮换只更新加密会话，不改变授权版本或覆盖用户撤销。

个人提交凭据升级：在已有 `external-learning.sql` 的库中执行 `remote-credentials.sql`，增量创建 `remote_user_credential`，可重复执行，初始化末尾有相同段；CF 注册身份变化路径也依赖此表，应先迁移再更新业务后端。Compose 新增独立 `hoj-local-remote-secrets` 卷，包装密钥保存在 `/hoj/secrets/remote/master.key`，和 AI 密钥卷分别管理。已有密文而密钥丢失 / 损坏时拒绝解密及覆盖，不会静默生成替代密钥。解除关联级联删除相应密文；删除凭据只清空密文，保留版本以拒绝旧编辑，不修改管理员账号池。

2026-10-17 AtCoder 公开账号升级：在已执行 `external-learning.sql`、`remote-sources.sql` 的库中执行 `atcoder-learning.sql`，再更新业务后端和前端。增量创建账号时间戳游标、字符串比赛评级历史和全局题目元数据三表，并添加目录 / 难度模型后台任务；已在本地 MySQL 重复执行，`hoj.sql` 末尾包含相同结构，不重跑全量初始化。归属校验使用官方 Affiliation；官方算法评级与第三方 AtCoder Problems 提交 / 估计难度分开展示。目录每小时、模型每 6 小时更新，已验证账号每 15 分钟增量 / 每日全量核对；沿用共享门控、缓存保留和 `hoj.external-sync.enabled` 开关。

2026-10-17 CF 题目目录与双语版本升级：已有前述基础库先执行 `external-learning.sql`，再执行 `remote-sources.sql`，随后更新业务后端和前端。后者只创建 `remote_source_job`、`remote_catalog_problem`、`remote_problem_import`、`remote_statement_version`、`remote_statement_current` 五表及目录任务，可重复执行；本地 MySQL 已重复执行，原有题目和账号关联数量保持不变。`hoj.sql` 末尾包含相同结构，不需要重跑全量初始化或删除数据卷。

管理端“题库 → 远程题目”每小时同步 CF 公开目录，选题后排队获取；新入库默认不公开，管理员检查后在原题目编辑页开放。原文和中文分别保存版本，原文更新后旧译文停止公开，刷新不覆盖题库手工内容。若 CF 返回 403，可在源站查看并用 CPOS 或 HOJKit 浏览器采集导入原文。目录、导入和公开账号统计共用独立 worker、Redis 门控及 `hoj.external-sync.enabled` 开关。

2026-10-17 CF 公开账号与统计升级：在已完成下述迁移的数据库执行 `external-learning.sql`，再更新业务后端和前端。脚本只创建 `external_account`、`external_sync_job`、`external_problem`、`external_submission`、`external_rating_event`，可以重复执行；本地 MySQL 已重复执行通过，未重跑 `hoj.sql` 或删除数据卷。初始化脚本末尾包含同一段结构。外部账号通过服务端当前 UID 管理，未验证关联只对本人可见；验证身份全站唯一，解除关联级联移除本人同步任务和来源证据，不删除本站成绩或全局题目元数据。没有保存远程平台密码、Cookie 或提交凭据。

CF 同步在独立后台线程执行，Redis 跨节点间隔至少 3 秒，失败保留已有记录并退避重试；Redis 不可用时停止外部请求。首次分页回填，已验证账号每 15 分钟增量同步、至少每天全量核对；未验证账号首次完成后只按本人请求同步。部署后端前先迁移表；可通过 `hoj.external-sync.enabled=false` 停止此后台任务。账号统计模块只同步公开资料、评级历史和作答统计，题面由上方独立导入队列处理；两者均不代提交。

2026-10-17 学习画像与 AI 升级：在已完成客观题、混合卷和 Rating 迁移的库中，先执行 `algorithm-topics.sql` 和 `ai-assistant.sql`，再更新业务后端与前端。两份均为增量脚本，可重复执行；不要重跑 `hoj.sql`。前者补齐 8 组、94 个固定算法知识点及其题目标签 / 训练分类映射，不删除自定义项或作答记录；同名主站标签 / 分类优先复用。目录权威源为 DataBackup 的 `src/main/resources/algorithm-topics.json`，变更后用 `scripts/generate-algorithm-topics.py` 同步 SQL。新安装的 `hoj.sql` 已包含相同结构。

`ai-assistant.sql` 创建每用户模型设置 `ai_user_setting` 和公开赛看题记录 `ai_contest_entry`。后者识别无需密码报名的公开赛参赛者，不改变榜单、成绩或报名表；仅查看列表 / 榜单不建立记录。正式报名、比赛提交和混合赛答卷同样参与服务端 AI 限制判断，实际规则见任务记录。脚本不包含 API Key。

题目助教升级时，已有数据库执行可重复运行的 [ai-problem-help.sql](ai-problem-help.sql)。新安装的 `hoj.sql` 已包含该表。题意、提示和解法摘要由管理员审核后导入，学生从现有「问助教」入口使用。

1. 用站点管理员账号请求 `GET /api/admin/ai/problem-help?problemId=<实际题号>`，核对题面并取得返回的 `fingerprint`。
2. 将已审核的内容提交到 `PUT /api/admin/ai/problem-help`。下方是 A+B 的请求示例，请替换题号和题面指纹。
3. 需要撤回时，用 `DELETE /api/admin/ai/problem-help?problemId=<实际题号>&problemFingerprint=<已发布的指纹>`。题面变化后只读取新指纹对应的资料。

```json
{
  "problemId": "<实际题号>",
  "problemFingerprint": "<核对过的题面指纹>",
  "material": {
    "summary": "读入两个整数，输出它们的和。",
    "hints": ["先确认两个整数都读入了。", "检查两个整数是否都参与了求和。"],
    "approaches": [
      {"name": "直接相加", "explanation": "用两个变量保存输入，用加法求和。时间、空间复杂度均为 O(1)。", "topics": ["addition"]}
    ]
  }
}
```

`topics` 采用 DataBackup 的 `ai-tutoring-topics.json` 中的知识点编号。例如，确认适用 Dijkstra 的非负权最短路题可用 `dijkstra`，相应先修关系和起步练习由该目录提供。

2026-11-29 编程 VP 升级。已有库在完成 `virtual-contests.sql`、`mixed-virtual-contest.sql` 和 `external-learning.sql` 后执行 `programming-virtual-runs.sql`，然后更新前后端。脚本可重复执行，保留原有比赛、训练和虚拟答卷记录。空库由 Compose 挂载同一脚本。

训练和编程比赛的 VP 保存题单快照，并按本人开赛时间计算成绩。正式榜单和 Rating 仍使用正式比赛记录。全套题来自同一场 CF 常规赛时，首次同步依据选手在 CF 原站的虚拟提交确认开赛时间，此后按同一参赛窗口接收判题结果。

编程比赛补题升级。已有库执行 `contest-upsolve.sql` 后更新前后端。新建编程比赛默认开放赛后七天的补题，管理员可关闭或调整天数。已有比赛保留已保存的开放设置和补题记录。正式榜、导出和滚榜按赛内提交计算。空库由 Compose 执行同一脚本。

Key 使用 AES-GCM 加密，包装密钥首次保存时生成在后端 `/hoj/secrets/ai/master.key`；Compose 使用独立命名卷 `hoj-local-ai-secrets`。换镜像保留此卷，不能只迁移数据库而丢弃密钥卷。存在已保存配置但包装密钥缺失时，后端拒绝解密 / 覆盖，不会静默生成替代密钥。删除全部模型配置后可重新配置；此说明不构成删除卷的授权。

尚未创建客观题表时，使用 MySQL 客户端在现有 HOJ 数据库中执行 `objective.sql`，再更新业务后端和前端。该脚本只创建客观题的四张表；重复执行不会清空表中数据，也不会升级已经存在的旧表结构。

已部署旧版客观题表、但 `objective_question` 尚无 `practice_enabled` 字段时，先执行一次 `objective-standalone.sql`，再更新后端。该脚本新增单题练习开关和作答题目引用，允许作答不引用题集；保留原题目、题集与记录。此 ALTER 脚本不能重复执行；检查 `information_schema.columns` 中的 `objective_question.practice_enabled` 与 `objective_run.question_id` 可确认升级结果。已有题目默认允许单题练习，旧题目 JSON 没有开放策略时按提交后开放处理；管理端可以关闭仅用于试卷的题目的单题入口。

全新安装使用 `hoj.sql`，其末尾包含相同客观题结构。已有数据库不要重跑 `hoj.sql`，其中包含原系统初始化操作。

混合试卷升级：先执行 `paper.sql` 创建 `paper`、`paper_run`、`paper_program_snapshot` 三张表，再执行一次 `paper-judge.sql` 为 `judge` 增加 `paper_run_id`、`paper_snapshot_id` 及组合索引。ALTER 脚本不能重复执行，升级前检查 `information_schema.columns`；全新 `hoj.sql` 已包含相同字段、索引和表。必须同时更新业务后端与 JudgeServer，旧判题服务无法读取冻结的试卷配置与数据。填空题扩展复用客观题版本 JSON，无额外结构迁移。

2026-10-15 已在本地 HOJ 的 MySQL 执行 `objective.sql`，四张客观题表均创建为 InnoDB。

2026-10-16 追加执行 `objective-standalone.sql`：新增 `practice_enabled` 与 `question_id` 列，未重跑初始化 SQL。

2026-10-16 追加执行 `paper.sql` 与 `paper-judge.sql`：已创建三张混合卷表、`judge` 两个新增字段及索引，业务后端和 JudgeServer 需同步更新。

正式混合比赛升级：已有旧版 `paper_run` 且尚无 `contest_id` 时，执行一次 `mixed-contest.sql`；它新增 `contest_paper`、可空的 `paper_run.contest_id` 和 `(contest_id,uid)` 唯一索引，不修改题库或普通答卷。ALTER 段不可重复执行，先检查字段与索引。全新安装使用 `hoj.sql`；若已有 HOJ 基础表、刚运行新版 `paper.sql`，其中已含比赛列与索引，只执行 `mixed-contest.sql` 的 CREATE TABLE 段。随后更新业务后端；JudgeServer 沿用混合卷快照判题协议。

站内 Rating 升级：在完成前述迁移的已有库中执行一次 `site-rating.sql`，它增加可空 `problem.rating`、默认关闭的 `contest.rated`，以及 Rating 的快照、历史和结算锁三张表；ALTER 段不可重复执行。全新安装已包含于 `hoj.sql`，无需另跑此 ALTER。管理员可录入 0–5000 的题目评级，并在主站公开赛开赛前开启计分。2026-10-22 起平时 Rating 已取消，仅保留并结算 `contest` 类型 Rating。

2026-10-18 牛客公开账号升级：先完成 `external-learning.sql`，再执行 `nowcoder-learning.sql`，随后更新业务后端。新增 `external_nowcoder_profile`，保存数字用户 ID 对应的显示名、已核对普通练习汇总及分页扫描状态，不保存密码 / 会话；解除关联级联清理。脚本已在本地 MySQL 重复执行，与 `hoj.sql` 末尾对应段一致；不要对已有库重跑完整初始化。

2026-10-18 牛客会话与提交前校验升级：沿用 `external-learning.sql`、`nowcoder-learning.sql`、`remote-credentials.sql` 和已有个人任务结构。

2026-10-18 牛客个人投递升级：在已有 `personal-remote-tasks.sql`、`personal-remote-dispatch.sql` 和上述牛客基础表的库中执行 `nowcoder-remote.sql`，再同步更新业务后端、JudgeServer 和前端。脚本新增 `personal_remote_nowcoder`，主键引用个人任务并级联删除；可重复执行，`hoj.sql` 包含相同初始化段。

2026-10-18 AtCoder 目录选题与题面版本升级：无新增表，沿用 `external-learning.sql`、`remote-sources.sql` 与 `atcoder-learning.sql`。管理端远程题目增加 AtCoder 平台，抓取官方公开英文页并默认以 `auth=2` 入库；原文和中文版本仍分别保存。

2026-10-18 题面定期刷新升级：已有 `remote-sources.sql` 的库先运行 `remote-statement-refresh.sql`，再更新业务后端与前端。新增 nullable `auto_refresh`、`last_checked_at` 和 `last_success_at`，可重复执行；新建库 CREATE 结构与初始化段已同步。

2026-10-18 牛客 ACM 目录与题面升级：已有 `external-learning.sql`、`remote-sources.sql`、`remote-statement-refresh.sql` 的库先执行 `nowcoder-sources.sql`，再更新业务后端和前端；JudgeServer 本轮无代码变更。新增 `remote_nowcoder_problem`、`remote_nowcoder_scan` 与 `remote_nowcoder_catalog_stage`，以及 `NOWCODER_PROBLEMS` 任务种子。脚本可重复执行，`hoj.sql` 含相同初始化段。

视频资料与在线链接/待审查队列升级：已有 `knowledge-base.sql` 的库依次执行 [knowledge-video.sql](knowledge-video.sql) 与 [knowledge-async-review.sql](knowledge-async-review.sql)，再使用 `compose.video.yaml` 与本地 Whisper 权重启用视频。新增 `knowledge_video_quota`、`knowledge_video_import`（含在线抓取所需的 `source_url`、`downloaded_bytes` 字段）、`knowledge_video_source` 三表；原件存在私有卷，模型目录只读挂载。后续启动 / 更新须继续带 `compose.video.yaml`。

## 其余近期迁移脚本索引（按功能与 Compose 挂载顺序补充）

除上文已展开说明的脚本外，当前仓库还包含以下增量 SQL（已挂载进 `compose.yaml` 的 `/docker-entrypoint-initdb.d/` 会在全新空库初始化时自动按编号顺序加载）：

### 已挂载至 `compose.yaml`
| 挂载文件名 / 脚本 | 主要变更内容 |
| :--- | :--- |
| `15-learning-resume.sql` → [learning-resume.sql](learning-resume.sql) | 新增学习断点续学表 `study_resume` |
| `20-learning-claim.sql` → [learning-claim.sql](learning-claim.sql) | 新增学习记忆 `learning_claim_v0` 与题目机制表 `problem_mechanism` |
| `21-diag-replay.sql` → [diag-replay.sql](diag-replay.sql) | 新增诊断回放表 `diag_replay` |
| `23-user-grade-follow.sql` → [user-grade-follow.sql](user-grade-follow.sql) | 为 `user_info` 增加 `grade`（入学年级）及索引，并新增用户关注表 `user_follow` |
| `24-learning-code-habit.sql` → [learning-code-habit.sql](learning-code-habit.sql) | 为 `learning_claim` 补充代码习惯与跨题复验字段，并新增 `user_code_style_profile` |
| `25-contest-proctor.sql` → [contest-proctor.sql](contest-proctor.sql) | 为 `contest` 增加 `proctor_mode` / `allow_local_ide` 及比赛监考心跳/事件/快照明细表 |
| `26-wave1-remote-policy.sql` → [wave1-remote-policy.sql](wave1-remote-policy.sql) | 为 `contest` / `training` 增加 `remote_submit_methods`，为 `codeforces_browser_submit` 增加 `cid` / `display_id` |
| `27-wave2-qa-discussion.sql` → [wave2-qa-discussion.sql](wave2-qa-discussion.sql) | 为讨论表 `discussion` 增加互助解决状态 `resolved` 与采纳回答 `accepted_comment_id` |
| `28-wave3-learning-path.sql` → [wave3-learning-path.sql](wave3-learning-path.sql) | 新增可配置学习路线表 `knowledge_learning_path_config` |
| `29-perf-indexes.sql` → [perf-indexes.sql](perf-indexes.sql) | 补充 `verdict_change_outbox` 等查询性能优化索引 |
| `30-knowledge-async-review.sql` → [knowledge-async-review.sql](knowledge-async-review.sql) | 为 `knowledge_video_import` 增加 `source_url`、`downloaded_bytes` 支持视频链接抓取与异步流水线 |

### 独立脚本（按需单次升级旧库）
- [knowledge-pdf-capacity.sql](knowledge-pdf-capacity.sql)：将旧库 `knowledge_source.source_data` 从 `MEDIUMBLOB` 扩容至 `LONGBLOB`（新版 `knowledge-base.sql` 已直接使用 `LONGBLOB`）。
