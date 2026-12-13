# g211 tick 预算用例偶发假红（工单 265）

## 现象

`ResidentTickBudgetGameTest`（g211）偶发失败，报错固定为：

```
读 tick 时间：量的时候真身应还在 64，实际 63
```

但同一 run 里 tick 时间是好的。所以这不是「tick 变慢」，是计数断言先红了。

## 根因

该用例的语义是**tick 预算**（`MAX_MEAN_MS = 30.0d`），不是「64 只真身一只都不许死」。

原写法在等待 140 tick 之后，用 `present == COUNT` 做前置断言。这 140 tick 里世界在随机演化，
真身会被打死；一死就 `present = 63`，断言先红，tick 时间根本没被读到。
于是「随机死亡」被冒充成「tick 预算超标」。

实测该用例本身很宽裕：绿跑 `mean=2.60ms max=7.04ms`，离 30ms 上限差一个数量级。
说明阈值不是问题，判定维度错位才是。

## 定论与改法

保持 20 tick 处的严格计数，把 140 tick 处拆成两件事：**人少了** 与 **tick 变慢**。

| 位置 | 判定 |
|---|---|
| 召唤后 20 tick | `present != COUNT` 立刻红。摆完 20 tick 就少人，说明 summon 本身有问题，是真 bug |
| 再来 140 tick 后 | `present < COUNT * 9 / 10`（57）立刻红；57~63 之间按缺的 ID 补摆，等 100 tick 重读再量 |

两条取值理由：

- **90% 下限而不是补到 64**：补摆本身要有底。低于 90%（剩不到 57）说明不是零星随机死亡，
  而是召唤或实体保留出了真问题，该红。只有零星损耗才值得补。
- **补摆后等 100 tick**：`getTickTimesNanos()` 是滚动 **100 tick** 窗口。补摆改变了样本群体，
  窗口要重新装满 100 tick 之后的数字才代表新群体。

补摆按**缺的 ID** 逐个 `summonOwn`，已存在的不重召——重召会复制幸存者，把计数弄成 128。

## 红线

`MAX_MEAN_MS = 30.0d` 不动；`COUNT` 不减少；用例不删、不拆、不改名、不加 ignore / `required=false`；
`src/main/` 一行不动。改动只在 `gametest/ResidentTickBudgetGameTest.java`。

## 已知限制

这条用例仍受世界随机演化影响，改动只是让它不再把随机死亡当成 tick 预算超标。

## 反向证明状态

严格反向证明（`MIN_PRESENT = COUNT` 且跳过补摆）在 `YuMo-233/item265-reverse-proof` 上跑过两次，
两次都是 `present=64 expected=64`、严格分支从未触发，因此**连续两次绿**。
按判定规则，该反向证据为**不确定**，不是「已证明」——还缺一次真红。
缺红的原因：要触发需要这 140 tick 里恰好死掉 1~7 只，概率不高。

## 指针

- PR：https://github.com/YuMo-233/worldbox/pull/129
- 交付 CI：512 / 1024 两档均 `All 136 required tests passed` + `GAME TESTS COMPLETE`
- 相关：同批 `creature_walks_and_turns` 抖动见 267，成因不同（断言构造，非产品缺陷）
