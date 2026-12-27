# 薄弱知识点补题规划（Weak-Topic Practice Plan）

适用场景：结合个人 DAG 技能树熟练度与历史复盘笔记，生成 7 天可执行的查漏补缺计划。若使用 **ADMIN 权限 Token**（教练/队长），还可先调用 `hoj_admin_cohort_weakness` 做集训队整体短板对齐。

## 直接复制给 Agent 的 Prompt

```text
请使用 HOJ MCP 工具为我制定未来 7 天的薄弱知识点补题计划：

1. 调用 `hoj_get_skill_tree` 读取各领域节点的熟练度（0–100）、状态（MASTERED / RECOMMENDED / IN_PROGRESS / LOCKED）及前置依赖。
2. 调用 `hoj_list_review_notes`（limit=20）回顾我最近记录的卡点标签与已复盘知识点。
3. （可选，仅限教练使用 ADMIN Token）调用 `hoj_admin_cohort_weakness` 获取集训队共性薄弱方向；若当前 Token 为 STUDENT 或返回 403，请直接跳过并仅基于个人数据规划。
4. 选出 2–3 个“前置条件已满足、但熟练度偏低或近期反复出错”的核心知识点，分别调用 `hoj_search_knowledge`（topK=3）匹配站内 OI-Wiki 讲义，再调用 `hoj_list_trd` 标记可复用的共享模板。
5. 输出 7 天可执行计划（表格形式）：
   - 每天固定 60–90 分钟：前 20 分钟精读讲义 + 默写关键模板，中间 40 分钟完成 1–2 道推荐题，最后 15 分钟写复盘笔记；
   - 明确每天对应的技能树节点、站内讲义标题、推荐训练目标与验收标准（如“独立手写模板并在 30 分钟内 AC，零溢出/边界失误”）。
6. 询问我是否需要调用 `hoj_create_review_note` 把这份 7 天计划作为 `#学习计划` 置顶备忘保存到 HOJ 时间线。
```
