# yumoai 依赖升到 1.1.2（AUI 界面缩放）交付报告

## 顶部

> 范围：worldbox 的依赖坐标与 CI 检出 ref 对齐到 yumoai 1.1.2，其中「AUI 跟随 MC 界面缩放」那一份。
> 验收：G182 ~ G187（见 `GATES.md` 末尾段）。
> 分支 PR：https://github.com/YuMo-233/worldbox/pull（提交时补号）

## 一句话

`build.gradle:198` 的坐标 master 上**已经是** `com.yumo233:yumoai:1.1.2`（worldbox PR #7
「AI 参谋接线」带进来的，那时 CI 检出的 ref 是 `f997189c…` = yumoai PR #9「AI 参谋底层三件套」）。
本次只把 `.github/workflows/build.yml` 的 `YUMOAI_REF` 换成
`36bc176ba10e2b912be2cd84acdc5150015dadf3`（yumoai PR #8「AUI 跟随界面缩放」合入后的 merge commit，
`gradle.properties` 的 `mod_version=1.1.2`），坐标不用动，**worldbox 一行代码都没改**。

## 背景：为什么这次只动 CI

| 角色 | commit | 时间（UTC） | 内容 |
|---|---|---|---|
| `build.gradle:198` 的 `1.1.2` 是哪来的 | `f997189c…`（PR #9 merge） | 2026-12-06T17:10Z | AI 参谋底层三件套：`mod_version=1.1.2` |
| 本次要换成的 ref | `36bc176…`（PR #8 merge） | 2026-12-07T04:13Z | AUI 跟随界面缩放（`mode=gui` + 原版控件尺寸 + 5 档以上补偿），`mod_version=1.1.2` |

两份 `gradle.properties` 都是 `mod_version=1.1.2`，所以 `mavenLocal` 坐标不变，
只需要改 CI 检出的那一份。**yumoai 的 `1.1.2` 坐标下藏着两个不同的 commit，这是本次任务的实质。**

## 改动清单（文件级）

| 文件 | 改动 |
|---|---|
| `.github/workflows/build.yml` | `YUMOAI_REF: f997189c…` → `36bc176ba10e2b912be2cd84acdc5150015dadf3`；env 块注释改成说明这个 ref 是「AUI 跟随界面缩放合入后的 merge commit」并注明和坐标 1.1.2 对齐；两个 job 的制品检查路径（`~/.m2/repository/com/yumo233/yumoai/1.1.2/`）本来就是 1.1.2，不用动 |
| `build.gradle:198` | **未改**（master 上已是 `implementation "com.yumo233:yumoai:1.1.2"`） |
| `GATES.md` | 末尾追加「依赖 yumoai 1.1.2（G182 ~ G187）」段 |
| `docs/reports/item117-yumoai-bump.md` | 本报告 |

## yumoai 1.0.2..1.1.2 影响 worldbox 的改动清单

按 yumoai 的 git log 筛的（**没抄全部**，只留与 worldbox 的接口/资源有关的部分）：

### 1. 直接落到 worldbox 代码上的 API 增量（1.0.2 → 1.1.2）

这些是 worldbox PR #7「AI 参谋接线」已经接进来的，签名在 1.1.2 里没再变：

| yumoai 侧改动 | worldbox 侧用在哪 |
|---|---|
| `tool.AiTool` / `tool.ToolReply` / `tool.ToolObserver` 新增 | `advisor/AdvisorTools.java` 实现五个工具；`AdvisorClient.java` 注册工具并收执行回执 |
| `YumoAi.registerTool` / `unregisterTool` / `clearTools` / `setToolObserver` | `AdvisorClient` 把工具挂进 yumoai |
| `YumoAi.setContextProvider(Supplier<String>)`（与旧的 `ContextProvider` 重载并存） | `AdvisorClient` 喂世界上下文 |
| `YumoAi.setPlanListener` / `setPlanConfirmHandler` | 计划卡片（`plan/PlanCard`、`PlanListener`）的回调 |
| `YumoAi.captureScreenshotPng` / `sendPhoto` | 拍照看图（`core/YumoAiScreenshot`） |
| `ChatCallbacks` 新增 `onToolCall` / `onToolDone`（**default 空实现，向后兼容**） | `AdvisorClient` 打日志 |

配套新增但不碰 worldbox 的：`core/YumoAiInlineHtml`（内联 HTML 页）、`core/YumoAiLayoutDump`、
`command/YumoAiCommands`（`/yumoai plandemo` 取证入口）。

### 2. 引擎/节点/配置侧的改动（worldbox 只是受益方，没代码耦合）

| yumoai 侧改动 | 影响 |
|---|---|
| `core/EnginePaths`（新增，+281）、`plan/EngineIdleTracker`（+58）、引擎空闲自动停 | 引擎路径可配置、空闲自动停，走 `yumoai-ai` 实例内目录，不进 worldbox 类路径 |
| `client/NodeSelector`（+180/-5）、`client/NodeStatus`（+26/-10） | 节点失效切换 |
| `core/YumoAiSession`（+78/-8） | 增量快照（上下文按累计差量发） |
| `config/YumoAiConfig`（+62） | 配置键新增若干，老档兼容 |

### 3. 资源改动

`yumoai-ai/pages/chat.css`（+103）、`chat-screen.html`、`config.css`、`config.html`、
`yumoai-ai/version.txt`。这些都是 yumoai 自己的 AUI 页面，**worldbox 的 HUD 是另一套**
（`src/main/resources/worldbox/pages/hud/**`，`client/ui/HudResources.java` 只从**自己 jar** 的
`worldbox/pages/hud/version.txt` 判断要不要重拷，不读 yumoai 的 `yumoai-ai/version.txt`），
所以 yumoai 的页面/CSS 改动对 worldbox 零影响。

### 4. 结论

**yumoai 1.0.2 → 1.1.2 对 worldbox 没有破坏性改动**：worldbox 只用了门面 `YumoAi` +
`ContextProvider` + `tool` 三件，这些签名在 1.1.2 里稳定；`ChatCallbacks` 的新方法都是 default。

## 本次换的 36bc176（PR #8）相对 f997189 的差异

17 个 commit，全部是 AUI 缩放相关：

- 新增 `ui/AuiGuiScale`、`ui/AuiViewportCompensation`（AUI 1.3.2「GUI 档位封顶 5」的 N/5 运行时补偿）、
  `ui/YumoAiUiProbe`（取证入口）、测试 `AuiGuiScaleTest` / `AuiPageCssTest`；
- 改 `ui/YumoAiRuntime`、`ui/YumoAiUi`、`command/YumoAiCommands`、`ui/YumoAiConfigScreen`；
- 页面 `chat-hud.html` / `chat-screen.html` / `chat.css`（+190/-78）/ `config.css` / `config.html` / `version.txt`；
- `docs/reports/item117-aui-gui-scale.md` 报告。

**没有**改 `YumoAi` 门面、`ChatCallbacks`、`tool.*`、`ContextProvider` —— worldbox 的编译类路径在这两个
commit 之间没有差异，所以不需要改 worldbox 代码。worldbox 的 HUD 直接依赖 ApricityUI 1.3.2，
yumoai 的 `AuiGuiScale` 补偿只作用于 yumoai 自己的页面，不外溢到 worldbox。

## 本地验证

- mcgate：`ram total=15.7GB free=4.2GB`（≥3GB 门槛）→ 允许跑编译。
- `./gradlew compileJava --no-build-cache --rerun-tasks` → `BUILD SUCCESSFUL in 9s`
  （`:compileJava` 真的执行了 2 个任务，不是缓存命中；只有一条 deprecation 提示「某些输入文件使用或覆盖了
  已过时的 API」）。
- `./gradlew cleanTest test --no-build-cache` → `BUILD SUCCESSFUL in 21s`，
  `tests=394 skipped=0 failures=0 errors=0`（53 个 XML）。
- **本地 mavenLocal 工件的时间戳是 2026-12-07 01:08（本地时间）**，即 `7deb5e681c` 时代发布的 1.1.2，
  不含 PR #8 的 AUI 改动。因为 PR #8 没动编译类路径（见上），这份本地编译等价；
  36bc176 本身的制品级验证交给 CI（`publishToMavenLocal` 会重新检出该 ref）。

## 没做的（如实说明）

- **没起 MC 客户端，没跑 GameTest，没拍实机截图**：任务书禁止，且 AUI 缩放的视觉影响由
  item117 的真机取证任务负责，本任务只保证编译与门禁。`G256` 仍是 `[ ]`。
- **没改 worldbox 任何代码**：不是「不想改」，是 1.1.2 的接口没动，改反而是画蛇添足。

## 门禁（G182 ~ G187）

见 `GATES.md` 末尾段「依赖 yumoai 1.1.2」。实测读数已写回各条目的「实测」行。
