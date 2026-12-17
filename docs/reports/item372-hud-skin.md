# Item 372：HUD 羊皮纸皮肤 + 事件日志气泡与拖动

## 结论

- PR #222（base master），head `eeb84b80`。只开不自合。
- Build & GameTest run `50092179609`：build / game-test (sandbox=512) / game-test (sandbox=1024) 全部 success。
- 云端视觉 run `50092169775`：`判据汇总：PASS 30 / FAIL 0 / SKIP 0`，`verdict=PASS`。
- `python tools/sim_surface_report.py`：`sim_public_type_count: 40`、`sim_public_method_count: 527`、`reverse_edge_count: 0`、`sim_production_outbound_file_count: 0`（即 40/527/0/0，sim 门面未动）。
- 截图在 `shots/visual-worldbox-728/worldbox/item372-hud/shots/`（8 张，只存盘不回看）。

## 改了什么

- `hud.css`：`:root` 新增 12 个马卡龙令牌（6 面 + 6 墨）与纸纹/描边变量 `--wb-paper-fiber`、`--wb-paper-rim`；新增「Item 372：HUD 皮肤」整段——面板/卡片叠纸纹 + 描边 + rim + 阴影，按钮与 chips 上马卡龙面，日志容器改透明底 + mask 渐隐 + backdrop-filter，事件行改圆角气泡；标题换衬线字体。浅字面值统一替换为既有 token，不动尺寸/定位/字号。
- `eventlog.html`：标题行包进 `#log-handle`，加 `≡` 抓手 `wb-log-grip`；行高不变（窄档 44/63px 行数预算保持）。
- `EventLogPanel.java`：拖动状态机（beginDrag/moveDrag/endDrag）、位置落盘与重开恢复、`fitToPanel` 在自定义位置时跳过回退、`debugDrag` 调试口。恢复时按视口夹边且不回写保存值（修掉启动瞬间宽度异常导致 x 被夹到 0 的 bug）。
- `EventLogDrag.java`（新）：clamp/format/parse 纯函数；`EventLogDragTest`、`HudSkinCriteriaTest`（静态判据）。
- `SandboxInputHandler.java`：PRESS 命中把手开始拖、帧内跟随、RELEASE 落盘。
- `ViewCommands.java`：`/worldbox view logdrag <x> <y> <dx> <dy>`（云端无真鼠标，等价拖动）。
- 视觉场景与门禁：`ci/visual/scenario/worldbox/item372-hud{,.sh,-gate.sh}` 及同名子目录。
- `docs/ui/design-language.md` §2.7 马卡龙色板（含实测对比度）、§4 允许 2–4% 纸纹叠层；`scripts/ui-research/contrast.py` 加 macaron/macaronInk 审计行。

## 新色板（12 令牌）

| 面 | 值 | 墨 | 值 |
|---|---|---|---|
| mint | #D7F0E0 | mint-ink | #14523C |
| peach | #FFE0C7 | peach-ink | #7A3A0F |
| sakura | #FFD9E2 | sakura-ink | #7A2348 |
| sky | #D5E9FA | sky-ink | #17496F |
| lemon | #FAF0BC | lemon-ink | #6B4E00 |
| lavender | #E6DDF6 | lavender-ink | #4E3078 |

对比度（contrast.py，A 套 PASS 38 / FAIL 0）：墨/浅面 ≥4.5，墨/bg.raised ≥4.5。

## 视觉读数原文（run 50092169775）

```
01 mask-image #eventlog = linear-gradient(180deg, rgba(255, 255, 255, 0) 0%, rgba(255, 255, 255, 1) 7%, rgba(255, 255, 255, 1) 78%, rgba(255, 255, 255, 0) 100%)
01 backdrop-filter #eventlog = blur(2px)
01 background-color #eventlog = transparent
01 border-radius #row-0 = 12px
01 border #row-0 = none
01 font-family #log-title-text = Georgia, "Songti SC", "SimSun", serif
01 border-radius #log-handle = 10px
01 background-color #chip-day #FFE0C7 / #chip-pop #D5E9FA / #chip-war #FFD9E2 / #chip-speed #D7F0E0 / #chip-phase #E6DDF6
拖动：#eventlog (6,160) → (126,90)，Δ=120,-70，拖后在屏内 176x106
重开客户端后仍在 (126,90)，与拖后差 0,0px
8 张图字节数均超门槛（整帧 ≥100000、特写 ≥2500）
判据汇总：PASS 30 / FAIL 0 / SKIP 0
verdict=PASS
```

## 备注

- `#panel` 在沙盘里量到 0 0 0 0：item 98 既有规则「右上角新面板在场时旧选中面板让位」，非本工单改动；面板皮肤由静态判据与 HUD 整帧证明。
- 本机不起 JVM；构建、三档 GameTest、视觉全在云端。
- 与 PR #215（royal 顶栏段）无冲突：合并 origin/master 时两段共存。

## 验收修复（PR #232，分支 item372-hud-fix）

郁酱验收后提的三处观感问题，逐条处置，仍不动玩法、sim 门面、世界渲染与既有门禁判据。

- PR #232（base master），head `747e318e`。只开不自合。
- Build & GameTest run `50132200884`：build ✅、game-test (sandbox=512) ✅、game-test (sandbox=1024) ✅。
- 云端视觉 run `50132204742`：`判据汇总：PASS 37 / FAIL 0 / SKIP 0`，`verdict=PASS`。
- `python tools/sim_surface_report.py`：`sim_public_type_count: 40`、`sim_public_method_count: 527`、`reverse_edge_count: 0`、生产反向边 0（仍 40/527/0/0）。
- 截图（不入库）：`shots/visual-worldbox-741/worldbox/item372-hud/`，8 张 + readings；`01b-hud-skin-closeup.png`、`02b-log-closeup.png` 已用平滑放大重出。

### 1. 事件日志中英混排

- 根因：`CreatureLedger.remove(prey.id, "被" + creature.species.key() + "吃掉")` 把物种注册名 `wolf` 拼进中文串；`emitCreatureKilled` 的 cause 全是硬编码中文（`WorldBoxCommands` 用 "调试指令"）。
- 改法：cause 改走语言键，`EventText.translate` 对 `worldbox.` 前缀参数自动取 `Component.translatable`，协议不变。
- 新增键（zh_cn + en_us 各 6 条）：`worldbox.log.cause.eaten_by.{sheep,wolf,bandit}`、`worldbox.log.cause.{soldier,garrison,debug}`。
  中文值：被羊吃掉 / 被狼吃掉 / 被强盗吃掉 / 被士兵打死 / 被守军打死 / 调试指令。
- 改动文件：`sim/CreatureLedger.java`、`sim/SandboxSim.java`、`WorldBoxCommands.java`、`lang/zh_cn.json`、`lang/en_us.json`；新增 `LogCauseI18nTest`（静态断言字符串字面量里不再出现硬编码中文死因、语言键双语言齐备）。
- grep 前后命中数（`git grep -nE '"被"[[:space:]]*\+[[:space:]]*[A-Za-z.]*species\.key\(\)|species\.key\(\)[[:space:]]*\+[[:space:]]*"吃掉"|"被士兵打死"|"被守军打死"|"调试指令"'` 对 `*.java`）：
  - origin/master：**8 处**（WorldBoxCommands 2、CreatureLedger 6）
  - 修复后 HEAD：**0 处**

### 2. HUD 文字「像素马赛克」

- 查证：`hud.css` 无 `transform: scale()`、无 `zoom`、文字上无 `image-rendering: pixelated`，字号全为整数 px；字形探针测 1px 笔画占 ~77%、2px ~16%，即字形是 1:1 光栅化，**不是被非整数放大**。
- 方块真正来源：`ci/visual/crop_png.py` 原来只有最近邻 `--scale 4` 一把梭，13px 字每个像素被放大成 4×4 方块。
- 改法：
  - `crop_png.py` 新增 `--filter {nearest,smooth}`（smooth 双线性），**默认仍是 nearest**；item372 场景 `crop` 支持第 8 个参数，4 张特写改 `smooth` + scale 3。
  - 日志标题 `.wb-log-title` / `.wb-log-day` 由 item117 遗留的 9px 抬到 `var(--wb-font-body)` = 13px（整数、设计语言正文下限）。
  - `.wb-title` / `.wb-log-title-text` 字族从 `Georgia, "Songti SC", serif` 回退为全 HUD 同族 `"Microsoft YaHei", "PingFang SC", sans-serif`（同字体要求），保留字距作装饰。
- 实测（run 50132204742）：`01 font-size #log-title-text 13px`、`01 font-size #day-0 13px`、`01 font-family #log-title-text "Microsoft YaHei", "PingFang SC", sans-serif`。
- 判据新增：标题无衬线（`(^|[^a-z-])serif` 正则，避免 sans-serif 误命中）、日志标题与昵标 ≥13px、`hud.css` 无 `transform: scale(`、特写用 `--filter smooth`。

### 3. 左下角黑框

- 归属：**yumoai 聊天 HUD 的未启动空面板**（`#ya-hud-panel` / `.ya-hud-panel`，`--ya-surface #101216`，`left:4px; bottom:26px; width:min(320px,…); height:104px`）。
  像素实测 `shots/01-hud-skin.png` 暗块 bbox `x 0–327 / y 353–451`、主色 `(16,18,22) = #101216`，与 yumoai 面板吻合；文字「引擎：未启动」来自 yumoai jar；worldbox `#panel` 读数 `0 0 0 0`（沙盘让位规则本来就不画）。`EngineHintGuard` 只写 `#ya-hud-hint` inline，yumoai 每 tick 覆写 `#ya-hud-panel` inline，worldbox 侧改不了。
- 处理：照 `pixel-bands.sh` / `creatures-bodies.sh` 先例，在场景进入世界后 `cli "/yumoai hud off"`（段 B、段 F 各一次；此前放在 start_client 后会报 `not_in_game`），不改 yumoai 代码。
- 实测读数：`> [C] /yumoai hud off => {"ok":true,"executed":"client","command":"yumoai hud off"}`。
- 产品级收敛（未启动时把空面板收成一行或隐藏）属 yumoai 上游改动，不在本仓库。
- 顺带删掉 `hud.css` 里 part 4 解冲突残留的孤立 `=======` 行。

### 本轮改动文件

- `src/main/java/com/yumo233/worldbox/sim/CreatureLedger.java`
- `src/main/java/com/yumo233/worldbox/sim/SandboxSim.java`
- `src/main/java/com/yumo233/worldbox/WorldBoxCommands.java`
- `src/main/resources/assets/worldbox/lang/zh_cn.json`、`en_us.json`
- `src/test/java/com/yumo233/worldbox/sim/LogCauseI18nTest.java`（新）
- `src/main/resources/worldbox/pages/hud/hud.css`
- `ci/visual/crop_png.py`
- `ci/visual/scenario/worldbox/item372-hud/scenario.sh`、`gate.sh`

### 读数原文（run 50132204742）

```
01 font-family #log-title-text "Microsoft YaHei", "PingFang SC", sans-serif
01 font-size #log-title-text 13px
01 font-size #day-0 13px
01 mask-image #eventlog linear-gradient(180deg, rgba(255, 255, 255, 0) 0%, rgba(255, 255, 255, 1) 7%, rgba(255, 255, 255, 1) 78%, rgba(255, 255, 255, 0) 100%)
01 backdrop-filter #eventlog blur(2px)
> [C] /yumoai hud off => {"ok":true,"executed":"client","command":"yumoai hud off"}
> [C] /yumoai hud off => {"ok":true,"executed":"client","command":"yumoai hud off"}
判据汇总：PASS 37 / FAIL 0 / SKIP 0
verdict=PASS
```

