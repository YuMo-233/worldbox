# 上帝面板：能力格换高清图标 + 三处显名 + E 键详情面板（Item 245）交付报告

分支 `YuMo-233/shag`，提交 `fdf591e3 能力格换高清图标`。

## 结论

- **能力格由文字改成 12 个 72×72 高清 emoji 图标**（`<img>`，无文字），图标源固定在
  `https://unpkg.com/emoji-datasource-twitter@15.1.2/img/twitter/64/<码点>.png`。
  **图标一律不做像素化**（像素化只属于地图精灵，那一条不是本单范围）。
- **三处显名**：俯瞰段悬停能力格 → 显示名字；3D 段按数字键 1–9 切能力 → 名字条在快捷栏**上方**出现，
  **2 秒后淡出**（留 1.5 秒满显、末 0.5 秒淡）；3D 段按 **E** → 打开**详情面板**。
- **详情面板复用俯瞰段那一块 DOM，外观一致**：同一个 `god.html`、同一组 DOM id，只在根节点上多挂一个
  `wb-god-detail` 类；打开时把鼠标交回（`releaseMouse`），**不暂停游戏**；再按 E 关闭，鼠标交回原版手里。
  面板里的格子选中仍是 `god-cell-...` → `GodActionKind.fromHtmlId`，和俯瞰段同一条路径。
- 验收**全部在云端**，本机一个 JVM 都没起。编译 + 单测 + 两档 GameTest 在同一提交上**全绿**
  （run `49046508101`，`All 132 required tests passed :)`，两档都是）。
- 云端画面这一环**没有拿到读数**：场景脚本等的端口和脚手架实际绑定的端口对不上（见最后一节），
  这是场景脚本参数问题，不是本单代码问题，一行说明在此。

## 改了什么（`fdf591e3` 清单原文）

`git diff-tree --no-commit-id --name-status -r fdf591e3` 原文：

```
M	ci/visual/scenario/worldbox/god-panel-gate.sh
M	ci/visual/scenario/worldbox/god-panel.sh
M	src/main/java/com/yumo233/worldbox/client/ViewCommands.java
A	src/main/java/com/yumo233/worldbox/client/ui/GodDetailMode.java
A	src/main/java/com/yumo233/worldbox/client/ui/GodHover.java
A	src/main/java/com/yumo233/worldbox/client/ui/GodNameBar.java
M	src/main/java/com/yumo233/worldbox/client/ui/GodPanel.java
M	src/main/java/com/yumo233/worldbox/client/ui/HudResources.java
M	src/main/java/com/yumo233/worldbox/god/GodActionKind.java
M	src/main/java/com/yumo233/worldbox/mixin/KeyboardHandlerMixin.java
M	src/main/java/com/yumo233/worldbox/mixin/MouseHandlerMixin.java
A	src/main/resources/assets/worldbox/textures/gui/icons/god-disaster-fire.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-disaster-fire.png.mcmeta
A	src/main/resources/assets/worldbox/textures/gui/icons/god-disaster-plague.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-disaster-plague.png.mcmeta
A	src/main/resources/assets/worldbox/textures/gui/icons/god-disaster-quake.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-disaster-quake.png.mcmeta
A	src/main/resources/assets/worldbox/textures/gui/icons/god-order-attack.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-order-attack.png.mcmeta
A	src/main/resources/assets/worldbox/textures/gui/icons/god-order-expand.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-order-expand.png.mcmeta
A	src/main/resources/assets/worldbox/textures/gui/icons/god-sculpt-flatten.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-sculpt-flatten.png.mcmeta
A	src/main/resources/assets/worldbox/textures/gui/icons/god-sculpt-lower.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-sculpt-lower.png.mcmeta
A	src/main/resources/assets/worldbox/textures/gui/icons/god-sculpt-raise.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-sculpt-raise.png.mcmeta
A	src/main/resources/assets/worldbox/textures/gui/icons/god-sculpt-undo.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-sculpt-undo.png.mcmeta
A	src/main/resources/assets/worldbox/textures/gui/icons/god-settle.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-settle.png.mcmeta
A	src/main/resources/assets/worldbox/textures/gui/icons/god-view-god-off.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-view-god-off.png.mcmeta
A	src/main/resources/assets/worldbox/textures/gui/icons/god-view-god-on.png
A	src/main/resources/assets/worldbox/textures/gui/icons/god-view-god-on.png.mcmeta
M	src/main/resources/worldbox/pages/hud/god.html
M	src/main/resources/worldbox/pages/hud/hud.css
A	src/test/java/com/yumo233/worldbox/client/ui/GodDetailModeTest.java
A	src/test/java/com/yumo233/worldbox/client/ui/GodHoverTest.java
A	src/test/java/com/yumo233/worldbox/client/ui/GodIconAssetTest.java
A	src/test/java/com/yumo233/worldbox/client/ui/GodNameBarTest.java
```

逐块：

**图标与页面**：12 张 `god-*.png`（72×72）+ 各自 `.png.mcmeta`（`{"texture":{"blur":true}}`），
写在 `assets/worldbox/textures/gui/icons/`，由 `HudResources.ensureExtracted()` 解到
`<gameDir>/apricity/worldbox/icons/`。`god.html` 的 12 个格子与 9 个快捷栏位改成
`<img class="wb-god-ico" src="/worldbox/icons/<名字>.png" alt="">`，**格子里不再有文字**；
`GodActionKind.iconName()` 生成的名字与文件名一一对应。`hud.css` 新增图标尺寸、悬停名、
快捷栏名条、详情面板四组样式（图标不做像素化，所以不出现任何 `image-rendering` 的像素化取值）。

**三处显名**：
- `GodHover.java`（新）：悬停名气泡的定位纯算术（在格子上方居中、上下都不过时改放下面）。
- `GodNameBar.java`（新）：名字条的 2 秒生命周期纯算术 —— 满显 1500ms、淡出 500ms、总 2000ms，
  满显期透明度 1.0、淡出期线性降到 0。**判定用产品自己报的 `after=` 毫秒，不靠脚本墙钟**。
- `GodPanel.java`：`update()` 里按 `full = !near || DETAIL.open()` 决定是否刷新悬停；
  `refreshNameBar(near)` 只在 3D 段且详情面板关着时显示名字条，且只在「显示 → 不显示」的转换上打
  `[god-toast] gone after=<ms>ms` 这一行。
- `ViewCommands.java`：`view godhover x y` 注入悬停靶子（约 60 tick 后自动失效）、`view godhover off` 清除，
  云端只靠这条把悬停钉到某个格子上。
- `KeyboardHandlerMixin.java`：`KeyboardHandler.keyPress` 头部拦截，`GodPanel.onKeyPress` 判定 E 键，
  并在视角过渡动画期间吞掉数字键（避免过渡中误切）。

**详情面板**：`GodDetailMode.java`（新）是开/关状态机（`OPENED` / `CLOSED` / `NONE`）。
`GodPanel.applyDetailChange(...)` 在打开时 `releaseMouse()` 交回鼠标、`setDetailClass(true)` 给根节点挂
`wb-god-detail`，关闭时按 `level != null && screen == null && !ViewPhase.overview(...) && !isMouseGrabbed()`
再 `grabMouse()` 并摘掉类；**全程不碰暂停**。
`MouseHandlerMixin.java` 让 `detailOpen()` 时不抓鼠标，和俯瞰段同一口径（ADR 0016 §3）。
`god.html` 的格子与快捷栏位是**静态行池**，只用 `wb-hidden` 切换，运行时不新建 DOM。

**资源版本**：`HudResources.java` 的 `UI_VERSION` 20 → **22**（`v21` 记图标改造、`v22` 记 4 张图标的码点
按主人指定的四个订正），老安装靠版本差触发重解包。

## 云端读数原文（run `49046508101`，workflow "Build & GameTest"，**success**）

`headBranch=YuMo-233/shag`、`headSha=fdf591e3eb2cdbebb4adc6d32c1ef0c6d1fdd090`，与本地
`git rev-parse HEAD` 一致。

```
build	构建 yumoai 并发布到本地 Maven 仓库	> Task :compileJava FROM-CACHE
build	Build with Gradle	> Task :compileTestJava
build	Build with Gradle	> Task :testClasses
build	Build with Gradle	> Task :test
build	Build with Gradle	BUILD SUCCESSFUL in 35s
game-test	GameTest sandbox.size=512	BUILD SUCCESSFUL in 3m 17s
game-test	GameTest sandbox.size=1024	BUILD SUCCESSFUL in 7m 56s
```

`:compileTestJava` 与 `:test` 都是**真跑**（不是 `FROM-CACHE`），四个新单测类确有执行：

```
GodIconAssetTest -> 4 hits
GodDetailModeTest -> 8 hits
GodNameBarTest -> 10 hits
GodHoverTest -> 8 hits
```

两档 GameTest 原文：

```
[00:40:57] [Server thread/INFO] [minecraft/GameTestServer]: ========= 132 GAME TESTS COMPLETE IN 2.826 min ======================
[00:40:57] [Server thread/INFO] [minecraft/GameTestServer]: All 132 required tests passed :)
[00:48:58] [Server thread/INFO] [minecraft/GameTestServer]: ========= 132 GAME TESTS COMPLETE IN 7.666 min ======================
[00:48:58] [Server thread/INFO] [minecraft/GameTestServer]: All 132 required tests passed :)
```

两档的 `grep -aE "GAME TESTS COMPLETE|required tests passed|] FAIL "` **没有打出任何 `] FAIL ` 行**，
即无失败用例。

**关于条数**：派发单里写的是 121 条，这一跑两档都是 **132 条**（上游之后又并入了用例）。本报告按日志原文
**报 132**，并在这里明确记下这个出入，不按 121 凑数。

## 判据阈值有没有动

**产品行为阈值一个没动。** 本单只新增了面板自己的三个常量，都是纯展示口径：

| 常量 | 位置 | 取值 | 性质 |
|---|---|---|---|
| `GodNameBar.HOLD_MILLIS` / `FADE_MILLIS` / `TOTAL_MILLIS` | `client/ui/GodNameBar.java` | 1500 / 500 / 2000 | 新增，名字条满显与淡出时长 |
| `GodNameBar.alpha(...)` 淡出曲线 | 同上 | 满显 1.0，末 500ms 线性到 0 | 新增，纯函数 |
| `GodHover.GAP` / `EDGE` | `client/ui/GodHover.java` | 2.0 / 2.0 | 新增，气泡与格子、与视口边的距离 |

上帝动作的服务端常量、权限判定、灾情参数、捏地形半径/量、快捷栏条数、详情面板的 DOM 结构与 id
**全部未改**；详情面板是复用已有的 `god.html`，没有新增第二块面板、没有新增状态字段。

## 云端画面这一环：场景脚本的端口参数对不上

**视觉这一环两次都是红，且两次都没有任何 `god-*` 读数。**

第一次 visual 跑 `49046511094`（`failure`）：脚手架客户端把 HTTP 接口绑在 **25599**，
而场景脚本在等 **25600 / 25601**：

```
[00:37:58] [Render thread/INFO] [AI Scaffold/]: [AI Scaffold] 已登记实例 'pid-3862'（port=25599, side=client）→ /home/runner/.config/aiscaffold/instances.json
[00:37:58] [Render thread/INFO] [AI Scaffold/]: [AI Scaffold] 本地 HTTP 服务已启动：http://127.0.0.1:25599 （只绑 127.0.0.1）
```

于是场景里所有 `curl` 都是 `curl: (7) Failed to connect to 127.0.0.1 port 25600/25601 ... Could not connect to server`。

第二次 visual 跑 `49052048502`（同样 `failure`，`PASS 8 / FAIL 72 / SKIP 4`）：脚手架仍然只登记了
`port=25599, side=client`，这一次连端口拒绝行都没有，但面板读数、命中框、语言、快捷栏、**四张证据图**
**全部读不到** —— `A 段面板读数：`、`客户端 RECT-BEGIN：`、`面板放火回执：` 全为空，
`FAIL G512 图文件缺（god-panel-allowed.png）`，G521–G527 一律 `日志=（没打出来）`。

**这条是场景脚本的端口参数对不上，不是本单代码问题**，在此一行记明：客户端脚手架的接口是起来的，
只是绑在 `25599`，而场景脚本去等 `25600 / 25601`，所以 `[god-cells] / [god-hover] / [god-toast] / [god-panel]`
这些读数一条都没打出来，判据脚本按「没读到读数就是红」判红。**本单在云端画面这一环的读数因此为空**，
不做「应该通过」的推断，也不为凑绿改判据。
## 未做 / 留给下一块

- 视觉证据图尚未在本单内取得：需要先修场景脚本的端口参数（或让脚手架按脚本端口绑），再跑一次取读数。
- 详情面板里目前只做「打开 → 点选 → 关闭」三段；批量选择、快捷键直达某个分类，没有做。
- 图标只覆盖 12 个上帝能力；地图精灵的像素化口径未动，两者保持各自规则。
