# 升 yumoai 1.1.4（计划正文参数级清洗）交付报告

## 顶部

> 范围：worldbox 依赖升到 yumoai 1.1.4（PR #13「计划正文再清洗」），并加一条单测把「玩家看到的计划卡正文干净」钉死。
> 验收：G276 ~ G279（见 `GATES.md` 末尾）。
> 分支：`YuMo-233/item120-yumoai-114`。PR：https://github.com/YuMo-233/worldbox/pull/29

## 一句话

1.1.3 只洗工具名和字段名，`toPolityId=2`、`{"kind":"declare_war"}`、反引号包名字这些会原样印到计划卡上。
1.1.4 补了参数级清洗，worldbox 这边只做了版本号升级 + 一条对照测试，业务代码照旧一行没动。

## 改动清单

| 文件 | 改动 |
|---|---|
| `build.gradle:198` | `com.yumo233:yumoai:1.1.3` → `1.1.4` |
| `.github/workflows/build.yml` | `YUMOAI_REF: 309026e…` → `f6ae195b08e170f0be8edf3f63e335a16477e633`（yumoai PR #13 合并提交，`gh api …/commits/f6ae195` 确认标题「Merge pull request #13 … 计划正文再清洗」）；第 88、135 行制品检查路径 → `~/.m2/repository/com/yumo233/yumoai/1.1.4/`；env 块注释同步说明这个 ref |
| `src/test/java/com/yumo233/yumoai/ui/PlanCardBodyTest.java` | 新增 1 条：`planCardBodyDropsParametersJsonAndBackticks` |
| `GATES.md` | 追加 G276 ~ G279 |
| `docs/reports/item120-yumoai-114.md` | 本报告 |

## 单测：它到底断言了什么

坏计划（模型真会交出来的形状）走一遍 `AiPlan.parse`：

```json
{"summary":"对 `赤岩王国` 宣战，toPolityId=2",
 "risk":"kind=declare_war 不可逆",
 "steps":[
   {"title":"派 1 号军队去打 2 号城","detail":"order_army armyId=1 targetCityId=2"},
   {"title":"把 `1 号军队` 送去 #2","detail":"{\" \":\" \",\" \":2}"},
   {"title":"发一封战书","detail":"send_mail(toPolityId=2, kind=declare_war)"}]}
```

断言两层：

1. **数据层**：`summary`、`risk`、每一步的 `title` 与 `detail` 都不含 `=`、`{`、`}`、`":` 和反引号。
2. **渲染层**：把 `PlanCard.summaryHtml` + `chainHtml` + `riskHtml` 三段拼起来，剥 HTML 标签、解开 `&quot;`/`&#34;` 等实体，玩家真正读到的文字同样不含这些；同时「派 1 号军队去打 2 号城」「对 赤岩王国 宣战」「不可逆」必须原样保留（清洗不能把人话吃掉）。

测试放在 `com.yumo233.yumoai.ui` 包里是同一条理由：`PlanCard` 是包私有类，`worldbox` 侧调不到这三段渲染。被测物是 yumoai 的 jar。

## 红绿对照（这条测试有没有牙）

| 坐标 | 结果 |
|---|---|
| 1.1.4 | `planCardBodyDropsParametersJsonAndBackticks() PASSED`，`BUILD SUCCESSFUL in 17s` |
| 临时改回 1.1.3 | `FAILED`：`summary 不该出现「=」：对 赤岩王国 宣战，toPolityId=2 ==> expected: <false> but was: <true>`（`PlanCardBodyTest.java:65` / `:41`），跑完立刻改回 1.1.4 |

同一份坏计划直接调 `PlanCard` 三段渲染做过的对照（剥标签解实体后的可见正文）：

- 1.1.3：含 `=`、`{`、`}`、`":`
- 1.1.4：一个都没有；两边人话都在

## 读数

```
$ ./gradlew build test --console=plain
XML=62 tests=427 failures=0 errors=0 skipped=0
$ ./gradlew build → build/libs/worldbox-1.0.0.jar（1088398 字节）
```

新增单测：`com.yumo233.yumoai.ui.PlanCardBodyTest#planCardBodyDropsParametersJsonAndBackticks`。

## 没做 / 注意事项

- 按任务要求没起客户端，1.1.4 的观感与点击链路没验。
- 本机第一次连跑 `build test` 时 `SandboxSimTest > perf()` 红了一次（`平均 tick() 3.79 ms… < 2ms`），单跑该用例与再跑全量都绿，是计时抖动不是回归，G278 里写了怎么复现。
- `PlanText` 仍会留下逗号、`(` `)` 这类残余（`set_city_policy cityIds=[1,4,7] policy=muster` 洗完剩 `4,7`），不在本次断言的禁用字符集里；要连这个一起治只能改 yumoai。
- CI：PR #29，run 47877912895（head 15f50dc）`success`，`build` 57s / `game-test` 3m25s；
  文档提交（head 818cad3）后的 run 47879525795 也 `success`（`build` 56s / `game-test` 4m9s）。
