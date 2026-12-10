# 世界信息 ContextSource（item 191）交付报告

## 顶部

> 范围：worldbox 不再自己实现拍照与标点——`client/photo/` 整包（8 个类）与两个云端场景脚本删掉，改为向 yumoai 注册一个上下文来源 `worldbox.world`，每轮（含拍照轮）把视角/坐标/选中/政体喂给模型；拍照轮用 `aimForPhoto()` 给出取景坐标（沙盘/正交=平面格，近景=方块坐标）。
> 验收：G191-01 ~ G191-08（`GATES.md` 末尾 G490 ~ G497）。
> 分支：`YuMo-233/item-191-context-source`，PR https://github.com/YuMo-233/worldbox/pull/81，head `53015b424616217afa5b2c5f09d62687ccc637e4`（rebase 到当时的 origin/master 之后）。
> 前置：yumoai「拍照成默认能力」（item 189）已合入 yumoai main，merge commit `eeffe44e1bcbdaae2544929b81b63ec662d9b0b7`，`mod_version=1.1.9`。
> 版本说明：**工单钉的是 1.1.9 / `eeffe44`，开工过程中 master 已随 PR #82 升到 yumoai 1.1.10 / `248270e`**，所以本单没有把 master 降回去，而是 rebase 到 master、版本钉随 master 走。已核对 `248270e` 的 `ContextSource`（`id()` / `textFor(ChatTurn)` / `default PhotoAim aimForPhoto()`）与 `PhotoAim`（`none()` / `block(x,y,z)` / `flat(x,surfaceY,z)` / `text()`）与 1.1.9 一字未变，本单代码不用动。

## 一句话

拍照这件事整个交回给 yumoai：worldbox 只留一个上下文来源，告诉模型「镜头是什么视角、指着哪、打到了什么、选中的是谁、我是哪个国」，快门坐标也由它给——按钮、取景框、截图、照片气泡全归 yumoai。

## 删了什么

| 文件 | 说明 |
|---|---|
| `src/main/java/com/yumo233/worldbox/client/photo/PhotoCapture.java` | 截图源封装（无视觉模型时的 guard 文案） |
| `src/main/java/com/yumo233/worldbox/client/photo/PhotoModeMachine.java` | 拍照/标点状态机 |
| `src/main/java/com/yumo233/worldbox/client/photo/PhotoOverlay.java` | 自画的取景框、准星、提示行 |
| `src/main/java/com/yumo233/worldbox/client/photo/PhotoPinClient.java` | 两个按钮的 AUI 注入、客户端事件循环、截图接线（`wb-photo-button` / `wb-pin-button` 两个 id 常量也在这里） |
| `src/main/java/com/yumo233/worldbox/client/photo/PhotoShot.java` | 照片附带的世界信息（天数/速度/视角/光标点/命中物/选中/政体） |
| `src/main/java/com/yumo233/worldbox/client/photo/PhotoView.java` | 视角判定（搬到 `client/context/CameraView.java`） |
| `src/main/java/com/yumo233/worldbox/client/photo/PinLocator.java` / `PinTarget.java` | 标点落点 → 城归属与预填文案（标点整条不要） |
| `src/main/java/com/yumo233/worldbox/client/ui/SandboxHud.java:151` | `PhotoOverlay.render(graphics, minecraft);` 整行删掉，`render()` 里 `renderForcedBanner` 前的时机不变 |
| `src/test/java/com/yumo233/worldbox/client/photo/PhotoCaptureTest.java` / `PhotoModeMachineTest.java` / `PhotoShotTest.java` / `PinLocatorTest.java` | 跟着产品代码一起删（4 个文件 462 行） |
| `ci/visual/scenario/worldbox/photo-pin.sh` / `photo-pin-gate.sh` | 整份删：这个场景就是基于两个旧按钮写的，而「点 yumoai 自带拍照按钮全流程」已由 `ci/visual/scenario/yumoai/photo-mode.sh` 覆盖，worldbox 再写一遍是双份维护 |
| `ci/visual/scenario/worldbox/ui-gate.sh:285-286` | 只删「04 标点按钮有矩形」「04 拍照按钮有矩形」两条断言，其余界面断言（背包/聊天/输入框/发送键/取景框外的面板几何）保留；同文件图片清单 13 → 12 张 |
| `ci/visual/scenario/worldbox/ui-shots.sh:545` | 删 `tap_elem 'chat-button wb-photo-button' '拍照'` 那条交互，并把原来等旧注入日志改成等 `sel=#ya-input` |
| `ci/visual/aui_dom.py:53-54` | `PIN_BUTTON_ID` / `PHOTO_BUTTON_ID` 两个常量删掉，`boxes` 只量 `#ya-send` / `#ya-input` |
| `tools/g264_photo_shots.py:53-54` | 两个常量跟着删；`pin-mode` / `shot04` 步骤一并删，拍照按钮改指 yumoai 的 `#ya-photo` |

`docs/reports/photo-pin.md`、`docs/reports/ui-cloud-shots.md`、`docs/reports/yumoai-117.md` 里提到旧 id 的地方**不改**——那是历史读数。

## 加了什么

| 文件 | 说明 |
|---|---|
| `src/main/java/com/yumo233/worldbox/client/context/WorldInfoSource.java` | `implements ContextSource`，`id() = "worldbox.world"`；tick 里把「在不在沙盘 / 视角 / 光标世界点 / 光标命中 / 取景命中」刷进 volatile 缓存，`level == null` 或离开沙盘就撤销注册；`textFor(ChatTurn)` 普通轮与拍照轮各给一段（拍照轮段落带 `turn.aim()` 的坐标），拿不到快照返回 `null`（本轮不贡献，不抛异常）；`aimForPhoto()` 沙盘/正交走 `ScreenRay.pick(camera, mouseX, mouseY, FarTerrainClient::surfaceYAt)` 给 `PhotoAim.flat`，近景认原版准星 `BlockHitResult` 给 `PhotoAim.block`，都没打到给 `PhotoAim.none()`——不做实体兜底，也不编 0 |
| `src/main/java/com/yumo233/worldbox/client/context/WorldInfoText.java` | 纯逻辑（零 `net.minecraft` 引用）：段落标题/正文拼接、`aim(...)` 三条取点分支、`describeSelection` / `describeCandidate` / `describeSelf`。这样单测能直接在 JVM 里跑，不需要 MC 类 |
| `src/main/java/com/yumo233/worldbox/client/context/CameraView.java` | 从 `PhotoView` 搬过来的视角判定（`SANDBOX` / `ORTHO` / `NEAR`），行为一字未改 |
| `src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java` | `YumoAi.setContextProvider((ContextProvider) question -> contextText())` 改成 `YumoAi.registerContextSource(CONTEXT_SOURCE)`；新增 `CONTEXT_SOURCE_ID = "worldbox.advisor"`，匿名来源的 `textFor` 直接返回原来的 `contextText()` |
| `src/main/java/com/yumo233/worldbox/advisor/AdvisorContext.java` | `renderNoPolity(...)` 首行补「第 N 天，速度 xN，阶段 X」（见下节「天数归谁写」） |
| `src/main/java/com/yumo233/worldbox/WorldBoxModClient.java` | 系统提示词删掉「玩家标了点…」整句（标点没了），「第 138 天，你拍的那座城」这类例子改成不含量词的写法；初始化里 `AdvisorClient.install()` 之后加 `WorldInfoSource.install()` |
| `src/test/java/com/yumo233/worldbox/client/context/WorldInfoTextTest.java` | 17 个 `@Test`（见 G191-05 读数） |
| `ci/visual/scenario/worldbox/context-source.sh` | 新云端场景（见 G191-07 与「云端输入」节） |
| `ci/visual/scenario/worldbox/context-source-gate.sh` | 新判据：静态 S1~S6 + 运行 R1~R6，共 51 条断言 |
| `ci/visual/stub-model.py` | 读数行增加世界信息源段落的字数/命中数；拍照轮除 image 块外也认系统提示词里的「本轮是拍照轮」；新增「拍完照再问一句」的独立剧本 |
| `ci/visual/frame_probe.py` / `ci/visual/scenario/worldbox/ai-advisor.sh` / `prep-photo.sh` | 旧类名/旧脚本名的注释订正 |

## 天数归谁写：两个来源的分工

- 参谋局势文本（`worldbox.advisor`）继续写**天数/速度/阶段 + 世界规模 + 各国 + 事件**：它有政体时首行就是「第 N 天，速度 xN，阶段 RUNNING」，这段被 `AdvisorContextGoldenTest` 逐字节钉死。
- 世界信息源（`worldbox.world`）只写**视角 / 光标世界点 / 光标命中 / 当前选中 / 我的政体 / 取景坐标**，**不写天数与速度**——否则每轮系统提示词里会出现两份「第 N 天」，模型容易当成两件事。单测里 `chatTurnDoesNotRepeatDayAndSpeed` 与 `photoTurnDoesNotRepeatDayAndSpeedEither` 就是钉这条边界，判据 R2/R3/R3B 用 `src_day_hits=0 src_speed_hits=0` 复查。
- 唯一的例外是**没有自己的王国**那支：沙盘里旁观的玩家没有政体，原来的 `renderNoPolity(...)` 首行是「世界：共 N 座城…」，整份提示词**一个天数都没有**——而 worldbox 不再自带拍照上下文后，这里就是模型唯一能看到天数的地方。所以给它补了与有政体分支同一句的「第 N 天，速度 xN，阶段 X」。金测 `AdvisorContextGoldenTest` 的 javadoc 明写「本次改动只该影响『没有自己的王国』那条分支」，基准文件只锁有政体分支，故不破金测；`AdvisorContextTest.noPolityStillDescribesTheWorld` 的行号断言相应后移一位。

## 跨仓版本钉（G191-06）

工单 §3 的表按当时 master 写的（1.1.9 / `eeffe44`），rebase 之后 master 已是 1.1.10 / `248270e`，故钉 1.1.10。逐条 grep 原文：

```
$ git grep -n "1\.1\.10\|YUMOAI_REF:" -- build.gradle .github/workflows/build.yml .github/workflows/visual-spike.yml .github/workflows/visual.yml
.github/workflows/build.yml:25:  # worldbox 的 build.gradle 有 implementation "com.yumo233:yumoai:1.1.10"，靠 mavenLocal() 解析，
.github/workflows/build.yml:28:  #   248270ed098c36877ae560f670dbfe10f29e9978（gradle.properties mod_version=1.1.10），
.github/workflows/build.yml:29:  #   和上面坐标 1.1.10 对齐。
.github/workflows/build.yml:34:  YUMOAI_REF: 248270ed098c36877ae560f670dbfe10f29e9978
.github/workflows/visual-spike.yml:44:  #   ref 钉死 commit（那个 commit 的 mod_version = 1.1.10，和 build.gradle 的依赖坐标对齐）。
.github/workflows/visual-spike.yml:47:  YUMOAI_REF: 248270ed098c36877ae560f670dbfe10f29e9978
build.gradle:229:    implementation "com.yumo233:yumoai:1.1.10"
```

对照工单的表格（工单写 198 行 / 1.1.9 / `eeffe44`），本次实际是：依赖坐标 `229` 行、`1.1.10`、两处 `YUMOAI_REF` 同一 SHA `248270e`。另外 master 的 `build.yml` 已把 m2 校验改成从 `build.gradle` 抠版本（`V=$(grep -m1 -oE …)`），我把 `visual-spike.yml` 也改成同一条抠法——它原来写死 `yumoai/1.1.8/` 那串路径，master 升版时它就是下一个红的；顺带把它的 `YUMOAI_REF` 从旧 SHA `6f656e3` 对齐到 `248270e`（master 上它俩不一致，本单一并修掉）。

判据脚本 `ci/visual/scenario/worldbox/context-source-gate.sh` 的 S5 同步断言：依赖坐标是 `1.1.10`、两个 workflow 的 `YUMOAI_REF` 都是 `248270e`，并额外断言「两个 workflow 的 ref 是同一个 SHA」。

`visual.yml` 不写版本：`ci/visual/scenario/worldbox/prep-yumoai.sh:15` 从 `build.gradle` 抠版本号，唯一事实源在那里——

```sh
YUMOAI_VERSION="${YUMOAI_VERSION:-$(grep -m1 -oE 'com\.yumo233:yumoai:[0-9]+\.[0-9]+\.[0-9]+' build.gradle 2>/dev/null | cut -d: -f3 || true)}"
```

历史读数注释里的 `1.1.8` 一律没动：`ci/visual/scenario/worldbox/place-confirm-look.sh:298,312`、`ci/visual/bubble_fill.py:202,297`。

## 云端读数（本机零 JVM）

### workflow_dispatch 输入（G191-07 实跑）

```sh
gh workflow run visual.yml --ref YuMo-233/item-191-context-source \
  -f scene=worldbox/context-source \
  -f gate_script=ci/visual/scenario/worldbox/context-source-gate.sh \
  -f prep_script=ci/visual/scenario/worldbox/prep-photo.sh \
  -f seed=20261206
```

其余输入走默认值：`cold=false`、`scaffold_ref=visual-v4`、`lang=en_us`、`timeout_minutes=45`、`scenario_args=`（空）。`visual.yml` 的正文与默认 scene 列表**没有改**——新场景是按 dispatch 输入跑的。`prep-photo.sh` 仍是原来的准备脚本（桩引擎 + mmproj 占位 + AUI remoteDebug），本单只订正了它的一句旧脚本名注释。

### G191-01：build + game-test 全绿

run [48473481386](https://github.com/YuMo-233/worldbox/actions/runs/48473481386)（head `53015b4`，rebase 后的新 head，yumoai 1.1.10）：`build` success、`game-test` success。

### G191-02 ~ G191-07：视觉 run 全绿

run [48473607190](https://github.com/YuMo-233/worldbox/actions/runs/48473607190)（head `53015b4`，artifact `visual-worldbox-247`），25 步全 success，判据 `汇总：PASS 52 / FAIL 0`。分段耗时：环境准备 26.2s / 构建 40.1s / 客户端启动 22.4s / 拍图 102.1s / 收尾 3.2s，一轮 193.4s。

| 门禁 | 判据位置 | 实测读数 |
|---|---|---|
| G191-02 | S1 | `8 个类名在 src/ 零命中`；`8 个类名在 ci/ 与 tools/ 也零命中`（判据脚本自身被 `--exclude` 掉） |
| G191-03 | S2 | `wb-photo-button / wb-pin-button 在 src/、ci/、tools/ 零命中` |
| G191-04 | S3 | `setContextProvider 在 src/main/java 零命中` |
| — | S4 | `ci/ 与 tools/ 里没有 photo-pin 字样`（`.github/workflows/` 也查过：`visual.yml` 只有一处描述字符串提脚本名，无矩阵硬列；`visual-spike.yml` 无引用） |
| G191-06 | S5 | `build.gradle 依赖坐标是 1.1.10（229:implementation"com.yumo233:yumoai:1.1.10"）`；`build.yml YUMOAI_REF 已钉到 ContextSource 之后那一版（34:YUMOAI_REF:248270ed…）`；`visual-spike.yml YUMOAI_REF 同步（47:YUMOAI_REF:248270ed…）`；`两个 workflow 的 YUMOAI_REF 是同一个 SHA` |
| G191-05 | S6 | `WorldInfoTextTest 有 17 个 @Test`；`单测覆盖了 PhotoAim.block(` / `PhotoAim.flat(` / `PhotoAim.none(` / `text(` / `aim(`；`WorldInfoText 一条 net.minecraft 都不引用`；`注册 id 常量是 worldbox.world（ID = "worldbox.world";）` |
| G191-07 | R1 | `[worldbox] 世界信息源已注册：id=worldbox.world`（04:41:31） |
| G191-07 | R2 普通轮 | context 行 `day_hits=1 src_day_hits=0 src_speed_hits=0 photo_turn=0 photo_header=0 chat_header=1 src_cursor=480,768 view=正交视角 sys_coord=480,768 grid_hits=1 sys_bytes=1176`；回复 `我在看哪镜头这会儿对着：正交视角、坐标 480,768、第 40 天。` |
| G191-07 | R3 拍照轮 | context 行 `photo_turn=1 photo_header=1 aim=沙盘平面格 (480, 768)，地表 y=78 src_aim=480,768 view=正交视角 grid_hits=2 sys_bytes=1218`；快门日志 `世界信息源取景：沙盘平面格 (480, 768)，地表 y=78，命中：城「银杉堡4」（绿野汗国）`；回复 `… 你给的是坐标 480,768、第 40 天、正交视角。`；`aimForPhoto()` 与段落里的取景坐标是同一个点 |
| G191-07 | R3B 拍照后再问 | 末条普通轮 context 行 `day_hits=1 src_day_hits=0 src_speed_hits=0 photo_turn=0 chat_header=1 sys_coord=480,768 sys_bytes=1176`；回复 `照片拍完了，镜头这会儿还在：正交视角、坐标 480,768、第 40 天。` |
| G191-07 | R4 快门链 | `照片已发送：PNG 1539959 字节，取景 沙盘平面格 (480, 768)，地表 y=78。`；落盘 `run/apricity/yumoai/ai/photos/shot-1-218154507415.png`（1539959 字节）；`uirects … sel=#ya-photo x=400 y=292 w=38 h=19 insideViewport=true insidePanel=true` |
| G191-07 | R5 旧注入清干净 | 客户端日志里 `聊天面板已注入` / `wb-photo-button` / `wb-pin-button` 全部零命中 |
| G191-07 | R6 截图 | `01-chat-panel.png` nonblack=1.0000 339307 字节；`02-plain-turn.png` 343398；`03-viewfinder.png` 541405；`04-photo-reply.png` 515105；`05-look-after-photo.png` 373989（全部 nonblack=1.0000，只量非黑比例，不回看图片内容） |

截图原文件在 artifact `visual-worldbox-247` 的 `worldbox/context-source/shots/`，看图与观感验收归人。

### G191-05 单测用例（`src/test/java/com/yumo233/worldbox/client/context/WorldInfoTextTest.java`）

| 覆盖点 | 用例 |
|---|---|
| 普通轮文本 | `chatTurnReportsCursorPointViewAndSelection`、`chatTurnSaysNothingAboutPhotoRound`、`chatTurnDoesNotRepeatDayAndSpeed`、`blankFieldsFallBackToNone` |
| 拍照轮文本（带坐标） | `photoTurnReportsBlockCoordinates`、`photoTurnReportsFlatGridForSandbox`、`photoTurnTellsTheModelWhenShotMissedEverything`、`photoTurnDoesNotRepeatDayAndSpeedEither` |
| `aimForPhoto()` 三分支 | `aimTakesCrosshairBlockInNearView`（方块坐标）、`aimTakesScreenRayGridOnSandbox`（平面格）、`aimFallsBackToGridWhenNearViewHasNoBlock`、`aimIsNoneWhenNothingHit`（没打到）、`aimNeverGoesBelowSeaLevel` |
| 选中/命中/政体/视角 | `selectionNamesCityWithItsPolity`、`hoveredCityBecomesTheCursorHitLine`、`selfPolityIsNamedById`、`cameraViewFollowsTheSameRulesAsBefore` |

## 场景与判据怎么跑

1. 用 `three-cities.sh` 当库：起世界、`setup three`、`sim attack 1 2`、`/yumoai on` 等「引擎就绪」。
2. 传送到 `CITY` 正上方 `y=400` 正交俯瞰（`tp … 135 89`），光标钉窗口正中。
3. `key V` 开聊天面板 → 普通轮问「我在看哪」→ 等回显「镜头这会儿对着」→ 01/02 图。
4. 点 yumoai 自带的 `#ya-photo`（rect 从 `/yumoai uirects` 日志读）→ 等「进入拍照模式」「取景框已画出」→ 03 图 → 真左键快门（`/api/input/tap` 在 `screen == null` 时只调 worldClick 不发 NeoForge 事件，所以走 xdotool）→ 等「照片已发送：PNG」→ 等回显「你给的是」→ 04 图。
5. 再问一句「拍完照我还在看哪」→ 等「照片拍完了」→ 05 图。这一轮是给「照片之后普通轮还带不带天数/坐标」留的读数；桩模型给这一轮配了独立开场白，否则会立刻命中上一轮同款回话。

判据分两段：静态 S1~S6（`git grep` + 读单测文件）与运行 R1~R6（读客户端日志、桩模型请求日志、`scene.txt` 读数、截图字节数与非黑比例）。字段读取走两步 `sed`——云端 `python3` 的 stdout 是 cp936，直接 python 打中文会乱码假红。

## 已知限制

- **照片气泡本身没有单独的 DOM 断言**：`#ya-log` 里那枚 `<img>` 不参与文本读数，判据只认「照片已发送 + PNG 落盘 + 聊天屏回来了」。要断言气泡就得钉 yumoai 内部标记，跨仓耦合不划算。
- **云端只跑软件渲染**（Xvfb + Mesa llvmpipe），本报告不放任何观感结论；界面观感仍要本机人眼。
- 桩引擎没有视觉能力（`视觉能力：NO`），照片那轮的 image 块会被 yumoai 1.1.9 降级掉；拍照轮能否走对剧本靠系统提示词里的「本轮是拍照轮」判定，不靠 image 块——这是判据侧的现实，不是产品行为。
- `aimForPhoto()` 不做实体兜底（旧 `PhotoPinClient` 也没有），近景只看准星方块。
- 本机一次 MC 实例都没起、没跑 gradle：`build` / `game-test` / 视觉全在云端。

## 门禁对应

G490 ~ G497（见 `GATES.md` 末尾 Item 191 段）逐条对应 G191-01 ~ G191-08。