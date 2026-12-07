# yumoai 依赖升到 1.1.3 + 计划卡验证 交付报告

## 顶部

> 范围：worldbox 的依赖坐标与 CI 检出 ref 对齐到 yumoai 1.1.3（PR #12「聊天显示工具记录 + 计划面板改版」），
> 并静态验证计划卡（节点链 + 人话清洗 + 三按钮详情页）在 worldbox 里能走通。
> 验收：G270 ~ G275（见 `GATES.md` 末尾「Item 120」段）。
> 分支：`YuMo-233/item120-yumoai-113`。PR：https://github.com/YuMo-233/worldbox/pull/27

## 一句话

坐标 `1.1.2 → 1.1.3`、CI 检出 ref `36bc176… → 309026e…`、两个 job 的制品检查路径跟着换成 `1.1.3/`；
worldbox 侧**一行业务代码没改**——计划卡、节点链、人话清洗全在 yumoai 里，worldbox 只是把它当依赖升级。
本波新增 7 条单测钉住「玩家看到的计划卡长什么样」：正文不漏工具名、节点链顺序对、详情页三个按钮是中文。

## 改动清单（文件级）

| 文件 | 改动 |
|---|---|
| `build.gradle:198` | `implementation "com.yumo233:yumoai:1.1.2"` → `"com.yumo233:yumoai:1.1.3"` |
| `.github/workflows/build.yml` | `YUMOAI_REF: 36bc176…` → `309026ef929cb8f9d0ef481811c2a340796cfdc8`（yumoai PR #12 合并提交）；env 块注释改写成「聊天显示工具记录 + 计划面板改版（PR #12）」并注明与 1.1.3 对齐；第 88、135 行制品检查路径 `…/yumoai/1.1.2/` → `…/yumoai/1.1.3/` |
| `src/test/java/com/yumo233/worldbox/advisor/PlanHumanTextTest.java` | 新增 2 条：`PlanText.clean` 洗工具名；`AiPlan.parse` 全正文无工具名/字段名/snake_case |
| `src/test/java/com/yumo233/worldbox/advisor/PlanCardPageTest.java` | 新增 2 条：聊天页有计划卡容器；详情页有三个中文按钮（从依赖 jar 读 HTML） |
| `src/test/java/com/yumo233/yumoai/ui/PlanCardChainTest.java` | 新增 3 条：`connector` 标签；`chainHtml` 节点顺序与箭头数；`previewChainHtml` 折叠 |
| `GATES.md` | 末尾追加 G270 ~ G275 |
| `docs/reports/item120-yumoai-113.md` | 本报告 |

## 1.1.3 带来什么（与 worldbox 相关的只看这几处）

以 1.1.3 jar 为准（本地 `D:/app/yumoai` 源码落后于 jar，`javap` 与 jar 内资源是唯一可信来源）：

| 新增物 | 形态 | worldbox 是否要动 |
|---|---|---|
| `com.yumo233.yumoai.plan.PlanText#clean(String)` | public static，纯函数 | 不用动，`AiPlan.parse` 里已经调用（summary / steps[].title / steps[].detail / risk 四处） |
| `com.yumo233.yumoai.ui.PlanCard` | **包私有** Ui 类，`show/confirm/cancel/clear/chainHtml/previewChainHtml/connector` | 不用动，jar 内 `YumoAiClientSetup` 自动接上 |
| `com.yumo233.yumoai.ui.PlanDetailScreen` | public，`open(Screen)`，页面 `yumoai-ai/pages/plan-detail.html` | 不用动，点卡片自己打开 |
| `yumoai-ai/pages/chat-screen.html#ya-plan` | 卡片容器：`#ya-plan-summary` / `#ya-plan-steps` / `#ya-plan-state` / `#ya-plan-risk` | 不用动 |
| `⚙ 工具记录` 行 | 聊天页在工具调用时插一行记录 | 不用动 |

`YumoAi` 门面方法（`setPlanListener` / `setPlanConfirmHandler` / `setContextProvider` / `registerTool` / `setToolObserver` / `chat`）
签名与 1.1.2 一致，worldbox 的 `AdvisorClient` 编译与单测零改动通过。

## 2. 计划卡验证结论（静态）

### 2.1 人话清洗：工具名会洗掉，参数名不会

把模型真实会交的那种计划塞进 `AiPlan.parse` 跑（实测输出，`PlanText` 直调也一致）：

```
IN : 调用 send_mail，kind=declare_war，toPolityId=2，text: 准备开战
OUT: toPolityId=2，text: 准备开战
```

```
summary 调用 send_mail 对赤岩王国宣战        → 对赤岩王国宣战
risk    不可逆，kind=declare_war             → 不可逆
step1   send_mail 送出宣战信 | toPolityId=2，kind=declare_war → 送出宣战信 | toPolityId=2
step2   set_city_policy 全军备战 | cityIds=[1,4,7]，policy=muster → 全军备战 | cityIds=[1,4,7]
step3   order_army 调兵 | armyId=1 targetCityId=2 → 调兵 | armyId=1 targetCityId=2
step4   等 10 天看反应 | （空）                → 等 10 天看反应
```

**结论**：`send_mail` / `declare_war` / `set_city_policy` / `order_army` / `kind` / `policy` 这类**字段词与工具名**一定洗掉；
**参数名**（`toPolityId=`、`armyId=`、`targetCityId=`、`cityIds=`）会留下，JSON 残片更是会变成
`{" ":" "," ":2}` 这种鬼样子。这是 1.1.3 的边界（`PlanText.FIELD_WORDS` 只收字段名），不是 worldbox 的 bug。
要它更好只能改 yumoai，本任务禁止。

**给后续的解法**（不动 yumoai 也能做，但属于新任务）：worldbox 的工具描述里要求模型把 `detail` 写成纯人话
（「对赤岩王国（#2）递一封战书」而不是 `toPolityId=2`），从源头掐掉参数名。

### 2.2 节点链顺序

`PlanCard.connector(i, n)` 实测：

| i（0 起） | n=1 | n=2 | n=4 |
|---|---|---|---|
| 0 | 先 | 先 | 先 |
| 1 | — | 最后 | 然后 |
| 2 | — | — | 再 |
| 3 | — | — | 最后 |

`chainHtml` 四步时输出 4 个 `ya-plan-node` + 3 个 `ya-plan-arrow`，顺序「先 → 然后 → 再 → 最后」；
`previewChainHtml` 只放前 2 步，后面接 `…` 和「还有 N 步，点开看全的」。节点上限 `MAX_STEPS = 6`。

### 2.3 详情页三按钮

`yumoai-ai/pages/plan-detail.html`：`#ya-detail-cancel`「取消计划」、`#ya-detail-revise`「继续规划」、
`#ya-detail-exec`「执行计划」，外加 `#ya-detail-close`「关闭」；提示语「想改的话，回聊天框把要求打进去，再点「继续规划」。」

## 3. 与 worldbox 计划确认逻辑的接口

worldbox 的 `PlanConfirm`（1.1.2 时代写的）决策只看 `AiPlan.summary` 和暂存参数，**不看 steps**，
所以 1.1.3 把节点链改成竖排、「继续规划」按钮接到 `PlanCard.cancel()` + 再问一轮，都不影响已有的三路决策：
有暂存照参数执行、没暂存让模型带 `confirmed=true` 重走、模型忙就说没执行。
`PlanConfirmTest` 3 条在 1.1.3 下全绿。

## 4. 没做 / 留给人眼的部分

- **真机截图一张没拍**：本机单槽被名牌线占用，按任务要求不起客户端。计划卡实际长什么样（字号、行距、箭头对齐、
  金线边框）只能人眼看，云端软件渲染不代表最终观感。
- 计划卡交互（点卡片开详情页、点「执行计划」真的执行）只做了静态契约验证，没做点击链路验证。
- CI：PR #27，run 47862218486（head f9c66b2）`success`，`build` 1m17s / `game-test` 4m52s。

## 5. 读数

```
$ grep -n "yumoai:" build.gradle
198:    implementation "com.yumo233:yumoai:1.1.3"

$ grep -n "YUMOAI_REF\|yumoai/1.1" .github/workflows/build.yml
34:  YUMOAI_REF: 309026ef929cb8f9d0ef481811c2a340796cfdc8
77:          ref: ${{ env.YUMOAI_REF }}
88:        run: ls -l ~/.m2/repository/com/yumo233/yumoai/1.1.3/
124:          ref: ${{ env.YUMOAI_REF }}
135:        run: ls -l ~/.m2/repository/com/yumo233/yumoai/1.1.3/

$ unzip -p ~/.m2/repository/com/yumo233/yumoai/1.1.3/yumoai-1.1.3.jar META-INF/neoforge.mods.toml | grep version
version="1.1.3"

$ ./gradlew build test --console=plain     # BUILD SUCCESSFUL in 22s
XML=61 tests=426 failures=0 errors=0 skipped=0
```

新增单测条目（7 条，全部 PASSED）：

| 类 | 用例 |
|---|---|
| `com.yumo233.worldbox.advisor.PlanHumanTextTest` | `planTextDropsToolNamesAndFieldWords`、`parsedPlanKeepsHumanWordsAndDropsToolNames` |
| `com.yumo233.worldbox.advisor.PlanCardPageTest` | `chatScreenCarriesThePlanCardContainer`、`planDetailScreenCarriesThreeHumanButtons` |
| `com.yumo233.yumoai.ui.PlanCardChainTest` | `connectorLabelsRunFromFirstToLast`、`chainHtmlListsStepsInOrderWithArrows`、`previewChainCollapsesExtraStepsWithAHint` |

`PlanCardChainTest` 放在 `com.yumo233.yumoai.ui` 包里是故意的：`PlanCard` 与它的 `connector`/`chainHtml` 是包私有的，
worldbox 侧调不到；被测物是 yumoai 的 jar，这样写的唯一代价是测试类名带了别人的包名。

## CI（PR #27，run 47862218486，head f9c66b2）

`conclusion = success`，`build` 1m17s / `game-test` 4m52s。日志里的硬证据：

```
[build]       Run ls -l ~/.m2/repository/com/yumo233/yumoai/1.1.3/
[build]       -rw-r--r-- 1 runner runner 54855676 Dec  7 16:07 yumoai-1.1.3.jar
[game-test]   Considering mod file candidate .../com/yumo233/yumoai/1.1.3/yumoai-1.1.3.jar
[game-test]   Found valid mod file yumoai-1.1.3.jar with {yumoai} mods - versions {1.1.3}
[game-test]   GameTest sandbox.size=512  ... All 87 required tests passed :)
[game-test]   GameTest sandbox.size=1024 ... All 87 required tests passed :)
```

两个 job 都真的检出并构建了 `309026e…` 上的 yumoai、并且加载到的是 1.1.3 制品，不是缓存里的旧版本。
