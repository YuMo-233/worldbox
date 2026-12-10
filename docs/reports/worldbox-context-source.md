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

`src/test/java/com/yumo233/worldbox/client/chat/WorldInfoTest.java`（12 例，排版与取点）与
`WorldInfoTextTest.java`（6 例，来源侧文案与称谓）。覆盖点：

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

实跑读数（GitHub Actions `build`）：见下方「云端实跑」。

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
按工单不动。`visual.yml` 为什么不用改（`.github/workflows/visual.yml:53-55`）：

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
game-test	pass	3m55s	.../actions/runs/48464518160/job/148873509113
build	pass	1m8s	.../actions/runs/48464518160/job/148873013593
```

`build` 含 `compileJava` + `compileTestJava` + `test`（WorldInfoTest 12 例、WorldInfoTextTest 6 例全过），
`game-test` 走 runGameTest。结论：**PASS**，run id `48464518160`，head `d1c6ae6`。

### G191-08：本报告

`docs/reports/worldbox-context-source.md`。

## 云端实跑

### build + game-test（G191-01）

| job | 结果 | 耗时 | run |
|---|---|---|---|
| `build` | pass | 1m8s | https://github.com/YuMo-233/worldbox/actions/runs/48464518160 |
| `game-test` | pass | 3m55s | 同上 |

### 云端视觉场景 `worldbox/context-source`（G191-07）

（待回填：dispatch 命令、run id、门禁 7 条逐条原始读数。）

## 已知边界

- 本机全程没起 JVM（按任务约束），编译与单测结论以 Actions 为准；本机只做了 `bash -n`/`ast.parse` 级别的脚本语法检查。
- 云端视觉跑的是软件渲染（Xvfb + Mesa llvmpipe），本场景判据全在日志与读数上，不比像素，因此不受渲染差异影响；
  三张截图只量字节数，观感仍归人眼。
- 云端场景用桩模型，**不验真 LLM 的回答质量**；它验的是「读数有没有从 ContextSource 进到请求里」这条链路。