# 错题归因与模板沉淀（Wrong Submission Attribution）

适用场景：针对近期反复 WA / TLE / RE / MLE 的题目做根因分类，区分“算法思路缺失”“实现边界 bug”“语言/IO/溢出陷阱”，并把可复用代码模板沉淀到个人 TRD 模板库。

## 直接复制给 Agent 的 Prompt

```text
请使用 HOJ MCP 工具帮我做一次近期错题归因与模板沉淀（只分析已结束练习，不猜测隐藏测试数据）：

1. 调用 `hoj_list_my_submissions`（limit=40），统计 WA / TLE / MLE / RE / CE 的分布，挑出同一题提交 >= 2 次或跨题重复出现的错误模式。
2. 对代表题目调用 `hoj_get_problem` 检查数据范围（是否超 `int` / 需 `long long` / 需 `1e5` 级快读 / 递归深度风险）与知识点标签。
3. 调用 `hoj_search_knowledge` 检索对应的站内讲义易错点，调用 `hoj_list_trd` 检查我个人与集训队共享 TRD 中是否已有相关模板。
4. 按以下 5 类输出根因归因表：
   - 思路建模错误（选错算法/贪心不可证明）
   - 边界与特判（n=1、空集合、下标从 0/1、二分死循环）
   - 数值溢出与精度（int 乘积、取模负数、浮点误差）
   - 复杂度/常数超限（IO 未解绑、重复建图、忘记清零）
   - 模板/语法失误（API 误用、初始化顺序）
5. 行动沉淀：
   - 调用 `hoj_create_review_note` 生成 1 条“本周高频错因清单”总结笔记（带 `#错题归因` 标签与 `@problem:<PID>` 引用）；
   - 若发现某类算法我个人 TRD 尚无可靠模板，先给我展示简洁 C++17 / Python3 / Java 核心模板草案与复杂度、注意事项，得到我确认后再调用 `hoj_create_trd`（scope=`PERSONAL`）入库。
```
