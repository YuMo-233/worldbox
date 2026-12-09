# 开局设置页：简单档 + 高级折叠

## 一句话

默认只露六张预设卡（世界大小 / 开局人口 / 这局打多久 / 游戏速度 / 野外部落 / 上帝工具），
每卡两三档按钮 + 一行小字解释；原来的十项数字输入与四个对局控制按钮收进「高级设置」，
默认折叠。简单档不出现括号范围、不出现输入框，点预设立即发规则包并高亮。

## 简单档六卡

| 卡 | 字段 | 档位（按钮文字 = 发出去的值） | 小字 |
|---|---|---|---|
| 世界大小 | `worldSize` | 小 256 / 中 512 / 大 1024 | 小世界跑得快，适合两个人玩 |
| 开局人口 | `startPopulation` | 少 10 / 标准 20 / 多 40 | 每座城开局住多少人 |
| 这局打多久 | `maxGameMinutes` | 短局 15 / 标准 30 / 长局 60 / 不限 0 | 到点自动结算，不限可以慢慢打 |
| 游戏速度 | `globalSpeed` | 1x 1 / 2x 2 / 4x 4 / 8x 8 | 时间走多快，开局后也能改 |
| 野外部落 | `wildAiPolities` | 无 0 / 少量 3 / 一些 6 | 沙盘里随机游荡的野生部落 |
| 上帝工具 | `godToolsEnabled` | 关 false / 开 true | 给自己开上帝按钮，房主专属 |

卡头右侧显示当前值（`val-<fieldKey>`）：命中预设显示按钮文字，否则显示裸值 + 单位
（`人` / `分钟` / `x` / `个`）。数据唯一口径在
`src/main/java/com/yumo233/worldbox/client/ui/SetupPresets.java`，页面里的按钮 id 与它逐字对应，
id 规则 `preset-<fieldKey>-<value>`。

## 高级档

`#ui-advanced` 默认带 `wb-hidden`，点 `#ui-advanced-toggle` 才展开；展开时六张卡藏起来，
避免同一屏两套控件抢点击。里面是原来的十项 `rule-line-*` + `input-*` + `apply-*`，
外加 `ui-next` / `ui-end` / `ui-pause` / `ui-resume` 四个对局控制按钮。

**工单前提修正**：工单说这四个按钮「游戏内 HUD 里有」，实际 HUD 页面从来没有过
（`grep` 只命中 setup.html），只有 `/worldbox game next|pause|...` 指令。直接删会丢功能，
所以保留在高级折叠区。

## 命中框同步

- 可点 id 的单一清单是 `src/main/java/com/yumo233/worldbox/client/ui/SetupButtons.java`
  的 `clickableIds()`（预设 + 折叠按钮 + 5 个 action + 10 个 apply）。
- `GameSetupScreen.hitBoxes()` 只按这份清单取 `getBoundingClientRect()`，跳过 disabled；
  真人鼠标、AUI DOM 点击、脚本注入桥三条路都落到同一个 `activate(id)`。
- 每帧布局变化时打日志：`[worldbox] setup-hitbox <id> x= y= w= h= cx= cy=`、
  `[worldbox] setup-viewport vw= vh=`、`[worldbox] setup-layout panel|cards x= y= w= h= inside=`。
  云端 tap 坐标直接读 `cx/cy`，不出屏判据读 `inside=true`。

## 单位与显示

- `GameRules.UI_FIELDS` 由 6 项扩到 10 项（高级区十项都要当前值）；`GameUiStatePayload`
  的 `key|display` 序列化格式没变，只多了四行。`Display` 仍是裸值（`false`/`true`/数字），
  预设高亮直接字符串比对。
- `HudResources.UI_VERSION` 10 → 11，客户端会重解包页面。

## 测试

- `SetupSimpleModeTest`
  - `simple_view_has_no_range_parentheses_and_no_numeric_inputs`：剥 HTML 注释后，高级容器之前
    不含 `（` / `(` / `<input` / `type="number"`；高级容器同时带 `wb-advanced` 与 `wb-hidden`。
  - `every_preset_button_id_has_a_same_named_hitbox`：页面 preset id 集 = `SetupPresets.ids()`；
    `SetupButtons.clickableIds()` 无重复且含全部 preset id；每个 id 用 `SetupHitTest.hit` 打中自己。
  - `simple_cards_cover_the_six_promised_fields`：六卡字段顺序固定、每卡 2~4 档、文字无数字（1x 除外）。
- `GameSetupPageTest` 同步新 id 与 CSS 类；`GameRulesUiFieldsTest` 断言 10 项精确顺序；
  `GameSetupUiGameTest` 的 `fields().size()` 由 6 改 10。

## 云端判据（run 48210044526，head 8f0def5）

`gh workflow run visual.yml --ref YuMo-233/setup-simple -f scene=worldbox/ui-shots -f gate_script=ci/visual/scenario/worldbox/ui-gate.sh`
→ success，判据 49 PASS / 0 FAIL。

- 01（缩放 2，视口 427×240）：屏幕类 `GameSetupScreen`；面板 `x=13.5 y=4.0 w=400.0 h=200.9 inside=true`；
  卡片区 `x=20.5 y=24.0 w=386.0 h=160.9 inside=true`；PNG unique=1567 nonblack=1.0000。
- 02（缩放 1，视口 854×480）：面板 `x=67.0 y=4.0 w=720.0 h=334.2 inside=true`；
  卡片区 `x=80.0 y=43.0 w=694.0 h=260.2 inside=true`；PNG unique=1501 nonblack=1.0000。
- 02b（缩放 1，点开高级）：面板 `x=67.0 y=4.0 w=720.0 h=351.9 inside=true`，
  十个 `apply-*` 命中框在（抽查 `apply-worldSize`）；PNG unique=1129 nonblack=1.0000。
- 03 点「开始对局」走注入桥（`mode=hook`），服务端阶段变 `PLACING`。

## 坑

- **HTML 注释里写「854×480（…）」会让简单档括号单测假红**：断言前必须 `(?s)<!--.*?-->` 剥注释。
- **`.wb-hidden` 与 `.wb-cards { display:flex }` 同特指度**：后者写在前面，必须补
  `.wb-cards.wb-hidden { display:none }`，否则折叠时卡片还显示。
- **AUI 1.3.2 的 `max-height`/`max-width` 只认裸长度**：`calc()`/`min()`/`clamp()` 的
  `numberValue()` 为 null，会被静默忽略。
- **`/api/screen/state` 外层是 `{"ok":true,"result":{...}}`**：脚本读屏幕类要用 `result.name`；
  写 `screen.name` 会永远得到空串，`close_screens` 一个 ESC 都不按。
- **屏已关时按 ESC 会新开 PauseScreen**：关门只能用「先读 state 再决定按不按」的循环，
  不能无条件按 ESC 再读。外交默认键已从 L 改成 B，拍图脚本按 B（失败再试 L/K）。
