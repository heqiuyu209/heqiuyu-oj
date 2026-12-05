---
AIGC:
    Label: "1"
    ContentProducer: 001191440300708461136T1XGW3
    ProduceID: 82fdf17faf4e6add2f17f1ee6bc91211_97018a52ef3011f1961f525400f8a581
    ReservedCode1: vj6PA4dPgIZ+8wD7WArZnUYpegRclJ1DFJA3sKWA7w5wEnrp8fAbnqJ2MNndLlhk4Y2S5RyQw0JK8ghfkiSLmYmrW7TXfCb16vYAbYLuVJROBQ50Tc8f/1FgEPTTtGdq00t/hjrAVP03ZM9yoO5ZyrezMaGn4aeCFiFsQu0cztmtp6OPugMtmOhgdDU=
    ContentPropagator: 001191440300708461136T1XGW3
    PropagateID: 82fdf17faf4e6add2f17f1ee6bc91211_97018a52ef3011f1961f525400f8a581
    ReservedCode2: vj6PA4dPgIZ+8wD7WArZnUYpegRclJ1DFJA3sKWA7w5wEnrp8fAbnqJ2MNndLlhk4Y2S5RyQw0JK8ghfkiSLmYmrW7TXfCb16vYAbYLuVJROBQ50Tc8f/1FgEPTTtGdq00t/hjrAVP03ZM9yoO5ZyrezMaGn4aeCFiFsQu0cztmtp6OPugMtmOhgdDU=
---

# 读路径设计（续学入口）

> 配套 `DECISIONS.md` D16/D17、`schema.sql`
> 目标：学生点「继续」后，一次点击拿到正确入口，不需要二次选择。

---

## 一、接口契约

```
POST /api/learning/resume
入参：{ uid（登录态注入）, targetKind?, targetId? }   -- 可选，用于「改在这题继续」
出参：{
  target: { kind, id, title, available: OK|NOT_FOUND|NO_AUTH|GROUP_ONLY },
  lastAction: { ref, eventAt } | null,
  liveStatus: { submitId, status, submitTime } | null,
  claims: [ { slot: 1|2, claimId, title, state, coverage, reviewAt } ],  -- 首版恒为空数组
  degraded: false | "STALE_TARGET" | "EVIDENCE_CHANGED"
}
```

**只读约束（D16）**：本接口不得调用 `LearningAccountTasks` 的列表读取路径（那里会写进度事件）。
唯一允许的写入是 `state=STALE_TARGET` 的标记，且必须在独立短事务中、幂等执行（见第四节）。

---

## 二、首版流程（零模型调用）

```
resume(uid, targetKind?, targetId?):
  # 1. 读续学行（主键读，1 次）
  row = SELECT target_kind, target_id, last_action_ref, resume_epoch, state
        FROM study_resume WHERE uid = :uid          # P95 预算 5ms

  # 2. 若显式传了 target，以传入为准（「改在这题继续」，不走恢复）
  kind, id = (targetKind, targetId) if targetKind else (row.kind, row.id)
  if kind is null: return EMPTY_CARD

  # 3. 按目标类型取当前可见性 + 最新状态
  if kind == 1:
      r = queryProblemCard(uid, id)               # 见下，1 次
  else:
      r = queryTaskCard(uid, id)                  # 待办，1 次

  # 4. 可见性分流（必须四种可区分，不能统一成「找不到」）
  switch r.visibility:
    NOT_FOUND   -> return CARD(available=NOT_FOUND, target=null)
    NO_AUTH     -> return CARD(available=NO_AUTH)    # 提示无权，不写 STALE
    GROUP_ONLY  -> return CARD(available=GROUP_ONLY) # 提示这是团队赛题
    OK          -> continue

  # 5. 标记失效目标（幂等、短事务、不进主路径事务）
  if targetKind is null and r.mismatch:
      try CAS(state 10 -> 20) where uid and resume_epoch = row.resume_epoch
      # 失败即已被人改过，忽略

  # 6. 组装
  return CARD(...claims=[])


queryProblemCard(uid, pid):
  # 用派生表把 p 与最新 judge 分开，保证 p 一定有一行
  SELECT p.id, p.title,
         CASE WHEN p.id IS NULL            THEN 'NOT_FOUND'
              WHEN p.auth <> 1             THEN 'NO_AUTH'
              WHEN p.gid IS NOT NULL
                OR COALESCE(p.is_group,0)=1 THEN 'GROUP_ONLY'
              ELSE 'OK' END AS visibility,
         j.submit_id, j.status, j.submit_time
  FROM  problem p
  LEFT JOIN (
        SELECT pid, submit_id, status, submit_time
        FROM   judge
        WHERE  uid = :uid AND pid = :pid AND cid = 0
               AND gid IS NULL AND paper_run_id IS NULL
               AND COALESCE(judger,'') <> 'CodeforcesSync'
        ORDER  BY submit_time DESC, submit_id DESC
        LIMIT  1
  ) j ON j.pid = p.id
  WHERE p.id = :pid                          # 1 行，派生表内已限 1 条
```

**为什么改写成派生表**：原写法把 `p.auth = 1 AND p.gid IS NULL` 放在 WHERE 里，三种失败会全部塌成「0 行」，前端拿到的是空对象，学生和运维都分不清原因。

---

## 三、语义阶段扩展（首版不启用）

```
# 在第二步之后、组装之前插入，最多 2 条业务 SQL

# 3a. 候选查询（一次拿两条槽位的最多 6+6 条，去重后按槽位取）
cands = SELECT id, scope_kind, scope_ref, status, title, version, event_at, next_review_at
        FROM   learning_claim
        WHERE  uid = :uid
          AND  status IN (10,20,30,40,50)          # 未解决集合
          AND  ( (scope_kind = 2 AND scope_ref = :pid)          # 槽位一：本题
              OR (scope_kind IN (1,3) AND scope_ref IN :topicIds) # 槽位一：专题
              OR (next_review_at IS NOT NULL AND next_review_at <= NOW()) )  # 槽位二
        ORDER BY (scope_ref = :pid) DESC, event_at DESC, id DESC
        LIMIT 12                                    # 两条路径合并后的候选上限

# 3b. 批量证据校验（1 次，不是每条一次）
verified = SELECT claim_id, MAX(verdict_revision) AS ev_rev
           FROM   learning_claim_evidence
           WHERE  claim_id IN :candIds AND evidence_kind IN (1,2)
           GROUP  BY claim_id
# 对每条候选：若 evidence 实际版本 > 记录时版本 → 标 EVIDENCE_CHANGED，不进卡

# 3c. 槽位分配（关键：先定槽位再排序，避免同一 claim 进两个槽位）
slot1 = 排序(候选中 status≠到期复验, 按 本题关联 → 专题 → event_at DESC → id)  取 1
slot2 = 排序(候选中 next_review_at<=NOW() 且 id ∉ slot1, 按 review_at ASC → event_at ASC → id) 取 1
# 同一 claim 同时满足两槽 → 只进 slot1，slot2 顺延次优候选（D17 补充规则）

# 3d. 写展示回执（异步，失败不阻断）
INSERT INTO learning_claim_display (...) VALUES (...)
ON DUPLICATE KEY UPDATE last_shown_at=NOW(), shown_count=shown_count+1;
```

---

## 四、失效目标标记的边界

| 场景 | 动作 | 事务 |
|---|---|---|
| 目标仍存在，只是自己没权限 | 只返回 `NO_AUTH` | 不写库 |
| 目标是团队赛题 | 只返回 `GROUP_ONLY` | 不写库 |
| 目标已被删除 | CAS `state 10→20`（STALE） | 独立短事务，允许失败静默 |
| 学生切换目标 | `resume_epoch+1`，新目标覆盖 | 与切换动作同事务 |
| 学生主动清除 | `state=30`，保留行用于审计 | 与清除动作同事务 |
| 旧回包到达 | `WHERE resume_epoch=? AND last_action_seq < ?` 拒绝 | 写入方负责 |

**为什么 `resume_epoch` 不够**：epoch 只能挡住「切换/清除后」的旧回包。同一自习内两次回包乱序时 epoch 相同，依然会覆盖。**必须叠加 `last_action_seq` 的 CAS**——这正是第五轮补的那一行，别在实现时省掉。

---

## 五、性能预算

| 阶段 | 首版 | 语义阶段 |
|---|---|---|
| 业务 SQL 条数 | 2 | ≤4（+鉴权另计） |
| P95 目标（含鉴权、连接池等待、组装） | 150 ms | 200 ms |
| 主库读 | 全部 | 当前核验读主库，历史读副本 |

压测口径：课堂集中访问 + 批量重判放同一轮，看提交 P95、锁等待、队列最老事件年龄。

---

## 六、纸面走查（实现前必须逐条跑过）

1. 三道题复现同源 → 合并 → 拆开：引用是否完整找回？
2. WA 95 分钟记录 → 120 分钟重判 AC → 学生已按建议练两小时：提示是否发出、指标怎么记？
3. 学生半年后重登：展示明细已过期，卡片显示什么？（期望：「最近可核实的是 X 日练习，本次卡点需复验」）
4. 学生清除自习 → 旧回包到达：是否被 `resume_epoch` 挡住？
5. 一条 claim 同时命中两槽：是否只出现一次、且槽位二顺延？

以上五条在纸上跑通再写代码，成本几小时，省两周返工。
*（内容由AI生成，仅供参考）*
