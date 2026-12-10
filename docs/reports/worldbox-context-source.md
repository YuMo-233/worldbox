# worldbox：删自带拍照/标点，改注册世界信息 ContextSource（Item 191）

## 结论

worldbox 不再自己画取景框、不再往聊天输入行注入「拍照」「标点」按钮、不再标点：`client/photo` 整包删除。
世界读数（天数 / 速度 / 视角 / 光标世界点 / 光标命中 / 当前选中 / 我的政体）改由 id 为 `worldbox.world`
的 `ContextSource` **每轮请求现取一次**；拍照那一轮的取景坐标由同一个来源的 `aimForPhoto()` 在快门那一刻给出，
由 yumoai 自己拼进该轮系统提示词。参谋局势文本同时从废弃的「上下文提供者」接口挪到 id 为 `worldbox.advisor`
的 `ContextSource`，两段文本并列、互不重复。

## 改动

| 位置 | 改动 |
|---|---|
| `src/main/java/com/yumo233/worldbox/client/photo/`（8 类） | 删 |
| `src/test/java/com/yumo233/worldbox/client/photo/`（4 测） | 删 |
| `client/ui/SandboxHud.java:151` 附近 | 删 `PhotoOverlay.render(graphics, minecraft)` 与其注释行 |
| `client/chat/WorldView.java` | 新增：视角三态（沙盘 / 正交 / 3D），照搬原 `PhotoView.of` |
| `client/chat/WorldInfo.java` | 新增：读数排版 + 取点纯函数 |
| `client/chat/WorldInfoText.java` | 新增：读数委托与称谓（纯 Java，单测主战场） |
| `client/chat/WorldInfoSource.java` | 新增：`worldbox.world` 的 `ContextSource` + 注册/注销 + 每 tick 快照 |
| `advisor/AdvisorClient.java` | 局势文本改为 `worldbox.advisor` 的 `ContextSource`；不再调用已废弃的上下文提供者接口 |
| `WorldBoxModClient.java` | 初始化时注册新来源；系统提示词同步改写 |
| `build.gradle`、`build.yml`、`visual-spike.yml` | 版本钉 1.1.8 → 1.1.9（详见 G191-06） |
| `ci/visual/scenario/worldbox/photo-pin.sh`、`photo-pin-gate.sh` | 整份删 |
| `ci/visual/frame_probe.py`、`tools/g264_photo_shots.py` | 删（唯一用途分别是被删场景与两个按钮） |
| `ci/visual/aui_dom.py` | 删两个按钮常量；`boxes` 只量 `#ya-send` / `#ya-input` |
| `ci/visual/scenario/worldbox/ui-gate.sh`、`ui-shots.sh` | 删 04/05 的按钮与取景框断言、05 取景框段 |
| `ci/visual/scenario/worldbox/context-source.sh`、`context-source-gate.sh` | 新增（G191-07） |
| `ci/visual/stub-model.py` | 读数改从系统提示词取；新增追问回显分支；删随标点下线的 `pin` 分支 |

## 关键取舍（代码读不到的部分）

- **为什么每 tick 刷快照、而不是请求时现抓**：`textFor` 跑在 yumoai 的请求线程上，碰 `Minecraft`
  就是跨线程读状态。折中是主线程每 tick 抓一份 `volatile` 快照（一次 1500 步屏幕射线 + 一次城/军队投影，
  与 HUD 每帧干的活同量级），请求线程只读快照。
- **为什么普通轮也要带「最近一次拍照对准」**：`YumoAiUi` 发照片时 `extraContext` 传的是 `null`，
  照片本身不进聊天历史，所以玩家追一句「我在看哪」时，那一轮已经没有任何照片痕迹了；
  唯一能回答的就是上一轮快门记下来的坐标。故 `aimForPhoto()` 成功取点后把坐标存进来源，
  普通轮多写一行；拍照轮本身有「取景」行，就不再重复。
- **为什么本来源不写「本轮是拍照轮」**：yumoai 1.1.9 的 `resolveSystemPrompt` 在拍照轮自己加
  `PHOTO_TURN_HEADER`（「本轮是拍照轮，玩家刚拍了一张截图」）。来源再写一遍就是同一句出现两次，
  单测里专门有一条断言把它钉住。
- **为什么不拿 (0, 0) 兜底**：沙盘里 `(0, 0)` 是真实存在的一格，编出来的坐标会让模型一本正经地讲错地方。
  四级取点全落空时给 `PhotoAim.none()`，文案是「没打到地面」。
- **为什么拆出 `WorldInfoText`**：单测源集没有 Minecraft（`ToolRegistryTest` 早就写明），
  来源类的方法签名一带 `Minecraft`，整个类在单测里就加载不了（第一版正是这么红的：
  `NoClassDefFoundError: net/minecraft/world/level/LevelAccessor`）。把文案与称谓下沉到只依赖
  `SimSnapshot` 的 `WorldInfoText`，来源只剩线程与快照接线，五条文案用例才跑得起来；
  真注册那一头由云端场景按日志断言。
- **与参谋局势文本的关系**：`AdvisorContext.build` 里也有天数 / 速度 / 我的政体，与新来源重叠。
  做法是**不合并**：参谋那一段继续由 `worldbox.advisor` 提供（局势：各国、我的城/军队、最近事件、信箱），
  新来源只补参谋文本里没有的「玩家正在看哪儿 / 这张照片对准哪儿」，两段由 yumoai 按注册顺序用空行拼接。
  重复的是两三个数字，换来的是两块文本各自的职责与单测边界清晰；如果哪天要把重叠部分收掉，
  改 `AdvisorContext` 一处即可，不牵扯来源。
- **`visual.yml` 为什么不改版本**：它从 `build.gradle` 抠版本、从 `build.yml` 的 `YUMOAI_REF` 取 ref，
  两边对不上脚本自己会失败（`visual.yml:53-56` 的注释写明「别在 workflow 里再钉一份」）。

## 门禁 G191-01..08 实跑读数

> 复跑命令都在仓库根目录执行。`git grep` 一律加 `--untracked`，否则看不到本 PR 新增的文件。

### G191-02：photo 包八个类零命中

```
$ git grep --untracked -nE "PhotoPinClient|PhotoModeMachine|PhotoOverlay|PhotoCapture|PhotoShot|PhotoView|PinLocator|PinTarget" -- src/
（无输出，退出码 1）
```

### G191-03：两个按钮 id 零命中

```
$ git grep --untracked -nE "wb-photo-button|wb-pin-button" -- src/ ci/ tools/
（无输出，退出码 1）
```

### G191-04：`setContextProvider` 零命中

```
$ git grep --untracked -n "setContextProvider" -- src/main/java
（无输出，退出码 1）
```

### G191-05：单测

`src/test/java/com/yumo233/worldbox/client/chat/WorldInfoTest.java`（11 例，排版与取点）与
`WorldInfoTextTest.java`（6 例，来源侧文案与称谓），共 17 例。覆盖点：

| 用例 | 钉住什么 |
|---|---|
| `chatTurnReadsLikeAWorldSnapshot` | 普通轮七行读数齐全 |
| `chatTurnNeverMentionsPhotoTurnOrViewfinder` | 普通轮不出现「本轮是拍照轮」「取景」「最近一次拍照对准」 |
| `photoTurnCarriesTheViewfinderPoint` | 拍照轮多一行「取景：方块坐标 (-12, 68, 340)」，且不重复「本轮是拍照轮」 |
| `photoTurnWithoutPointSaysSoInsteadOfInventingZero` | 没打到地面时写「没打到地面」，断言不含 `(0, 0` |
| `chatTurnAfterAPhotoRemembersTheLastAim` | 拍完照的普通轮出现「最近一次拍照对准」 |
| `speedAndDayFallBackHonestly` | 天数未知 / 已暂停 / 1 倍速 / 空字段落「无」/ view 缺省 |
| `picksTheBlockUnderTheCrosshairInNearView` | 近景命中方块优先，且不去查地表高度 |
| `fallsBackToTheFlatGridUnderTheCursor` | 平面格退回，地表高度按 (x, z) 查 |
| `fallsBackToTheCityOrArmyUnderTheCursor` | 实体格退回，y 负值夹到 0 |
| `nearViewWithoutBlockStillFallsBackToFlat` | 近景但没打到方块 → 平面格 |
| `neverInventsAZeroPoint` | 四级全落空 → `hasPoint()==false` |
| `registrationIdIsStable` / `noSnapshotContributesNothing` | id 固定 `worldbox.world`；没快照返回 null 不抛 |
| `describesSelectionInPlainWords` / `selfPolityIsNoneBeforeSittingDown` | 城/军队/无三态描述、未落座写「无」、政体查不到写「?」 |

实跑读数（GitHub Actions `build` job 的 `Build with Gradle` 步，run `48464518160`，head `d1c6ae6`）：

```
$ gh run view 48464518160 --log | grep -cE "WorldInfo(Text)?Test > .* PASSED"
17
$ gh run view 48464518160 --log | grep -E "WorldInfoTest > " | sed 's/.*Z //' | sort
WorldInfoTest > chatTurnAfterAPhotoRemembersTheLastAim() PASSED
WorldInfoTest > chatTurnNeverMentionsPhotoTurnOrViewfinder() PASSED
WorldInfoTest > chatTurnReadsLikeAWorldSnapshot() PASSED
WorldInfoTest > fallsBackToTheCityOrArmyUnderTheCursor() PASSED
WorldInfoTest > fallsBackToTheFlatGridUnderTheCursor() PASSED
WorldInfoTest > nearViewWithoutBlockStillFallsBackToFlat() PASSED
WorldInfoTest > neverInventsAZeroPoint() PASSED
WorldInfoTest > photoTurnCarriesTheViewfinderPoint() PASSED
WorldInfoTest > photoTurnWithoutPointSaysSoInsteadOfInventingZero() PASSED
WorldInfoTest > picksTheBlockUnderTheCrosshairInNearView() PASSED
WorldInfoTest > speedAndDayFallBackHonestly() PASSED
```

（`WorldInfoTextTest` 的 6 例同样 PASSED，`BUILD SUCCESSFUL in 33s`。）

为什么拆成两层测：`WorldInfoSource` 自己碰 `Minecraft` / `LevelAccessor`，而单测源集里没有 Minecraft
（`ToolRegistryTest` 早就写明这条）——只要加载这个类，验证器解析签名时就 `NoClassDefFoundError`。
所以文案与称谓全下沉进纯 Java 的 `WorldInfo` / `WorldInfoText`，单测只测这两层；
`WorldInfoSource` 只剩「事件订阅 + 线程交接 + 注册/注销」的接线，交给云端视觉场景按日志断言（G191-07）。
`aimForPhoto()` 的三态在单测里由 `WorldInfo.pickAim(view, block, flat, entityXZ, surfaceY)` 直接覆盖
（它是 `aimForPhoto()` 里唯一有分支的那一段）。

### G191-06：三处版本钉一致

```
$ git grep --untracked -n "1\.1\.8\|1\.1\.9\|YUMOAI_REF" -- build.gradle .github/workflows/
.github/workflows/build.yml:25:  # worldbox 的 build.gradle 有 implementation "com.yumo233:yumoai:1.1.9"，靠 mavenLocal() 解析，
.github/workflows/build.yml:28:  #   eeffe44e1bcbdaae2544929b81b63ec662d9b0b7（gradle.properties mod_version=1.1.9），
.github/workflows/build.yml:29:  #   和上面坐标 1.1.9 对齐。
.github/workflows/build.yml:34:  YUMOAI_REF: eeffe44e1bcbdaae2544929b81b63ec662d9b0b7
.github/workflows/build.yml:77:          ref: ${{ env.YUMOAI_REF }}
.github/workflows/build.yml:88:        run: ls -l ~/.m2/repository/com/yumo233/yumoai/1.1.9/
.github/workflows/build.yml:124:          ref: ${{ env.YUMOAI_REF }}
.github/workflows/build.yml:135:        run: ls -l ~/.m2/repository/com/yumo233/yumoai/1.1.9/
.github/workflows/visual-spike.yml:44:  #   ref 钉死 commit（那个 commit 的 mod_version = 1.1.9，和 build.gradle 的依赖坐标对齐）。
.github/workflows/visual-spike.yml:47:  YUMOAI_REF: eeffe44e1bcbdaae2544929b81b63ec662d9b0b7
.github/workflows/visual-spike.yml:126:          ref: ${{ env.YUMOAI_REF }}
.github/workflows/visual-spike.yml:136:          ls -l ~/.m2/repository/com/yumo233/yumoai/1.1.9/
.github/workflows/visual.yml:56:      # ref 从 build.yml 的 YUMOAI_REF 取；两边对不上脚本会直接失败。别在 workflow 里再钉一份。
build.gradle:229:    implementation "com.yumo233:yumoai:1.1.9"
```

`1.1.8` 只剩历史注释（`ci/visual/bubble_fill.py:202,297`、`place-confirm-look.sh:298,312`）里的字，
按工单不动。工单 §4 的原式 `git grep -n "1\.1\.9\|YUMOAI_REF:" -- .github build.gradle` 命中同样 10 行
（`build.gradle:229`、`build.yml:25,28,29,34,88,135`、`visual-spike.yml:44,47,136`），
两处 `YUMOAI_REF` 是同一个 SHA `eeffe44e1bcbdaae2544929b81b63ec662d9b0b7`，与 `build.gradle` 的 `1.1.9` 对齐。
`visual.yml` 为什么不用改（`.github/workflows/visual.yml:53-55`）：

```
      # yumoai 版本不在这里写：prep-yumoai.sh 从 build.gradle 抠版本号，
      # ref 从 build.yml 的 YUMOAI_REF 取；两边对不上脚本会直接失败。别在 workflow 里再钉一份。
```

### G191-07：云端视觉场景与门禁

场景：`ci/visual/scenario/worldbox/context-source.sh`；门禁：`ci/visual/scenario/worldbox/context-source-gate.sh`。
dispatch 参数（`scene` / `gate_script` / `prep_script` 三个一起换，桩引擎复用 `prep-photo.sh`）：

```
gh workflow run visual.yml \
  -f scene=worldbox/context-source \
  -f gate_script=ci/visual/scenario/worldbox/context-source-gate.sh \
  -f prep_script=ci/visual/scenario/worldbox/prep-photo.sh
```

门禁 7 条（读数见下方云端实跑）：

1. 来源注册日志出现（`世界信息上下文来源已注册（id=worldbox.world）`）；
2. 拍照链走通（进入拍照模式 / 取景框已画出 / 照片已发送 / 失败 0 次）；
3. 拍照轮读数到了模型（桩日志 `photo coord=` 非空、day/speed 是数字）；
4. 追问轮读数到了模型，且 `coord` **等于**拍照轮的取景坐标；
5. 回复正文能读到天数与坐标（桩按系统提示词回显）；
6. 场景自检 `scene=ok`、三张截图字节数 > 1000（只量大小，不读像素，看图归人）；
7. （已删）原「桩日志无 pin 读数」——`pin` 分支随标点一起从桩里删掉了，这条会恒真，不再留。

### G191-01：云端 build + game-test

```
$ gh pr checks 79
build	pass	1m19s	https://github.com/YuMo-233/worldbox/actions/runs/48467334635/job/148882591596
game-test	pass	5m49s	https://github.com/YuMo-233/worldbox/actions/runs/48467334635/job/148883170396
```

`build` 含 `compileJava` + `compileTestJava` + `test`（WorldInfoTest 11 例、WorldInfoTextTest 6 例，17 例全过），
`game-test` 走 runGameTest（512 / 1024 两种沙盘各一遍）。结论：**PASS**，run id `48467334635`，
head `341e01c`（功能与云端场景代码的最后一次提交，其后只有报告文字提交）。中间那次 `48464518160`（head `d1c6ae6`，build 1m8s / game-test 3m55s）也是全绿，
跑的是单测拆分那一版。

### G191-08：本报告

`docs/reports/worldbox-context-source.md`。

## 云端实跑

### build + game-test（G191-01）

| job | 结果 | 耗时 | run |
|---|---|---|---|
| `build` | pass | 1m19s | https://github.com/YuMo-233/worldbox/actions/runs/48467334635 （head `341e01c`） |
| `game-test` | pass | 5m49s | 同上 |

### 云端视觉场景 `worldbox/context-source`（G191-07）

实际跑的 dispatch（`--ref` 指分支；`scene` / `gate_script` / `prep_script` 三个输入一起换，
桩引擎复用 `prep-photo.sh`，不给云端留「找不到脚本」的残脚）：

```
gh workflow run visual.yml --ref YuMo-233/feat-contextsource-191 \
  -f scene=worldbox/context-source \
  -f gate_script=ci/visual/scenario/worldbox/context-source-gate.sh \
  -f prep_script=ci/visual/scenario/worldbox/prep-photo.sh
```

| 轮次 | run id | head | 结论 |
|---|---|---|---|
| 第 1 轮 | `48464900146` | `d1c6ae6` | 失败（桩模型的问题，见下） |
| 第 2 轮 | `48467341495` | `341e01c` | **通过**（`verdict=0`，artifact `visual-worldbox-240`） |

第 2 轮门禁原始输出（`artifact/visual-worldbox-240/worldbox/context-source/gate-context-source.txt`）：

```
== 世界信息上下文来源门禁（Item 191 / G191-07）==
---- 断言 1：上下文来源注册（id 固定 worldbox.world）----
PASS  01 注册日志出现次数｜实得=2｜期望=> 0
    [03:52:03] [Worker-Main-3/INFO] [co.yu.wo.cl.ch.WorldInfoSource/]: [worldbox] 世界信息上下文来源已注册（id=worldbox.world）
    [03:52:29] [Render thread/INFO] [co.yu.wo.cl.ch.WorldInfoSource/]: [worldbox] 世界信息上下文来源已注册（id=worldbox.world）
---- 断言 2：拍照链（进模式 → 取景框 → 照片已发送）----
PASS  02a 进入拍照模式｜实得=1｜期望=> 0
PASS  02b 取景框已画出｜实得=1｜期望=> 0
PASS  02c 照片已发送｜实得=1｜期望=> 0
PASS  02d 拍照失败次数｜实得=0｜期望=0
---- 断言 3：拍照轮的取景坐标真的到了模型（aimForPhoto → ContextSource）----
INFO  桩拍照轮原文｜实得=2026-12-10 03:53:38 photo coord=512,41,512 day=40 speed=1 city=无
PASS  03a 拍照轮取景坐标｜实得=512,41,512｜期望=非空（x,z 或 x,y,z）
PASS  03b 拍照轮天数｜实得=第 40 天｜期望=数字
PASS  03c 拍照轮倍速｜实得=1 倍速｜期望=数字
INFO  03d 拍照轮政体/城名（软判据）｜实得=无
---- 断言 4：追问轮的「最近一次拍照对准」把坐标带出来了 ----
INFO  桩聊天轮原文｜实得=2026-12-10 03:53:44 world coord=512,41,512 day=41 speed=1 city=无
PASS  04a 追问轮坐标｜实得=512,41,512｜期望=非空
PASS  04b 追问轮坐标 == 拍照轮取景坐标｜实得=512,41,512｜期望=512,41,512
---- 断言 5：模型的回复里能读到天数与坐标（桩按系统提示词回显）----
INFO  本轮回复（场景读数）｜实得=刚拍的是这一块：坐标 512,41,512、第 41 天、1 倍速、「无」。
PASS  05a 回复非空｜实得=38 字｜期望=> 0 字
PASS  05b 回复里有拍照小结｜实得=…｜期望=含「刚拍的是这一块」
PASS  05c 回复里有天数｜实得=第 41 天｜期望=第 N 天
PASS  05d 回复里有坐标｜实得=坐标 512,41,512｜期望=坐标 x,z
---- 断言 6：场景自检与截图落盘（只量大小，不读像素）----
PASS  06a 场景自检｜实得=ok｜期望=ok
INFO  06b 场景 flags｜实得=registered photo_mode viewfinder photo_sent stub_photo reply stub_world
PASS  06c 截图 01-viewfinder.png 字节数｜实得=576463｜期望=> 1000
PASS  06c 截图 02-after-photo.png 字节数｜实得=507587｜期望=> 1000
PASS  06c 截图 03-after-ask.png 字节数｜实得=431411｜期望=> 1000

verdict=0
```

照片确实以图片块送到模型（`stub-requests.log`，拍照轮那行 `images=1`、`bytes=800037`、
`body_bytes=1077532`；追问轮 `images=0`）：

```
$ cat artifact/visual-worldbox-240/worldbox/context-source/stub-requests.log
2026-12-10 03:53:26 messages stream=False status=200 tools=- images=0 bytes=- body_bytes=75 blocks=text reply=text
2026-12-10 03:53:38 messages stream=True status=200 tools=query_world,query_polity,set_city_policy,order_army,send_mail,read_mail,draft_mail,list_alliances,submit_plan images=1 bytes=800037 body_bytes=1077532 blocks=text reply=text
2026-12-10 03:53:38 photo coord=512,41,512 day=40 speed=1 city=无
2026-12-10 03:53:44 messages stream=True status=200 tools=… images=0 bytes=- body_bytes=10866 blocks=text reply=text
2026-12-10 03:53:44 world coord=512,41,512 day=41 speed=1 city=无
```

场景读数（`context-source-scene.txt`）：`photo_rect=… sel=#ya-photo x=400 y=292 w=38 h=19`、`gui=640x400`、
`photo_file=…/apricity/yumoai/ai/photos/shot-1-*.png`、`reply=刚拍的是这一块：坐标 512,41,512、第 41 天、1 倍速、「无」。`、`scene=ok`。

天数从拍照轮 40 到追问轮 41 是正常的：速度钉 1 倍，世界在走（门禁只比坐标，不比天数）。

**第 1 轮为什么红（教训，别归给 worldbox 侧）**：拍照链一路 PASS（02a–02d），但拍照轮读数全空（03a–03c）、
`06a scene=fail_no_stub_photo`。根因不在本仓库：yumoai 的 `VisionCapability.parseProps` 只认
`/props` 响应里的 `modalities.vision`，缺这个字段一律判「老引擎不支持视觉」，
于是 `YumoAiClient.sendPhoto` 走 `buildTextOnlyPhotoMessage` 降级——请求照发但不带 image 块，
桩模型收到的 `images=0`，落到工具分支回了 `query_world`，`photo coord=` 行根本不存在。
桩模型以前 `/props` 只回 `{"model_path":"stub"}`，现在回 `{"model_path":"stub","modalities":{"vision":true}}`。
连带一处：速度 0 时读数写「已暂停」，场景因此在 `sim tick 40` 之后补了 `sim speed 1`。

## 已知边界

- 本机全程没起 JVM（按任务约束），编译与单测结论以 Actions 为准；本机只做了 `bash -n`/`ast.parse` 级别的脚本语法检查。
- 云端视觉跑的是软件渲染（Xvfb + Mesa llvmpipe），本场景判据全在日志与读数上，不比像素，因此不受渲染差异影响；
  三张截图只量字节数，观感仍归人眼。
- 云端场景用桩模型，**不验真 LLM 的回答质量**；它验的是「读数有没有从 ContextSource 进到请求里」这条链路。