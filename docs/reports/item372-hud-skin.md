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
- `docs/ui/design-language.md` §2.7 马卡龙色板（含实测对比度）、当时的 §4 允许 2–4% 纸纹叠层；`scripts/ui-research/contrast.py` 加 macaron/macaronInk 审计行。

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
- 顶栏 `.wb-status` 按快照中最高城市 tier 换材质，无城市按 1。`AuiHud.applyStatusEra` 只在阶段变化时切换状态页 body 的 `wb-era-1` 至 `wb-era-4`，不依赖 chip 文案是否变化。四阶段依次是原木（木纹 + 板缝）、羊皮纸（纸纤维 + 焦边）、砖墙（砖身 + 灰缝）、金边漆面（金柱 + 金边 + 内辉光）。
- `hud.css` 的顶栏底色走 `--wb-parchment-base`，材质由 `--wb-parchment-fiber` / `--wb-parchment-sheen` / `--wb-parchment-edge` 叠成，纸边内阴影走 `--wb-parchment-rim`。按 `docs/ui/design-language.md` §4，叠层只用 AUI 支持的线性 / 重复线性渐变，不用内联 SVG、径向渐变或外部资源；面板等仍可用 `--wb-paper-fiber`、`--wb-paper-rim`。
