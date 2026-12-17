# Rating 第一版：题目难度训练与比赛参数校准

> 注：本文涉及的 `data/` 与 `artifacts/` 目录均已列入 `.gitignore`（仓库内不预存训练数据或冻结模型），执行下列训练/导出命令后会在本地生成。

## Div.2 / Div.3 题目难度混合重训与新人机制验证（2026-11-25）

1. **Div.2 + Div.3 混合题目难度模型（`codeforces_mixed_tasks.py`）**：
   - 使用与 `mixed-div23` 相同的时间切分与冻结独立复核，训练/验证/主测试为 `154 / 131 / 83` 题（其中测试集 `53 Div.2 + 30 Div.3`），独立复核测试 `58` 题（`27 Div.2 + 31 Div.3`）。
   - 验证集按平衡 MAE 选出 12 维特征 `cohort_div_index`（在原 10 维尝试/群体特征基础上加入 `is_div3`、`div3_index`，`penalty=0.1`）。
   - 主测试总体 MAE 为 **42.17 分**（Div.2 **39.62**、Div.3 **46.67**，200 分内占比 **100%**），相比仅 Div.2 训练的 `release-v1` 在 Div.3 上的 MAE（153.33 分）降低 **69.6%**；独立复核总体 MAE 为 **60.34 分**（Div.2 **77.78**、Div.3 **45.16**，相比 v1 Div.3 151.61 分降低 **70.2%**，300 分内占比 **100%**）。主时段与独立复核全部 12 项离线门槛均通过，报告与混合校准器保存在 `artifacts/codeforces/mixed-tasks-div23/`。

```powershell
python HOJ-master/scripts/rating/codeforces_mixed_tasks.py `
  --inputs HOJ-master/scripts/rating/data/codeforces/precision-40 HOJ-master/scripts/rating/data/codeforces/div3-22 `
  --replication-inputs HOJ-master/scripts/rating/data/codeforces/replication-16 HOJ-master/scripts/rating/data/codeforces/div3-22 `
  --base-task-model HOJ-master/scripts/rating/artifacts/codeforces/precision-40/task-rating-calibrator.json `
  --out HOJ-master/scripts/rating/artifacts/codeforces/mixed-tasks-div23 `
  --period-start 2025-08-26T14:35:00Z --period-end 2026-07-18T16:35:00Z `
  --validation-start 2026-01-12T14:35:00Z --test-start 2026-04-30T14:35:00Z `
  --replication-start 2025-03-29T14:35:00Z --replication-end 2025-08-24T16:35:00Z `
  --replication-test-start 2025-07-01T14:35:00Z
```

2. **未评级新人冷启动系数验证（`codeforces_newcomer.py`）**：
   - 从本地缓存读取包含 `oldRating=0` 首次参赛者的全部 `contest.ratingChanges`（`precision-40`、`replication-16`、`div3-22`），在固定 `scale=1000`、Div.2/Div.3 等权下对比 `initial_rating`、`base_rate`、`newcomer_multiplier` 与 `newcomer_contests`。
   - 无论初分设为 1200 还是 1400，启用新人加速（在 `base_rate * newcomer_multiplier <= 1` 约束下，例如 `base_rate=0.5, newcomer_multiplier=2, newcomer_contests=5` 或 `base_rate=0.75, newcomer_multiplier=1.3333, newcomer_contests=3`）均在验证集同时改善全员平衡 Log Loss 与回访新人 Log Loss。
   - 验证选定 `initial_rating=1200, base_rate=0.5, newcomer_multiplier=2, newcomer_contests=5`；相比 `init=1400, base_rate=0.75, mult=1`，主测试（12/12 场改善）和独立复核（8/8 场改善）全员平衡 Log Loss 分别降低 **0.0298** / **0.0353**，回访新人 Log Loss 分别降低 **0.0253** / **0.0368**。报告保存在 `artifacts/codeforces/newcomer-div23/`。
   - Python 回归覆盖 63 项（17 项按环境条件跳过；截至当前仓库，12 个 `test_*.py` 共含 89 个测试方法，另附 `test_browser_exporter.cjs`）。Codeforces 离线结果不等同校内验证，校内参数仍须通过本站时间留出回测后才能采用。

## 当前主训练源：Codeforces（2026-11-24）

Div.3已加入并完成混合权重实验：新增22场、1,366,557条独立作答、152,272名已建立Rating选手；与55场Div.2合并共77场、3,235,663条作答、201,756名不同选手。验证选定权重Div.2=1、Div.3=1，保留等权；scale=1000、基础学习率0.75固定。候选1.25与1的平衡验证差仅约0.000011，现有数据不支持将Div.3单独降权或加权。

主测试为8场Div.2+4场Div.3，固定历史复核为4场Div.2+4场Div.3。相对不更新Div.3，主测试的Div.2/Div.3 Log Loss分别降低2.47%/4.72%，复核降低5.64%/6.37%。两个时段的平衡改善分块区间均为正。58项回归和44个新增原始API快照哈希核验通过。报告在 `artifacts/codeforces/mixed-div23/review.md`，冻结混合比赛配置在 `artifacts/codeforces/release-mixed-v1/`。

```powershell
python HOJ-master/scripts/rating/codeforces_mixed_predict.py `
  --model HOJ-master/scripts/rating/artifacts/codeforces/mixed-div23/mixed-contest-parameters.json `
  --players HOJ-master/scripts/rating/examples/contest-players.json `
  --division div3
```

先运行下方的混合训练命令生成模型。合成的三人示例输入 `HOJ-master/scripts/rating/examples/contest-players.json` 已纳入版本控制。改成 `--division div2` 使用同一积分池。当前等权是固定基础参数下的离线候选比较结果；学校尺度迁移及部署未执行。

Div.3 混合实验入口为 `codeforces_mixed.py`，推理入口为 `codeforces_mixed_predict.py`。采集器支持官方 Div.3 的 ICPC 计分，并保留 `division` / `scoring_type` 元数据；`--division 3 --latest N` 可选取最近Div.3，`--contest-ids`仍按显式ID选择。

本次新增同期13场Div.3与另一个更早时段9场Div.3，复用原39/16场Div.2。主时段以2026-01-12开始验证、2026-04-30开始测试；Div.3按5/4/4分区。复核时段以2025-07-01开始固定评估。原Div.2结果曾用于v1评估，混合对比新增Div.3与共同积分历史，报告保留既有数据复用说明。

Div.2更新权重固定1、胜率尺度固定1000、基础学习率固定0.75，候选Div.3权重为0.25/0.5/0.75/1/1.25/1.3333。同一用户在两种比赛之间连续更新；权重在取整和全场修正前乘到学习率上。验证目标按赛制各占50%，每种赛制内部各场等权。特殊权重需在两个时段均稳定优于等权、没有单赛制误差恶化超过0.002，并优于不更新Div.3的基线，否则保留等权。测试结果不用于选候选。

```powershell
python HOJ-master/scripts/rating/codeforces_mixed.py `
  --inputs HOJ-master/scripts/rating/data/codeforces/precision-40 HOJ-master/scripts/rating/data/codeforces/div3-22 `
  --replication-inputs HOJ-master/scripts/rating/data/codeforces/replication-16 HOJ-master/scripts/rating/data/codeforces/div3-22 `
  --base-model HOJ-master/scripts/rating/artifacts/codeforces/precision-40/contest-parameters.json `
  --out HOJ-master/scripts/rating/artifacts/codeforces/mixed-div23 `
  --period-start 2025-08-26T14:35:00Z --period-end 2026-07-18T16:35:00Z `
  --validation-start 2026-01-12T14:35:00Z --test-start 2026-04-30T14:35:00Z `
  --replication-start 2025-03-29T14:35:00Z --replication-end 2025-08-24T16:35:00Z `
  --replication-test-start 2025-07-01T14:35:00Z
```

输出 `mixed-evaluation.json`、`frozen-replication.json`、`adoption-decision.json`、`mixed-contest-parameters.json`、`summary.json` 与 `review.md`。该次实验没有改生产 Java 配置、网站积分或 v1 冻结模型（后续已于 2026-11-25 完成题目模型混合重训与新人机制验证，见上方记录）。

精确化 v1 已停训并冻结：本轮新增 55 场有效比赛、1,869,106 条独立作答、163,004 名不同选手、372 题。39 场主批次的23/8/8时间划分与独立16场的8/8固定复核，均通过全部12项预设门槛。两批各53道测试题的 MAE 为43.40/58.49分，误差均在200分内；两批各8场比赛的Log Loss比默认积分参数低12.04%/12.40%，均8/8场改善。50项回归通过。

冻结产物在 `artifacts/codeforces/release-v1/`：`task-rating-calibrator.json`、`contest-parameters.json`、`manifest.json` 与 `review.md`。积分参数为 scale=1000、learning_rate=0.75、新人系数1；已完成完整积分更新的因果回测。该版本适用于CF个人Div.2的赛后难度和本批历史内的积分更新；新题只有题面时的预测、学校人群尺度迁移、线上部署未执行。

```powershell
python HOJ-master/scripts/rating/codeforces_predict.py task `
  --model HOJ-master/scripts/rating/artifacts/codeforces/precision-40/task-rating-calibrator.json `
  --features HOJ-master/scripts/rating/artifacts/codeforces/precision-40/task-features.json `
  --pid cf:2240:E

python HOJ-master/scripts/rating/codeforces_predict.py contest `
  --model HOJ-master/scripts/rating/artifacts/codeforces/precision-40/contest-parameters.json `
  --players HOJ-master/scripts/rating/examples/contest-players.json
```

先运行下方的精确化训练命令，生成上述模型和题目特征。精确化训练与推理需要 NumPy，可安装 `requirements-precision.txt`；未安装时 Python 回归只跳过依赖 NumPy 的测试。采集器后续修正了官方 elapsed 与墙上时间 0/1 秒差的边界处理，主批次 39 场审计无正赛归属变化，原采集代码副本保存在主批次产物的 `source-snapshot/`，可与训练哈希核对。

精确化入口 `codeforces_precision.py` 增加官方题目难度的回归校准与完整比赛积分更新回测，使用 NumPy（`requirements-precision.txt`；本机采用已捆绑的 NumPy 2.3.5）。原有标准库训练入口保留。

题目按比赛时间分训练/验证/测试，官方参考分只用于训练和验证。特征需要完整比赛结果，包括尝试条件难度、已评级选手截止前是否 AC 的群体难度、题目位置、时限和能力分布；没有提交的群体标签表示未观察到截止前 AC，不表示失败作答。该入口预测赛后难度，新题面文本预测未实现。

比赛按每位选手首次出现时的真实 oldRating 初始化，之后只用本批前序已结束比赛更新积分。一次选择胜率尺度和积分更新系数，测试与静态积分基线比较更新是否有价值。新人因历史总次数未知而固定系数 1；所选比赛不包含完整 CF 历史，不将局部回放宣称为官方积分复现。使用直方图卷积计算 Elo 预期名次，已与原公式随机对照。

```powershell
python HOJ-master/scripts/rating/codeforces_precision.py `
  --data HOJ-master/scripts/rating/data/codeforces/precision-40 `
  --out HOJ-master/scripts/rating/artifacts/codeforces/precision-40 `
  --validation-contests 8 --test-contests 8
```

预设离线门槛记录在 `experiment-plan.json` 和 `readiness.json`：至少 40 题与 8 场留出；题目 MAE≤200、误差≤300 比例≥80%、比赛均值 MAE 区间上界≤250、优于题序基线至少20%；比赛预测较默认参数至少改善2%、概率校准误差≤0.05、至少75%场次改善，并且默认参数对比与静态积分对比的改善区间下界均为正。区间按相邻两场分块重采样。`codeforces_replication.py` 在独立历史批次上固定模型复核，不再训练和选择。

下载器新增 gzip 传输支持和 `--skip-unrated`：空官方 Rating 变化列表可记录排除原因后继续，其他覆盖、判题或字段错误仍中断。候选 40 场中 2139 的官方 Rating 变化为空，已记录排除；本批实际场次数以元数据为准。

新增历史批次 `history-12`：2250、2248、2252、2256、2257、2258、2263、2264、2267、2269、2277、2272（最终划分以实际开赛时间为准），与第一批比赛独立保存。比赛参数选择固定为最后 3 场测试、之前 3 场验证，其余为早期参考；预先指定候选尺度，测试结果不用于扩大搜索。

```powershell
python .\HOJ-master\scripts\rating\codeforces_data.py `
  --contest-ids 2272 2277 2269 2267 2264 2263 2258 2257 2256 2252 2248 2250 `
  --out .\HOJ-master\scripts\rating\data\codeforces\history-12

python .\HOJ-master\scripts\rating\train_codeforces.py `
  --data .\HOJ-master\scripts\rating\data\codeforces\history-12 `
  --out .\HOJ-master\scripts\rating\artifacts\codeforces\history-12 `
  --scales 300 400 500 600 800 1000 1200 1600 `
  --validation-contests 3 --test-contests 3
```

训练入口在拟合前写出 `experiment-plan.json`，包含候选范围、划分与数据快照哈希；`run-provenance.json` 记录输入和训练代码 SHA256。完成后自动生成 `review.md`，列出逐场留出效果、题目模型边界及数据覆盖。`--test-contests` 默认 1，`--validation-contests` 默认在保留早期半数后取测试前场次，兼容第一批划分。时间重叠、分区缺失或比赛时间冲突均拒绝自动时间评估。

`history-12` 已执行完成：1,176,991 条原始提交、337,054 个独立作答、129,881 条参赛记录、52,771 名不同选手、81 题。题目训练/验证/测试为 200,484 / 67,908 / 68,662；验证选尺度 800，测试 Log Loss 从每题通过率基线 0.28024 降至 0.26373（低 5.9%），Brier 从 0.07999 降至 0.07787。比赛验证为 2263/2264/2267、测试为 2269/2277/2272，选尺度 600，测试场均 Log Loss 从默认 400 的 0.60043 降至 0.53787（低 10.4%），三场均有改善。43 项 Python 回归通过。

全量模型 65 题 SUPPORTED、5 题 PROVISIONAL、11 题 BOUND_LIMITED。本批 67 题具有官方 reference_rating，拟合后描述性比较发现模型平均比官方分值低 797.46 分；参考分没有用于训练或选参数。当前题目难度表示已尝试者的完整 AC 难度，尚未校准为官方分值或新题面预测。诊断单独保存在 `artifacts/codeforces/history-12/reference-rating-diagnostic.json`。本批与第一批样本不同，两批指标不能直接作为精度升降比较；未训练 Elo 积分增减参数，未部署。

用户已切换到 Codeforces。CF 数据与此前学校 OJ 数据分别保存，不混合尺度或账号群体。CF 官方 API 在本机已实测可读，无需登录或手动复制响应。第一批选取最近 5 场已结束的常规 CF 计分 Div.2：2284、2280、2285、2288、2289（按时间排序）。

```powershell
python .\HOJ-master\scripts\rating\codeforces_data.py `
  --latest 5 --out .\HOJ-master\scripts\rating\data\codeforces\batch-5

python .\HOJ-master\scripts\rating\train_codeforces.py `
  --data .\HOJ-master\scripts\rating\data\codeforces\batch-5 `
  --out .\HOJ-master\scripts\rating\artifacts\codeforces\batch-5
```

`--contest-ids` 可代替 `--latest` 指定比赛。读取 `contest.list`、`contest.ratingChanges` 和 `contest.status`，限速为最多每 2.2 秒一个请求，原始响应本地缓存，重跑不重复下载。

实际获得 227413 条原始提交，清洗为 84890 条独立用户题目作答；31017 条具有已知赛前 Rating 的参赛记录、18403 名不同选手、32 道题。赛前能力使用 `contest.ratingChanges.oldRating`，`oldRating=0` 排除，未替换成假设 1400。正式时间内的单人 CONTESTANT、最终 TESTS / OK 才算通过；练习、虚拟、团队、仅编译失败和失效记录排除。部分参赛者最终被重分类为 OUT_OF_COMPETITION / SKIPPED：Rating 历史排名保留为 API 实际发布记录，作答标签不使用其失效提交。

公开 `contest.standings` 当前只接受不含其他参数的匿名 GET，实测其行数和名次与 Rating 变化不一致。因此不使用它作为完整比赛排名来源；排名使用官方 `contest.ratingChanges.rank`，通过结果来自完整提交。原始快照不复原过去重判前状态。

题目 IRT 按账号哈希分为约 60% 训练、20% 验证、20% 测试，同一账号所有作答留在同一分区。验证选择尺度，测试账号标签不参与训练或参数选择；这是已见题目对不同选手的通过预测，不是未知新题预测。第一批训练 50598 条、验证 16814 条、测试 17478 条。

比赛实验只校准赛前 Rating 差对应的胜率尺度。前 2 场保存为早期数据，2285/2288 验证选择尺度，2289 时间留出测试；每场随机固定抽样最多 5000 个成对比较，所有候选使用同一配对。这个实验没有训练 Elo 积分增减、新人系数或复刻 CF 官方新分。

| 实测指标 | 基线 | 选定模型 |
| --- | --- | --- |
| 题目 Log Loss | 题目训练通过率 0.22673 | IRT 0.21516 |
| 题目 Brier | 0.06136 | 0.06090 |
| 2289 成对排名 Log Loss | 原尺度 400：0.60553 | 验证选定尺度 800：0.52122 |

尺度 800 是 `[300,400,500,600,800]` 中验证最好的候选，位于搜索上限，尚未确定全局最优。题目模型输出为“有尝试的、已建立评级的 Div.2 选手在该时限内通过”的难度，不等于 CF 官方题目 Rating；本批 API 没有返回官方题目 difficulty 标签，未做官方分数误差比较。初级题估计碰到 0 下界时标 `BOUND_LIMITED`，不进入发布候选。

CF 产物在 `artifacts/codeforces/batch-5/`：`summary.json`、`problem-model.json`、`problem-ratings.csv`、`problem-evaluation.json`、`contest-probability-calibration.json` 与 `review.md`。41 项 Python 回归通过，包括使用真实 oldRating、首次参赛排除、最终测试通过检查、截断题目难度标记、用户留出不泄漏标签，以及最新比赛标签不影响验证选择。学校 OJ 或 CF 网站积分均未写回，现有 Java 积分更新公式未修改。

## 多场继续训练与一次导出（截至 2026-11-30）

比赛接口需要网站登录会话，单独的链接通常只返回页面外壳或 401。`export_contest_browser.js` 可由用户在已登录的 cdutetcoj.xyz 比赛页面开发者工具 Console 执行：复制整个文件内容，按提示填写原正式时长（分钟），自动读取比赛详情、全部提交分页与完整非打星榜单，下载一个 `hoj-rating-contest-<ID>.json`。

脚本只访问当前同站的已有读取接口。它使用当前登录令牌完成站内请求，输出不包含令牌、提交代码、IP、真名、头像或请求头，不修改题目、比赛、积分或权限。正式截止尚未到达或超过配置结束时间时停止导出；如果比赛延长用于补题，输入原时长，保留补题记录交给本地截止重建。接口配置显示封榜可能隐藏正赛数据时，不把该快照当作完整数据。部分服务器的比赛详情不公开赛后自动解封状态；此时需使用可确认完整性的服务端数据。导出期间分页总数或比赛配置变化会报错；后续本地导入仍做完整提交重放与榜单核对。

网页导出脚本已有语法检查、本地模拟验证，并已在后续校内比赛导入中完成实测（见下方 1250 / 1251 / 1258 / 1263 导入记录）。原先手动复制响应的路径仍可用。

收到文件后，本地命令为：

```powershell
python .\HOJ-master\scripts\rating\import_bundle.py `
  --bundle '你的JSON文件绝对路径'
```

`import_bundle.py` 先在临时目录保存原始页并完整重建榜单，通过校验后才替换原始数据和结果。输出在 `data/contest-<ID>/official/` 与 `artifacts/contest-<ID>/official/`。过滤、缺页、重复用户、截止错误、未完成判题和榜单不一致会报错，校验失败会保留上一次成功导入的文件。令牌无需提供给本地工具。

已有多场导入后，可连续训练：

```powershell
python .\HOJ-master\scripts\rating\train_series.py `
  --inputs .\HOJ-master\scripts\rating\data\contest-1258\official `
  --out .\HOJ-master\scripts\rating\artifacts\series
```

每新增一场，把其 `official` 目录追加到 `--inputs` 后面。重复比赛拒绝导入，模拟记录拒绝混入。工具按真实时间顺序重放已结束的早期比赛，只用当前比赛开始前已有的积分作为题目样本能力，重叠比赛不会泄漏尚未结束的结果。初始分 1400 仍是先验；导入历史未必完整，因此保留 `rating_assumed=true`，不自动把恢复积分宣称为真实测量能力。

一场或两场时执行难度拟合及历史积分重放，明确不进行比赛参数校准。至少三场时间不重叠的比赛时，按时间划分预热、验证、测试，并只用验证集选择参数，报告未来测试集结果。三场是运行划分的最低条件，实际效果需更多比赛与参赛者交叉覆盖。重叠比赛需要显式设计实验边界，自动路径不作参数选择。

题目正式训练使用默认 Elo 历史锚定，避免用在未来比赛选出的参数反算过去能力；完整数据最终拟合为 `fit-only`，不报告题目留出准确率。同一题跨比赛的全站身份尚未验证，因此各比赛 `cpid` 保持独立，不猜测合并。

截至 2026-11-30，已导入并验证 1250、1251、1258、1263 四场校内比赛：44 名不同选手、262 条有效作答、31 道有样本题；其中 130 条作答有先前比赛可用于 Elo 重放，132 条仍采用 1400 初始分先验。

最新的 1263 数据包在本地导入验证通过：原正式比赛时间为 2026-11-29 19:05–21:30（北京时间），24 名参赛者、229 条提交、60 个通过对、89 条有效作答，覆盖 10 道题。连续训练命令如下：

```powershell
python .\HOJ-master\scripts\rating\train_series.py `
  --inputs .\HOJ-master\scripts\rating\data\contest-1250\official `
           .\HOJ-master\scripts\rating\data\contest-1251\official `
           .\HOJ-master\scripts\rating\data\contest-1258\official `
           .\HOJ-master\scripts\rating\data\contest-1263\official `
  --out .\HOJ-master\scripts\rating\artifacts\series-4
```

固定默认比赛参数（1400 / 400 / 0.5 / 1 / 5）在 1251、1258、1263 三场后续比赛上的场均 Log Loss 为 **0.63405**，统一能力基线为 **0.69315**。这只是三场的初步回测，成对比较并非独立样本。

按时间切分后，只用 1251 选择的候选参数为 1400 / 500 / 0.25 / 1 / 5；在未参与选择的 1258、1263 留出比赛上，候选参数场均 Log Loss 为 **0.63632**，默认参数为 **0.59769**。因此候选参数未采用，Java 默认配置保持不变。单独看 1263，默认参数 Log Loss 为 **0.59229**、Brier 为 **0.19444**；候选参数分别为 **0.62949** 和 **0.21006**。

题目模型对 262 条作答进行全量拟合，未留出题目测试样本，`problem_evaluation` 为 `NOT_EVALUATED`；31 道题仍不能据此宣称已验证准确。1263 的 10 道题均为 `PROVISIONAL_ASSUMED_ABILITY`，没有题目被判为可发布。本轮产物标记 `publishable=false`，仅作为实验结果与后台观察材料，不代表正式评分验证通过。

## 算法原理与实现范围

本目录提供可运行的轻量模型：题目使用固定选手能力的 IRT / Rasch（1PL）模型；比赛沿用项目现有 CF 风格多人 Elo，通过时间回测选择参数。训练、回测、模拟数据和 Python 测试只依赖 Python 3.10+ 标准库；MySQL 只读导出另外需要 PyMySQL。

本版本默认评定个人编程题的完整 AC 难度与个人比赛积分。客观题猜测、OI 部分分、混合卷小题和团队赛需要各自的观测模型，当前数据库导出只选择已结算的个人 ACM 编程题。比赛校准可读取现有已结算站内比赛排名，包括混合赛；若目标赛制差异明显，应分别导出和回测。

## 已实现

- 根据作答前能力与完整作答结果训练每道题的难度，输出 JSON、CSV、估计区间与样本量。
- 同一选手同一题只保留首次作答；同场重复记录合并。只训练截止前已完成的会话，跨过截止的会话剔除。
- 新题使用先验；全过、全错和样本少的题目保留 `PROVISIONAL` 状态。
- 比赛参数采用独立预热、验证、测试时间段。只用验证结果选择参数，再报告测试结果；导出的 properties 文件是实验候选，不代表上线批准。
- Python 与 Java 使用相同的整数截断、全场修正、新人系数与强者修正。
- Java 后端从 `site.rating.*` 读取参数，缺省值与原算法一致，按比赛结束时间重放历史。
- MySQL 导出执行只读一致性事务，不读取提交代码、密码或密钥。

当前没有自动写回题目表。`problem-ratings.csv` 是待审阅结果；`contest-rating-experiment.properties` 是离线校准候选，仅供评估，不是待部署配置。模拟训练产物不能直接用作本站真实题目的评级。

## 一次跑通模拟训练

从仓库 Git 根目录运行，下面的 `demo` 数据全部是明确标记的模拟数据：

一条命令运行完整流程：

```powershell
.\HOJ-master\scripts\rating\run-demo.ps1
```

或分别运行：

```powershell
python .\HOJ-master\scripts\rating\generate_demo.py --out .\HOJ-master\scripts\rating\data\demo

python .\HOJ-master\scripts\rating\rating_model.py train `
  --events .\HOJ-master\scripts\rating\data\demo\events.csv `
  --cutoff 2026-01-21T00:00:00Z `
  --out .\HOJ-master\scripts\rating\artifacts\demo

python .\HOJ-master\scripts\rating\rating_model.py calibrate `
  --contests .\HOJ-master\scripts\rating\data\demo\contests.csv `
  --train-end 2026-01-11T00:00:00Z `
  --validation-end 2026-01-21T00:00:00Z `
  --out .\HOJ-master\scripts\rating\artifacts\demo

python .\HOJ-master\scripts\rating\rating_model.py predict `
  --model .\HOJ-master\scripts\rating\artifacts\demo\problem-model.json `
  --pid demo-task-08 --rating 1400

python -m unittest discover -s .\HOJ-master\scripts\rating -p 'test_*.py' -v
```

`data/`、`artifacts/` 和 Python 缓存已被本目录 `.gitignore` 排除。生成器固定随机种子，可用 `--seed` 更改。

`predict` 加载已训练 JSON 返回题目难度、预计通过概率、样本量与区间；未知题目返回先验和 `COLD_START`。模型与回测报告通过 `data_origin` 标记 `synthetic`、`mysql-snapshot` 或 `user-csv`。

## 少量真实公开提交的联调

`export_public.py` 从源码已有的公开题目、提交列表接口读取指定账号与题目，不依赖管理员登录。记录仅保存在已忽略的 `data/`。这条路径选取每人每题首条有效判题结果，排除仅编译/系统失败；它与完整比赛结束前是否 AC 的观测定义不同。

网站未提供作答前历史能力时，必须显式指定 `--assumed-rating` 并记录假设。输出 `rating_assumed=true`，训练结果强制 `PROVISIONAL_ASSUMED_ABILITY` 且不可进入发布候选。提交时间与抓取时间只作为快照边界，不声称是实际解题用时。

```powershell
python .\HOJ-master\scripts\rating\export_public.py `
  --base-url https://www.cdutetcoj.xyz `
  --username '你的答题账号' --problems KJZ-2101 L1-001 `
  --assumed-rating 1400 --out .\HOJ-master\scripts\rating\data\public

$ratingSnapshot = Get-Content -Raw .\HOJ-master\scripts\rating\data\public\export-metadata.json | ConvertFrom-Json
$ratingCutoff = ([DateTimeOffset]$ratingSnapshot.captured_at).ToString('o')
python .\HOJ-master\scripts\rating\rating_model.py train `
  --events .\HOJ-master\scripts\rating\data\public\events.csv `
  --context practice --cutoff $ratingCutoff --fit-only `
  --out .\HOJ-master\scripts\rating\artifacts\public
```

`--fit-only` 明确用于暂定拟合：允许没有留出测试记录，但不计算准确率，指标为 null，状态为 `NOT_EVALUATED`。普通 `train` 仍要求前后两个时间段，不允许用训练数据冒充测试结果。后续正式训练需要真实历史能力和一致观测窗口。

## 已登录页面复制的比赛榜单

将 `get-contest-rank` 的响应正文保存为 JSON，`import_rank.py` 校验完整分页、重复选手、名次连续性与隐藏结果，排除打星选手，并把并列名次转成占用位置的平均数：

```powershell
python .\HOJ-master\scripts\rating\import_rank.py `
  --rank .\HOJ-master\scripts\rating\data\contest-1258\rank.json `
  --contest-info .\HOJ-master\scripts\rating\data\contest-1258\contest-info.json `
  --cid 1258 --assumed-rating 1400 `
  --out .\HOJ-master\scripts\rating\artifacts\contest-1258
```

输出 `contest-rating-preview.csv`、`contest-preview.json` 与每题人数统计 `problem-stats.csv`。`--contest-info` 可选，提供比赛详情后检查 ID、起止时间、服务器快照时间与比赛状态；进行中的比赛仍可预览，但显式标记未完成、training_ready=false。这里只有统一假设的赛前积分，不替代正式结算；比赛时间、赛后提交范围和选手资格需另核实。单场试算不报告未来预测效果，也不进行比赛参数训练。榜单已经按人聚合，错误提交次数不会增加题目样本人数。

比赛被延长用于补题时，已知原正式时长可用下面的命令恢复有及时 AC 的选手成绩：

```powershell
python .\HOJ-master\scripts\rating\cutoff_rank.py `
  --rank .\HOJ-master\scripts\rating\data\contest-1258\rank.json `
  --contest-info .\HOJ-master\scripts\rating\data\contest-1258\contest-info.json `
  --cid 1258 --duration-seconds 9000 `
  --out .\HOJ-master\scripts\rating\artifacts\contest-1258
```

只计 `ACTime < 9000`；恰好截止的提交排除。输出 `cutoff-known-solvers.csv` 与 `cutoff-review.json`。按 HOJ 的 20 分钟罚时重建及时通过成绩；未通过题目的失败时间不在榜单聚合中，无法推断。只有晚 AC 的用户保留为参赛身份未知，完整原赛结算还需逐条提交。该命令不会据此计算正式积分或训练难度。

## 完整提交分页恢复原赛与真实作答训练

取得完整 `contest-submissions` 的所有分页后，`import_submissions.py` 校验 1–N 页、总记录数、提交号去重、同场比赛和题目序号映射。逐条提交先重放为延长榜单，AC 数、提交数、AC 前罚时错误与榜单核对通过，才按用户确认的原正式截止重放。榜单外账号按已提供排名群体排除；仅补题的账号不进入原赛群体。

MySQL 秒精度提交时间可能比榜单 `ACTime` 多 1 秒；工具只接受 0/1 秒差异，保留匹配首次 AC 的服务端 `ACTime` 作为准确罚时。若截止点有精度可能不明确的提交、未完成判题、分页或历史榜单不一致，明确报错，保留原始数据。没有把语言运行时间 `time` 当作参赛耗时。

本场完整命令：

```powershell
python .\HOJ-master\scripts\rating\import_submissions.py `
  --pages .\HOJ-master\scripts\rating\data\contest-1258\full-submissions-page-1.json `
          .\HOJ-master\scripts\rating\data\contest-1258\full-submissions-page-2.json `
          .\HOJ-master\scripts\rating\data\contest-1258\full-submissions-page-3.json `
  --rank .\HOJ-master\scripts\rating\data\contest-1258\rank.json `
  --contest-info .\HOJ-master\scripts\rating\data\contest-1258\contest-info.json `
  --official-cutoff .\HOJ-master\scripts\rating\data\contest-1258\official-cutoff.json `
  --cid 1258 --assumed-rating 1400 `
  --data-out .\HOJ-master\scripts\rating\data\contest-1258\official `
  --out .\HOJ-master\scripts\rating\artifacts\contest-1258\official

python .\HOJ-master\scripts\rating\rating_model.py train `
  --events .\HOJ-master\scripts\rating\data\contest-1258\official\events.csv `
  --context contest --cutoff 2026-11-22T13:30:00+00:00 --fit-only `
  --out .\HOJ-master\scripts\rating\artifacts\contest-1258\official\model
```

导出 `events.csv`（每人每题一个样本）与 `contests.csv`（截止时的名次）；题目 ID 使用 `contest:<cid>:cpid:<cpid>`，不把 API 隐藏的全站 pid 猜成 cpid。有效失败按 WA/PE/TLE/MLE/RE/部分通过统计，完整 AC 取 1，仅编译/系统失败不成为难度试验。未尝试的题目不当作失败。

本场已实际合并 236 条唯一提交。25 人延长榜单对应 221 次提交，另外 15 条为榜单外账号；原正式时段保留 24 人、180 次提交、50 个通过对，合并成 75 个有效作答样本。26 项回归通过。8 道有样本题完成真实结果、假设能力的暂定拟合；H 无原赛样本，未评级。没有从本场赛后积分反推赛前能力，没有准确率报告，没有网站写回。长期校准仍需多场历史比赛和实际赛前能力。

## 题目模型的含义

$$P(AC\mid R,D)=\frac{1}{1+10^{(D-R)/s}}$$

`R` 是会话开始前已结算的选手积分，`D` 是待训练的题目难度，`s` 默认 400。同一尺度下，能力与难度相等表示预计通过率 50%。训练最小化二项交叉熵，加上以先验为中心的高斯惩罚，使用单调梯度二分求解。固定 `R` 锚定尺度，避免选手能力与题目难度整体平移而无法识别。

每道题约一个浮点参数，无需 GPU。默认先验 1400、标准差 400；可通过 `--prior-rating`、`--prior-sd` 和 `--scale` 修改。`--priors` 接受 `pid,rating` 文件，用于训练截止前已知、且与本站同尺度的人工评级。各平台积分需要先校准，不能直接混用。

估计区间根据 MAP 点的曲率计算，是**给定选手能力与独立观测假设后的局部后验近似区间**，尚未计入选手积分估计误差和同场相关性。发布候选门槛为：非模拟数据、未使用假定能力、经过留出评估，且至少有 30 个不同选手、既有通过也有未通过、95% 区间宽度不超过 500、估计不在边界。模拟数据、仅拟合或使用假定能力时，JSON 和 CSV 都将 `publishable` 标为 `false`；其他情况下该字段只表示满足候选门槛。

结果描述的是“已尝试选手在该作答条件下的完整 AC 难度”。未提交题目不会当作失败，题目选择和作答时长会影响估计。首版不混合练习与比赛；手工 CSV 可用 `--context practice` 另训练习模型，并自行固定练习观测窗口。

## 输入格式

`events.csv` 一行对应用户、题目、作答会话：

| 字段 | 含义 |
| --- | --- |
| `uid` | 选手标识；可一致匿名化 |
| `pid` | 题目标识 |
| `session_id` | 同场比赛或固定练习窗口标识 |
| `started_at` / `ended_at` | 带时区的开始、结束时间，例如 `2026-01-01T08:00:00+08:00` |
| `rating_at_start` | 开始前的已结算能力分，不得使用当前个人总分代替历史分 |
| `solved` | 会话结束前完整 AC 为 1，有有效作答但未完整 AC 为 0 |
| `context` | `contest` 或 `practice` |

同一 `uid,pid,session_id` 的多行合并为一次，结果取是否曾 AC；冲突的时间或能力值报错。之后只保留同一 `uid,pid` 最早的会话。

`contests.csv` 一行对应一名选手的最终比赛名次：

| 字段 | 含义 |
| --- | --- |
| `cid` / `uid` | 比赛、选手标识 |
| `started_at` / `ended_at` | 带时区的比赛时间 |
| `place` | 排除不计分人员后的连续名次；并列第 1、2 名必须都填 1.5 |

比赛规模至少两人，重复选手和不规范并列名次会报错。数据须已结算、解封榜且完成重判。CSV 不使用已有的未来积分来预测历史结果。

## 从本地 HOJ 只读导出

安装导出依赖：

```powershell
python -m pip install -r .\HOJ-master\scripts\rating\requirements.txt
```

连接信息通过 `HOJ_RATING_DB_HOST`、`HOJ_RATING_DB_PORT`、`HOJ_RATING_DB_NAME`、`HOJ_RATING_DB_USER`、`HOJ_RATING_DB_PASSWORD` 环境变量读取。地址、端口、库名默认分别是 `127.0.0.1`、`13306`、`hoj`；用户名和密码没有默认值。下面会在终端输入用户名和隐藏的密码，密码不进入脚本或命令历史：

```powershell
$env:HOJ_RATING_DB_USER = Read-Host '数据库用户名'
$ratingDbPassword = Read-Host '数据库密码' -AsSecureString
$ratingDbCredential = [System.Net.NetworkCredential]::new('', $ratingDbPassword)
$env:HOJ_RATING_DB_PASSWORD = $ratingDbCredential.Password
try {
  python .\HOJ-master\scripts\rating\export_mysql.py `
    --as-of 2026-11-23T23:59:59+08:00 `
    --db-utc-offset 8 `
    --out .\HOJ-master\scripts\rating\data\local
} finally {
  Remove-Item Env:HOJ_RATING_DB_PASSWORD -ErrorAction SilentlyContinue
}
```

将 `--as-of` 改为真实数据截止点；`--db-utc-offset` 是数据库 `DATETIME` 原本采用的时区偏移。导出得到 `events.csv`、`contests.csv`、`export-metadata.json`。若比赛从未结算，文件可能为空；先查看行数和现有比赛积分记录。

题目导出仅使用有本站结算记录的个人 ACM 编程提交，排除出题者、团队、混合卷、仅编译失败、系统失败和待评测结果；非 AC 的有效结果作为未完整 AC。选手开始能力使用开始前最后一次结算分，无历史者使用 `--initial-rating`。若线上改过初始分，应指定一致值。

导出基于当前重判后的完整历史；当前表没有保存“当时尚未知晓的重判前状态”。历史回测不能据此复原每个过去时刻的真实知识状态。持续保存原始导出快照才能做后续前瞻验证。

真实 CSV 训练和回测时，沿用上面的命令，改文件路径与时间边界即可。题目必须同时有截止前训练和截止后测试会话；比赛必须有预热、完整验证和后续测试比赛。缺少任何一段会明确报错，不输出虚假的验证分数。

## 比赛参数与 Java 接入

默认参数：

```properties
site.rating.initial-rating=1400
site.rating.scale=400
site.rating.learning-rate=0.5
site.rating.newcomer-multiplier=1.0
site.rating.newcomer-contests=5
```

候选默认搜索 `scale=[300,400,500]`、`learning-rate=[0.25,0.5]`、`newcomer-multiplier=[1,1.5]`，可通过命令行覆盖。优化目标为验证比赛的平均成对排名 Log Loss，避免大比赛单纯以更多配对主导选择。每场最多均匀抽样 2000 个配对；报告同时给出 Brier 与归一化预期名次误差。配对结果互相关联，不是独立样本。

比赛开始时做预测，只使用此时已结束比赛的积分；比赛结束时按当前已结算积分更新，与 Java `SiteRatingManager.rebuild()` 的结束时间、比赛 ID 顺序一致。重叠比赛和同一结束时刻均确定性重放。校准不会读取测试结果选参数，默认模型始终是候选之一。

离线校准会写出 `contest-rating-experiment.properties`，文件头明确标记为实验候选。它不会生成或覆盖生产配置；必须先单独审查留出集结果与业务影响，再由维护者决定是否把参数手动写入后端 `site.rating.*` 配置。当前校内四场示例中候选在留出集 Log Loss（0.63632）差于默认（0.59769），因此不应将该候选部署。本工具不会改生产配置或更新运行中的数据库。

## 检查范围

Python 回归覆盖已知难度恢复、极端概率、全过/全错、去重、跨截止会话剔除、并列名次、新人系数、重叠比赛与验证/测试隔离；若有 JDK，额外编译 Java 8 目标的真实 `SiteRatingCalculator`，随机比较 Python/Java 输出。

Java 定向回归（共 16 项：`SiteRatingCalculatorTest` 6 项、`SiteRatingManagerTest` 6 项、`SiteRatingPredictionManagerTest` 4 项）：

```powershell
mvn -f .\HOJ-master\hoj-springboot\pom.xml -pl DataBackup -am test `
  '-DskipTests=false' `
  '-Dtest=SiteRatingCalculatorTest,SiteRatingManagerTest,SiteRatingPredictionManagerTest' `
  '-Dsurefire.failIfNoSpecifiedTests=false'
```

使用现代 JDK 且旧 Lombok 不兼容时，可在这条测试命令追加 `'-Dlombok.version=1.18.46' '-Dmaven.compiler.release=8'`，不会修改项目依赖默认值。

在现代 JDK 上需要显式启用注解处理并临时调用新版编译插件的完整命令示例：

```powershell
mvn -f .\HOJ-master\hoj-springboot\pom.xml -pl DataBackup -am `
  org.apache.maven.plugins:maven-compiler-plugin:3.14.1:compile `
  org.apache.maven.plugins:maven-resources-plugin:3.3.1:testResources `
  org.apache.maven.plugins:maven-compiler-plugin:3.14.1:testCompile `
  org.apache.maven.plugins:maven-surefire-plugin:3.0.0-M6:test `
  '-DskipTests=false' '-Dtest=SiteRatingCalculatorTest,SiteRatingManagerTest,SiteRatingPredictionManagerTest' `
  '-Dsurefire.failIfNoSpecifiedTests=false' '-Dlombok.version=1.18.46' `
  '-Dmaven.compiler.release=8' '-Dmaven.compiler.proc=full'
```

## 本次原型验证（2026-11-23）

- 当时 Python 10 项回归通过，其中包含真实 Java 8 目标编译和 12 组随机参数输出对照（当前已扩展至 12 个 `test_*.py` 共 89 个测试方法）。
- 当时 Java `SiteRatingCalculatorTest` 5 项、`SiteRatingManagerTest` 6 项，共 11 项通过（当前已扩展至含 `SiteRatingPredictionManagerTest` 在内的 16 项）。
- 固定种子模拟数据：16 题、120 名模拟选手、1920 条题目观测，题目训练 1280 条、时间留出测试 640 条；30 场模拟比赛按 10/10/10 划分预热、验证、测试。
- 题目模拟测试 Log Loss：统一先验 0.73099，训练模型 0.33462；Brier：0.25738 → 0.10436。
- 比赛模拟测试平均 Log Loss：现有默认参数 0.43742，验证选择参数 0.41807。选择为 scale=500、learning-rate=0.5、newcomer-multiplier=1.5、newcomer-contests=5。
- 这些数值证明模拟流程能执行，未验证本站用户数据上的效果。真实数据训练、MySQL 导出、服务部署和题目评级写回：未执行。

后续已补充赛中 Rating 变动预测接口（`SiteRatingPredictionManager` / `GET /api/rating/contests/{cid}/predict`）以及前端统一比赛榜（`/rank/contest`、`SiteRank.vue`、`ContestRatingBanner.vue`）；仍可基于真实回测扩展题面/标签回归作为新题先验、按赛制区分模型，以及保存算法版本与历史快照。
