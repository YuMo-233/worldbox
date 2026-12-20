# worldbox UI 设计规范（Item 351 阶段②）

> 默认主题：**A 晨光羊皮 DawnParchment**（已拍板）。本文只做规范整理与结构化，不改产品代码、不改配色。
> 事实来源：`docs/reports/ui-overhaul-inventory-worldbox.md`（界面清单、样式与 token 现状、可复用资产、可操作性基线）、`docs/reports/ui-overhaul-design-research.md`（设计哲学、三套配色与令牌骨架、差异化原则）。
> 数值纪律：所有 HEX 与对比度**原样抄自**调研报告第五节 A 套令牌表与其 `scripts/ui-research/contrast.py` 原始实测输出（正文 ≥4.5、大字 ≥3.0、非文本 UI ≥3.0，A 套全部 PASS）。报告里没测过的配对，本文不写对比度。

## 1. 设计原则

1. **世界观优先**：任何视觉决定先答「像不像这个中世纪的沙盘」。色相取自中世纪颜料（赭石、铁胆墨、铜绿、群青、朱砂、金箔），不靠羊皮纸位图与做旧贴图；标题用书籍感衬线（≥20px），正文用人文无衬线。
2. **马卡龙只做点缀**：pastel 只当「面」与「点」，不当「线」与「字」；浅底上承载信息的前景一律用同色相压深的 **ink**；一屏 pastel 主色 ≤2 个 + 1 个强调色。
3. **可操作性优先于装饰**：第 8 节硬约束先于任何美化；信息不因留白而折叠、缩小或用低对比弱化。
4. **信息密度**：HUD 常驻资源/人口/时间，密度高于 Notion/微信，但用「分组卡片」组织，不用长列表。
5. **防同质化判定法**：遮住 logo 与文案后截图，若一眼像微信 / Telegram / Notion / Linear 即不合格，判据与手段见第 9 节。

## 2. 色彩 token

命名规范：`--wb-color-<role>-<variant>`，`role ∈ {bg, text, accent, god, faction}`，`variant` 用语义名而不是色值名（例 `--wb-color-bg-surface`、`--wb-color-accent-danger`、`--wb-color-god-death`）。主题切换只换值不改名：B/C 套与 A 套结构完全一致（26 令牌）。

### 2.1 背景三层（base / surface / raised）

| token | HEX | 用途 | 对比度 |
| --- | --- | --- | --- |
| `--wb-color-bg-base` | `#EFE7D6` | 视口底、地图上方最深一层、日志面板底 | —（承载方，见下表配对） |
| `--wb-color-bg-surface` | `#F7F1E3` | 常驻 HUD 面板底（城市面板、选中详情、日志、上帝面板） | — |
| `--wb-color-bg-raised` | `#FDFAF2` | 浮层/弹层/卡片（放置确认、终局、成就 toast） | — |

三层只用「同色相不同明度」，不加纹理；若要质感，只允许 2–4% 透明噪点叠加且必须可关。

### 2.2 文字三级

| token | HEX | 用途 | 对 bg-base | 对 bg-surface | 对 bg-raised |
| --- | --- | --- | --- | --- | --- |
| `--wb-color-text-primary` | `#2B2419` | 正文、数值、面板标题 | 12.47:1 | 13.62:1 | 14.71:1 |
| `--wb-color-text-secondary` | `#574B39` | 次要说明、键名、提示行 | 6.91:1 | 7.55:1 | 8.15:1 |
| `--wb-color-text-tertiary` | `#8B7B63` | 三级信息、禁用文字（只达大字 3:1 档） | 3.34:1 | 3.65:1 | 3.94:1 |

### 2.3 语义色（主 / 次 / 成功 / 警告 / 危险 / 信息）

| token | HEX | 用途 | 对 bg-raised | 对 bg-base |
| --- | --- | --- | --- | --- |
| `--wb-color-accent-primary` | `#8A3E14` | 主操作、选中态、焦点环、链接 | 7.24:1 | 6.14:1 |
| `--wb-color-accent-secondary` | `#2F5D50` | 次操作、次要标记 | 7.18:1 | 6.09:1 |
| `--wb-color-accent-success` | `#2F6B3A` | 成功、完成、确认 | 6.13:1 | 5.20:1 |
| `--wb-color-accent-warning` | `#8A5A00` | 警告、资源紧张、关键数值强调 | 5.68:1 | 4.82:1 |
| `--wb-color-accent-danger` | `#A02020` | 危险、破坏、删除 | 7.40:1 | 6.27:1 |
| `--wb-color-accent-info` | `#2C5C8A` | 信息、提示、统计 | 6.70:1 | 5.68:1 |

### 2.4 上帝能力 6 色（非文本，图标与描边）

| token | HEX | 用途 | 对 bg-surface |
| --- | --- | --- | --- |
| `--wb-color-god-creation` | `#9A6A00` | 创造 | 4.20:1 |
| `--wb-color-god-destruction` | `#A83A18` | 毁灭 | 5.68:1 |
| `--wb-color-god-life` | `#2F7A45` | 生命 | 4.67:1 |
| `--wb-color-god-death` | `#5A3A7A` | 死亡 | 8.03:1 |
| `--wb-color-god-water` | `#2C6A8A` | 水 | 5.27:1 |
| `--wb-color-god-fire` | `#B5541E` | 火 | 4.39:1 |

### 2.5 阵营 8 色（非文本，旗带与标记）

| token | HEX | 用途 | 对 bg-base |
| --- | --- | --- | --- |
| `--wb-color-faction-crimson` | `#A0342A` | 赤 | 5.65:1 |
| `--wb-color-faction-azure` | `#1F5C8A` | 蓝 | 5.77:1 |
| `--wb-color-faction-verdant` | `#2F6B3A` | 绿 | 5.20:1 |
| `--wb-color-faction-ochre` | `#7A5A12` | 赭 | 5.18:1 |
| `--wb-color-faction-amethyst` | `#5A3A7A` | 紫 | 7.36:1 |
| `--wb-color-faction-teal` | `#146B6B` | 青 | 5.10:1 |
| `--wb-color-faction-ember` | `#8A4A1E` | 橙 | 5.54:1 |
| `--wb-color-faction-rose` | `#8A2A5A` | 玫 | 6.67:1 |

### 2.6 三条用色规则

- **浅底上承载信息的前景必须用同色相压深的 ink**：pastel 只做底与容器，正文、细小图标、数值一律取 ink 版本（A 套 26 个令牌里 22 个是 ink，正是这条的产物）。
- **只按实测配对使用**：语义色当文字/图标时用上表列出的 raised / base 配对；要放到 surface 上，先补跑 `scripts/ui-research/contrast.py` 并更新第 2 节，不许口头断言达标。
- **不新增未登记的色值**：色板登记表 = §2.1–§2.5（26 个）+ §2.7 马卡龙 12 个（Item 372 追加）；要再加色先改 `scripts/ui-research/contrast.py` 的 A 套并重跑审计，把实测对比度写回本节；颜色不得作唯一信息载体，阵营/能力色必须叠第二通道（纹章、图标、文字或位置）。

### 2.7 马卡龙点缀色板（Item 372）

成对登记：`--wb-color-accent-<名>` 只做**面**（底），`--wb-color-accent-<名>-ink` 是同色相压深的**墨**（落在自家面上承载正文/图标）。数值与对比度原样抄自 `scripts/ui-research/contrast.py` 输出（正文阈值 4.5，全部 PASS）：

| 面 token | HEX | ink token | HEX | ink 对自家面 | ink 对 bg-raised |
| --- | --- | --- | --- | --- | --- |
| `--wb-color-accent-mint` | `#D7F0E0` | `--wb-color-accent-mint-ink` | `#14523C` | 7.57:1 | 8.75:1 |
| `--wb-color-accent-peach` | `#FFE0C7` | `--wb-color-accent-peach-ink` | `#7A3A0F` | 6.86:1 | 8.25:1 |
| `--wb-color-accent-sakura` | `#FFD9E2` | `--wb-color-accent-sakura-ink` | `#7A2348` | 7.53:1 | 9.31:1 |
| `--wb-color-accent-sky` | `#D5E9FA` | `--wb-color-accent-sky-ink` | `#17496F` | 7.60:1 | 9.07:1 |
| `--wb-color-accent-lemon` | `#FAF0BC` | `--wb-color-accent-lemon-ink` | `#6B4E00` | 6.72:1 | 7.42:1 |
| `--wb-color-accent-lavender` | `#E6DDF6` | `--wb-color-accent-lavender-ink` | `#4E3078` | 7.95:1 | 9.98:1 |

- **面只做底**：马卡龙与 bg-raised 的亮度差只有 1.10–1.26:1，边界必须由 1px 描边（`text-tertiary` 对 raised 3.94:1）承担，不许拿马卡龙当描边或文字。
- **按功能固定配对**，不按位置随机换色：薄荷 = 常规/成功、蜜桃 = 暖色动作、樱粉 = 危险/战报、天空 = 信息/统计、柠檬 = 高亮/新事件、薰衣草 = 设置/次要；一屏最多 2 个面 + 1 个强调色（§1 第 2 条）。
- **点亮态仍走 §2.3 语义实色 + 近白墨**（6.14:1），马卡龙只用于未选中面与点缀。

## 3. 字号与行高

| 档位 | 用途 | 行高 |
| --- | --- | --- |
| 11px | 非关键辅助标签、单位、角标（不得承载必须读的信息） | 1.3 |
| 12px | 提示行 `.wb-hint`、chip 次要文字、辅助说明 | 1.3 |
| 13px | **正文最小档**（HUD 默认字号；小视口也不得低于 13px） | 1.5 |
| 14px | 关键数值、按钮文字、列表正文 | 1.3 |
| 16px | 面板标题 `.wb-title`、正文强调 | 1.5 |
| 18px | 全屏页区块标题 | 1.5 |
| 28px | 全屏页大标题（可用衬线） | 1.3 |

- 行高：多行正文 1.5，单行 chip / 键值行 / 按钮 / 标题用紧凑 1.3。
- 衬线只用于 ≥20px 的标题，正文不用衬线（小字发虚）。
- 现状取证：`hud.css` 有 49 处 `font-size`、8 档字号，`9px` 出现 24 次是最大违规源；唯一字号入口是 `--wb-hud-font`（高 ≥300 给 13px、小视口 12px），改版后小视口也回到 13px。
- 与调研草案的差异：报告 §六.2 草案写「辅助 ≥12px、正文 ≥14px」；本规范按阶段②任务口径定 **正文 ≥13px**、保留 11px 档（仅限非关键标签），其余不变。

## 4. 间距、圆角、描边、阴影

- **间距**：4 的倍数网格——4 / 8 / 12 / 16 / 24，只管 `padding` / `gap` / `margin`。现状写死的 `gap: 3px`、`padding: 1px 4px` 逐屏收敛。既有布局常量（状态条 22px、`#panel` 顶边 26px、覆盖层预算 `--wb-ov-w` / `--wb-ov-h`、`--wb-diplo-top` / `--wb-diplo-h`）不属于间距网格，保持原值，改硬尺寸会让三块浮层互相压。
- **圆角**：三档 6 / 10 / 14。6 = chip、行内小块、图标按钮；10 = 面板、卡片；14 = 弹层、全屏页容器。现状 `border-radius` 出现 0 次（全直角），迁移时整屏统一，不许一屏混用三档。红线：不得出现 >14px 的药丸圆角（会立刻像 iOS / 微信）。
- **描边**：统一 1px 实线、低对比；装饰线（面板标题下、卡片角花）取 accent 的 20–30% 透明度、矢量 SVG，不用位图。
- **阴影与层级**：浅底（A 套）用「1px 描边 + 微阴影」建层级；深底（B 套夜间）靠三层背景的亮度差（base → surface → raised 逐层变亮），不叠多层阴影。现状 `rgba(0,0,0,0.40~0.55)` 内阴影在 12+ 处逐条硬写，须收口进 token 规则；禁止多层大阴影、发光、做旧噪点当主背景。
- **羊皮纸与四阶段材质（Item 372 e5002，§2.1「不加纹理」的例外）**：顶栏按文明阶段换四套「材质」，不是四色条纹——一阶段原木（木纹 + 板缝）、二阶段羊皮纸（纸纤维 + 焦边）、三阶段砖墙（砖身 + 灰缝）、四阶段金边漆面（金柱 + 金边 + 内辉光）；材质只用 `background-image` 的线性 / 重复线性渐变叠层（AUI 只渲染这两类，内联 SVG 与径向渐变会被丢掉），颜色取 §2 `--wb-color-*` 的通道写进 `rgba()`，不用位图、不引外部资源；关掉只需把 `--wb-parchment-fiber` 置 `none`。卡片 / 按钮 / 标签的层次 = 纸纹渐变（面）+ 1px 描边 + 内高光（inset 1px 半透明亮边）+ 外投影（`--wb-shadow-raised`），不许纯色块平涂。 顶栏 chip（`.wb-status .wb-chip`）是例外：底面只用 `background-color` 纯色，`background-image` 置 `none`，保留描边与阴影，避开 AUI 渐变背景偶发丢画；顶栏本身的四阶段材质不受影响。
- **事件日志（Item 372）**：容器不画外框/底板/阴影，只用 `mask-image` 上下渐隐 + `backdrop-filter: blur()` 做模糊淡入淡出；每条事件是一枚圆角 10–14px 的气泡（无描边、无框、悬浮），可按住顶端把手拖到任意位置（位置持久化、夹在视口内）。

## 5. 动效

- **时长**：交互反馈 80–150ms；任何动效上限 **200ms**。
- **缓动**：ease-out；无回弹、无弹跳。
- **减少动效**：必须提供「减少动效」开关并遵循系统 Reduce Motion；关闭后去掉位移、缩放、回弹，只保留即时状态变化。落地（Item 415）：hud.css 的全局回退把 `--wb-motion-fast` / `--wb-motion-base` 归零（`@media (prefers-reduced-motion: reduce)` 与 `body.wb-reduce-motion` 两个入口），游戏内开关是 `/worldbox ui motion on|off`（AuiHud 同步挂/摘 body 类），Java 驱动的展开（HudReveal）关着时瞬时到终态；机验判据 `HudMotionFallbackTest` 与 `scripts/motion-mode-probe.mjs`。
- **不得延迟信息出现**：数值与状态随 tick 立即出现，动效只作用于已出现内容的过渡；禁止用入场动画遮住或推迟关键信息。
- 事件日志新事件的 1.5 秒高亮是 Java 每 tick 挂类、不是 CSS 动画（inventory §6.5），保留该机制与时长。
- 与调研草案的差异：报告 §三.6 / §四.4 的「180–260ms 慢半拍」在本规范收紧为 ≤200ms 上限，保留 ease-out、无回弹、可关三条。

## 6. 组件状态矩阵

通则：状态只用第 2 节的 26 个令牌组合；焦点态统一 = **2px 焦点环 `--wb-color-accent-primary`**（对 bg-base 6.14:1 ≥ 3:1）；禁用文字一律 `--wb-color-text-tertiary`；表内对比度均为报告实测配对，未测配对不写数字。

**按钮 `.wb-btn`**（现状 44×14px、9px 字，尺寸不达标）

| 状态 | token 组合 |
| --- | --- |
| default | 底 `bg-surface`、文字 `text-primary`（13.62:1）、1px 同色相压深描边 |
| hover | 底 `bg-raised`、文字 `text-primary`（14.71:1） |
| press | 底 `bg-raised`、文字 `text-primary`、无位移无回弹 |
| focus | 2px 焦点环 `accent-primary`（6.14:1），不改底色 |
| disabled | 底 `bg-surface`、文字 `text-tertiary`（3.65:1） |
| selected | 底 `accent-primary`、文字 `bg-raised`（7.24:1） |
| danger | 底 `accent-danger`、文字 `bg-raised`（7.40:1） |

**图标按钮**（现状 `.wb-god-cell` 40×18、`.wb-btn-mini` min-width 22px，均不到 24px 底线）

| 状态 | token 组合 |
| --- | --- |
| default | 透明底、图标 `text-primary`（12.47:1） |
| hover | 底 `bg-surface`、图标 `text-primary` |
| press | 底 `bg-raised`、图标 `text-primary` |
| focus | 2px 焦点环 `accent-primary` |
| disabled | 图标 `text-tertiary` |
| selected | 底 `bg-surface`、图标 `accent-primary`（6.14:1） |
| danger | 图标 `accent-danger`（6.27:1） |

**输入框**（现状 AUI 页面没有 `<input>`，新增时按本表；ApricityUI 的输入框坑见 `docs/debug_md/INDEX.md`：清空要把光标归零、回车要在页面里挂 keydown）

| 状态 | token 组合 |
| --- | --- |
| default | 底 `bg-raised`、文字 `text-primary`（14.71:1）、1px 描边 |
| hover | 底 `bg-raised`、描边加对比（同色相压深） |
| press | 同 default（输入框无按压态） |
| focus | 2px 焦点环 `accent-primary` |
| disabled | 底 `bg-surface`、文字 `text-tertiary` |
| selected | 预填/选区高亮用 `bg-surface`，不新增色 |
| danger | 描边 `accent-danger`（对 bg-raised 7.40:1 ≥ 3:1）+ `text-secondary` 提示行 |

**下拉 / 选择**（现状分类 tab 与目标/事项格都是点选，没有原生 `<select>`）

| 状态 | token 组合 |
| --- | --- |
| default | 底 `bg-surface`、文字 `text-primary` |
| hover | 底 `bg-raised` |
| press | 底 `bg-raised` |
| focus | 2px 焦点环 `accent-primary` |
| disabled | 文字 `text-tertiary` |
| selected | 底 `bg-raised`、文字 `accent-primary`（7.24:1） |
| danger | 文字 `accent-danger`（7.40:1） |

**标签页**（`.wb-god-cat` 能力分类等）

| 状态 | token 组合 |
| --- | --- |
| default | 透明底、文字 `text-secondary`（对 bg-surface 7.55:1） |
| hover | 文字 `text-primary` |
| press | 文字 `text-primary` |
| focus | 2px 焦点环 `accent-primary` |
| disabled | 文字 `text-tertiary` |
| selected | 底 `bg-raised` + 文字 `text-primary` + 2px 下边线 `accent-primary` |
| danger | 文字 `accent-danger` |

**列表项**（`.wb-log-row` / `.wb-diplo-row`）

| 状态 | token 组合 |
| --- | --- |
| default | 透明底、文字 `text-primary` |
| hover | 底 `bg-surface` |
| press | 底 `bg-raised` |
| focus | 2px 焦点环 `accent-primary` |
| disabled | 文字 `text-tertiary` |
| selected | 底 `bg-raised` + 左侧 2px 竖条 `accent-primary` |
| danger | 文字 `accent-danger`（7.40:1） |

**弹层**（`.wb-place`、终局面板、成就 toast）

| 状态 | token 组合 |
| --- | --- |
| default | 底 `bg-raised` + 1px 描边 + 微阴影，标题 `text-primary`、正文 `text-secondary`（8.15:1） |
| hover | 可点区域底 `bg-surface` |
| press | 可点区域底 `bg-surface` |
| focus | 2px 焦点环 `accent-primary` |
| disabled | 同按钮 disabled（`text-tertiary`） |
| selected | 不适用 |
| danger | 标题/描边 `accent-danger`（7.40:1） |

**危险操作**（`.wb-btn-bad`、`.wb-god-cell-danger`、清空重来）

| 状态 | token 组合 |
| --- | --- |
| default | 底 `accent-danger`、文字 `bg-raised`（7.40:1）、1px 同色压深描边 |
| hover | 保持底色，描边加对比（不加新色） |
| press | 同 hover，无位移 |
| focus | 2px 焦点环 `accent-danger`（7.40:1 ≥ 3:1） |
| disabled | 底 `bg-surface`、文字 `text-tertiary` |
| selected | 不适用 |
| danger | 必须二次确认（现状 `ui-reset` → `ui-reset-confirm`、`place-confirm`） |

## 7. 图标与插图

**边界（硬）**

- HUD 与名牌里的 emoji、图标、头像一律**高清**（Twemoji 大图缩着画），禁止 `image-rendering: pixelated`；依据 `hud.css:54-62` 注释、`docs/reports/nameplate-hd.md`、ADR 0012（像素网格只约束远景精灵层）。
- 只有**地图上的远景精灵层**做像素化：`assets/worldbox/textures/sprites/{castle,house,tree}.png`、领土/图层与像素网格（ADR 0010、ADR 0012、`docs/reports/item86-territory-display.md`）。
- 两个世界不许互相污染：高清图不许当像素图放大，像素图不许进 HUD / 名牌。

**尺寸档（现状值，不得再小）**

| 档 | 尺寸 | 用在哪 |
| --- | --- | --- |
| 行内 | 10px（`.wb-ico`，状态条 chip 行高基准） | chip 里的 16 个 UI 图标 |
| 图标按钮 | 点击区 ≥28×28（见第 8 节） | 上帝设置栏、图层/开关按钮 |
| 能力格 / 卡片 | 随格尺寸（`.wb-god-cell` 现状 40×18） | 12 个 `god-*` 能力图标 |

- 资产清单：28 个图标 PNG（16 个 UI 图标 + 12 个 `god-*`）在 `assets/worldbox/textures/gui/icons/`，名单在 `HudResources.java:93-99`；页面用 `<img src="/worldbox/icons/god-*.png">` 引用。
- 与文字间距：4px（4 网格最小档）；现状 `.wb-chip` 的 `gap: 3px` 待收口。
- 插图只用矢量装饰线与令牌色；禁止羊皮纸位图、做旧噪点当主背景、卷轴/火焰等具象 GIF、仿古花体英文。

## 8. 可操作性底线（硬约束，逐条可检查）

| # | 约束 | 检查方法 | 现状 |
| --- | --- | --- | --- |
| 1 | 点击目标 ≥24×24px | 云端 `/api/screen/ui` 取包围盒逐个量 | **不达标**：`.wb-btn` 44×14、`.wb-god-cell` 40×18、`.wb-btn-mini` min-width 22px |
| 2 | 图标按钮 ≥28×28px | 同上 | **不达标**：最小 22px |
| 3 | 正文 ≥13px、关键数值 ≥14px、辅助 ≥12px；11px 只给非关键标签 | grep `font-size` + 量 DOM | **不达标**：`9px` 出现 24 次 |
| 4 | 状态信息默认可见或一级可达 | 截图走查：资源/人口/时间/事件必须常驻或一次点击内出现 | 现状常驻，改版不许折叠 |
| 5 | 全部可点元素有 focus 态（焦点环 ≥2px、≥3:1） | 键盘 Tab 逐个 id 走查 | 现状缺失 |
| 6 | 热键不得冲突 | 对照 inventory §6.1：`B`/`J`/`X`/`E`/`G`/`1`–`8`/`Esc` 已占用（`X` 在界面开着时行为不同） | 新增键位先查表 |
| 7 | 对比度：正文 4.5:1 / 大字 3:1 / 非文本 UI 3:1 | `python scripts/ui-research/contrast.py`（任一不达标非零退出） | A 套全过 |
| 8 | 颜色不作唯一信息载体 | 阵营/能力色必须带纹章、图标或文字 | 待逐屏核 |
| 9 | 交互不变量 | 滚轮先给面板再给相机；状态条 `pointer-events: none` 只有 chip 可点；三块浮层共用 `--wb-ov-w` / `--wb-ov-h`；`#panel` 顶边 26px 留给事件日志；文档拆了必清 `CONTROL_BOXES` | 见 inventory §6.7 |

## 8.1 hover-reveal（Item 408）

- 适用范围：顶栏城市/军队 chip 的标签（`#cities-label` / `#armies-label`），以及时间流速旁 `#ctl-hint` 的说明文字。默认收起：标签 `display:none`，提示只留 24×24 的「?」占位，不占额外版面。
- 展开方式：鼠标悬停目标（提示条同时响应整排控制按钮悬停）或键盘 `H` 轮转焦点（城市 → 军队 → 提示 → 清焦点）。宽度从 0 长到文本实测宽度、透明度 0→1，ease-out，140ms（≤200ms 上限），无回弹。
- 键盘焦点：获得焦点的控件统一用 2px solid `accent-primary`（`outline-offset:-2px`），对比度 ≥3:1；AUI 对整段 `outline` 变量简写不会拆分量，必须写成 `2px solid var(...)` 的形式。
- 颜色：只用 §2 已登记 token。chip hover 边框 `accent-primary`，阴影 `var(--wb-paper-rim), var(--wb-shadow-raised), 0 0 4px var(--wb-color-accent-mint-ink)`；提示条阴影 `var(--wb-paper-rim), 0 0 4px var(--wb-color-accent-primary)`。这是 §4「禁止发光」的受控例外：仅 4px 令牌色阴影，不新增色值。
- 对比度：标签 `accent-mint-ink` on 马卡龙 mint 底、提示文字 `text-secondary` on `bg-surface` 均 ≥4.5:1；边框与焦点环 ≥3:1。
- 减少动效：`/worldbox ui motion off` 关闭后 hover/focus 立即直达展开/收起终态；`/worldbox ui motion on` 恢复。
- 交互不变量：只改 flex 子项宽度，左侧起点固定、向右推开邻居，相邻 chip / 控制按钮 / 提示条矩形不相交；状态条仍 `pointer-events:none`，命中由 Java 的 `CONTROL_BOXES` 决定；文档拆卸或重载时复位三个展开状态与焦点类。
- 探针：`/worldbox ui reveal` 输出 `REVEAL-BEGIN` / `REVEAL-END` 读数；`/worldbox ui rects` 覆盖 `#chip-cities` / `#chip-armies` / 标签 / 提示文字（隐藏项跳过）。云端场景 `worldbox/item408-hover` 与对应 gate 断言默认收起、展开、移开恢复与矩形不相交。

## 9. 防同质化判定

判定流程：遮住 logo 与全部文案 → 灰度截图 → 看 3 秒，问「像不像微信 / Telegram / Notion / Linear」；任一是即不合格，回第 1 节原则返工。

五条区分手段：

1. **布局结构**：地图永远是第一层画布，面板是浮在地图上的羊皮纸卡片；不用左侧抽屉式导航（微信/Telegram/Linear 都是侧栏或列表）。
2. **信息密度**：HUD 常驻资源/人口/时间，密度高于 Notion/微信；用分组卡片组织，不用 Linear 的长列表。
3. **装饰语汇**：双线分隔 + 角花 + 阵营纹章 + 上帝能力辐射盘——这四家都没有装饰语汇，是最强识别点。
4. **动效节奏**：80–150ms、ease-out、无回弹、可关（Linear/Telegram 更快且带弹，Notion 几乎无）。
5. **颜色签名**：阵营 8 色 + 上帝 6 色做「色 + 符号」双编码，形成独特视觉签名，不靠单色块。

逐一对标：不像微信（无会话列表骨架，地图画布 + 密集 HUD）；不像 Telegram（无气泡、无弹动效，用纹章与旗带表身份）；不像 Notion（高信息密度、暖/暗底、有装饰语汇）；不像 Linear（暖度与装饰语汇是硬区分，多色语义色）。

## 10. 落地与验收流程

1. **先引入 `:root` token**：新建统一变量表，A 套 26 个 `--wb-color-*` 一次写全。现状是「零颜色变量 + Java 每 tick 下发内联布局变量」（inventory §2.2），颜色全是字面量；token 落 CSS 根，Java 不再下发颜色值。
2. **逐屏替换硬编码**：先共享类（`.wb-panel` / `.wb-title` / `.wb-hint` / `.wb-row` / `.wb-btn` / `.wb-chip` / `.wb-ico`），再按 `status` → `panel`/`selpanel` → `eventlog` → `maplayer` → `god` → `place` → `setup` → `diplomacy` → `ending`/`achievements` 顺序，一屏一 PR 可回退。
3. **每屏云端截图 + 视觉门禁**：`gh workflow run visual.yml -f scene=worldbox/three-cities -f seed=20261206`；门禁只认透视干净帧（01/05/06），正交（02）退结构判据；云端只跑软件渲染（Xvfb + Mesa llvmpipe），**UI 观感仍须本机人眼终验**；开/关对照图必须同机位、同一世界时间。
4. **回归第 8 节清单**：每屏过 9 条（包围盒、字号、focus、热键、对比度脚本、颜色第二通道、交互不变量）。
5. **门禁条目**：新增数值写进 `GATES.md` 末尾，编号取现有最大号 +1，不改已有条目。
6. **页面内容一改必须升 `HudResources.UI_VERSION`**（解包版本，inventory §1），否则客户端不解包新页面。
7. **界面清单 → 组件 → token 组映射**：

| 界面（文件 / root） | 组件 | 主要 token 组 |
| --- | --- | --- |
| `status.html` `.wb-status`（顶部状态条） | `.wb-chip` / `.wb-ico` / `.wb-txt` / `.wb-num` | `bg-surface`；`text-primary`/`text-secondary`；`accent-warning`（关键数值，`.wb-num` 现 `#ffd24a` 需收口） |
| `selection.html` `#panel`（左侧城市面板） | `.wb-panel` / `.wb-title` / `.wb-row` / `.wb-key` / `.wb-val` / `.wb-hint` | `bg-base` + `bg-surface`；`text` 三级；`accent-primary` |
| `panel.html` `#selpanel`（右侧选中详情） | `.wb-sel` / `.wb-sel-more` / `sel-more-city` / `sel-more-army` | `bg-raised`；`text-primary`/`text-secondary` |
| `eventlog.html` `#eventlog`（事件日志，12 行固定） | `.wb-log-*` / `chip-war` / `chip-mine` | `bg-base`；`text` 三级；`accent-info` + `accent-danger`（过滤 chip 选中态） |
| `god.html` `#god`（上帝面板） | `.wb-god-settings` / `.wb-god-cat` / `.wb-god-grid` / `.wb-god-cell` / `.wb-god-ico` | `bg-surface` + `bg-raised`；`god` 6 色；`accent-danger`（危险能力）；`accent-primary`（选中格） |
| `maplayer.html`（图层行 + 联盟图例） | 图层行 / 图例 | `bg-base`；`text-secondary`；`faction` 8 色 |
| `place.html` `.wb-place`（放置确认） | `.wb-place-actions` / `.wb-btn` / `.wb-btn-ok` | `bg-raised`；`text-primary`/`text-secondary`；`accent-primary`（确认）/ `accent-danger`（取消） |
| `setup.html` `.wb-setup`（对局设置） | `.wb-card` / `.wb-card-name` / `.wb-card-detail` / `.wb-preset` / `.wb-btn` / `.wb-adv-toggle` / `ui-reset-confirm` | `bg-surface` + `bg-base`；`text` 三级；`accent-primary` |
| `diplomacy.html` `.wb-diplo`（外交） | `.wb-diplo-cols` / `-col` / `-row` / `-targets` / `-kinds` / `#ui-send` | `bg-surface` + `bg-raised`；`text` 三级；`accent-success` / `accent-secondary` / `accent-danger` |
| `ending.html` + `ending.css`（终局） | `.wb-end*` | `bg-raised`；`text-primary`/`text-secondary`；`accent-primary` |
| `achievements.html`（成就清单） | `.wb-ach*` | `bg-surface`；`text` 三级；`accent-warning` |
| `ach-toast.html`（成就 toast，3 行） | `.wb-ach-toast` | `bg-raised`；`text-primary`；`accent-success` |
| 名牌（世界空间，非 AUI：`NameplateRenderer` / `NameplateTextLayout`） | 牌面 / 头像 / 军队胶囊 | 高清 emoji + `faction` 8 色；**禁用像素化**（ADR 0006 / ADR 0012） |

留白与边界：名牌渲染细节与 `ending.css` 全量未逐函数盘点（inventory §7），逐屏替换时以源码为准。
