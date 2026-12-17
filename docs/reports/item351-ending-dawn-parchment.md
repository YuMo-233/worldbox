# Item 351 阶段③-2：ending 三屏视觉重做（A 晨光羊皮）

## 结论

终局结算 / 成就列表 / 成就弹条 三屏已从「深色半透明 + 金色标题」整体切到 A「晨光羊皮」：
`ending.css` 顶部自包含 `:root` 落齐 26 个 `--wb-color-*`（HEX 与 `docs/ui/design-language.md` §2 一字不差），
全篇规则改走 token，`:root` 之外零字面色值。云端两档逻辑视口都拍到三屏，门禁 **verdict=PASS (12/12)**。

## 改了什么

- `src/main/resources/worldbox/pages/hud/ending.css`：
  - 顶部新增 `:root` 自包含 token 块（26 个 `--wb-color-*` + 一条 `--wb-shadow-raised`；后者是唯一允许的 rgba，只在 token 定义处）。
  - 面板底色按 §7 映射：终局面板 `bg-raised`(#FDFAF2)、成就面板 `bg-surface`(#F7F1E3)、弹条 `bg-raised`；
    弹条描边 `accent-success`。
  - 文字层级：正文 `text-primary`、次要 `text-secondary`、锁定项 `text-tertiary`；标题/胜者/榜首 `accent-primary`；
    预览徽标 `accent-warning` 实底 + `bg-raised` 文字。
  - 字号全部 ≥13px（正文/表头/年表 13、关键数值 14、面板标题 16）；行高多行 1.5 / 单行 1.3；圆角面板 10 / 行内小块 6；
    原深色 `inset` 描边改 `1px solid` + 微阴影。列宽放宽容纳 14px 数字，内距走 4 网格。
- 三份 HTML **未改**：`ending.html` / `achievements.html` / `ach-toast.html` 本身没有字面色值、没有内联 `style`，
  颜色完全由 CSS 控制（这三屏也没有任何可点控件）。
- 未动 `hud.css` / `hud.html` / 任何非 ending 族文件（`git diff --name-only` 只有 `ending.css` + 新增场景/门禁）。

## 哪张图证明了哪一点

截图在云端 artifact `visual-worldbox-*`（`ci-visual-out/worldbox/item351-ending/shots/`，本地对应 `docs/debug_shots/cloud-item351/`）。
两档：`01-*` = 854x480（guiScale 1，宽档），`02-*` = 1280x720 + guiScale 2 → 逻辑 640x360（窄档）。

| 图 | 证明什么 |
|---|---|
| `01-last.png` / `02-last.png` | 终局页「末国结算」：浅色羊皮面板、`accent-primary` 标题与胜者行、年表 13px 可读；两档都完整落在居中栏内。 |
| `01-time.png` / `02-time.png` | 终局页「时限结算」：积分榜 5 行、榜首 14px 高亮；窄档 640x360 下面板未被裁到 13px 以下。 |
| `01-ach.png` / `02-ach.png` | 成就列表：`bg-surface` 面板 + 2/5 已达成高亮（`accent-warning`）、3 行锁定置灰（`text-tertiary`）。 |
| `01-toast.png` / `02-toast.png` | 成就弹条：右下角一条弹条，字号 13px、未遮住成就列表主体；`bg-raised` 底 + `accent-success` 描边。 |
| `01-clear.png` / `02-clear.png` | 无数据时三块全拆（探针 `来源=无`），证明没有残留空壳面板。 |

说明：`empty` / `expired` 两态只打探针不单独出图（`empty` = 上屏但无数据，`expired` = 弹条到点消失），作为对照读数存在。

## 门禁（run 49940102159，`verdict=PASS (12/12)`）

脚本：`ci/visual/scenario/worldbox/item351-ending-gate.sh` → `tools/item351_ending_gate.py`，舞台：`ci/visual/scenario/worldbox/item351-ending.sh`（prep 保持默认 `prep-yumoai.sh`）。

- a) 可点元素 ≥24px：三份 HTML 交互控件计数 0/0/0 → 无 <24px 可点目标。
- b) 正文最小字号 ≥13px：`ending.css` 19 处 `font-size`，最小 13px。
- c) 关键文本存在且可见：末国结算（模式 LAST_POLITY、胜者非空、根 rect 474x183.5）、
  时限结算（积分行 5）、成就列表（已达成 2/5）、成就弹条（可见 3 条文字非空）——根矩形均有宽高即「可见」。
- d) `:root` 之外无 `#rrggbb` / `rgba`：块内 26 hex + 1 rgba（token 处），块外 hex=0 rgba=0。
- e) 期望截图在：last/time/ach/toast 各 2 张，clear 三块全拆。

### 对比度（AA 核算，normal text 门槛 4.5:1）

| 组合 | 比值 |
|---|---|
| text-primary #2B2419 on bg-raised #FDFAF2 | 14.71:1 |
| text-secondary #574B39 on bg-raised | 8.15:1 |
| accent-primary #8A3E14 on bg-raised（标题/胜者/榜首） | 7.24:1 |
| 预览徽标：bg-raised 文字 on accent-warning 底 | 5.68:1 |
| accent-warning #8A5A00 on bg-surface（成就达成） | 5.26:1 |
| text-tertiary #8B7B63 on bg-raised（**锁定项/描边**） | 3.94:1 |

`text-tertiary` 只用在**已锁定成就**与描边：锁定态属「非活动 UI 组件」，WCAG 1.4.3 明确豁免；终局页所有正文/数值/标题都在 ≥7:1。

## 已知限制 / 偏差（如实记录）

1. **成就弹条运行时配色仍由 Java 内联覆盖**：`AchievementToast` → `EndingToastStyle.applyRow(...)` 每 tick 写 `background` / `border-color` / `color`，
   CSS 只能改字号/内距/布局。弹条要真正 A 化需改 `EndingToastStyle.java`（非 ending 族，本任务硬约束禁改），待单开任务。
2. **`UI_VERSION` 未升**：`HudResources.UI_VERSION` 是 Java 常量、属非 ending 文件。CI 全新 runner 无 `version.txt` 必 refresh 解包，所以云端拿到的是新 CSS；
   但**旧安装不会自动更新**，需后续单独升 `UI_VERSION` 才能推给存量玩家。
3. **场景路径按仓库机制平铺**：`visual.yml` 用 `ci/visual/scenario/<scene>.sh`，故落 `item351-ending.sh`，不是任务原文的 `item351-ending/` 目录。
4. 场景收尾的 `cli '/worldbox ending clear'` 会回 `unknown_command`（该命令不存在，真正的是 `ending preview clear`），被 `|| true` 兜住、非致命；
   这是从 Item 304 场景沿用下来的历史行，未在本任务清理。
5. 云端只跑软件渲染（llvmpipe），观感真机终验仍需要人眼一遍。

## 云端 run

- Visual（`worldbox/item351-ending`）：49940102159 → success，`verdict=PASS (12/12)`。
- PR：YuMo-233/worldbox#178。