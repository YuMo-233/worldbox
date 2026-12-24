# Item 544 · 客户端 UI/UX 全面排查 + 三版设计方案

> 状态：**设计阶段，未改任何产品代码**。本报告供郁酱三选一拍板（skill `ui-design-system` G5）。
> 排查日期：2026-12-24。事实来源：原版反编译源码（MC 1.21.1 / NeoForge 21.1.268，gradle 缓存 sources jar）、本仓 `src/main/java/com/yumo233/worldbox/**` 与 `src/main/resources/worldbox/**`、skill `ui-design-system`、`docs/ui/design-language.md`、`scripts/ui-research/contrast.py`。
> 本机不起 JVM（no-local-jvm），所有需要跑起来才能量的点都标注为「待云端 visual 复核」，不在本报告里拍脑袋给数。

---

## 0. 结论先行（大白话）

1. **「3x / 自动 UI 挡满屏」不是 bug，是原版 + 模组两层叠加的必然结果。** 原版「自动 GUI 缩放」的算法就是「把界面放大到逻辑分辨率刚好压到 320×240 地板为止」——分辨率越高，自动档把界面放得越大（1440p 自动=6 档、4K 自动=9 档，逻辑分辨率都被压到 427×240）。在这个 tiny 逻辑视口上，模组对局设置面板写死 400×230 / 720×440 GUI px，自然占掉 90%+ 屏幕。**根因在「固定 px + 二元 @media 档」，不在某个数值写错。**
2. **「老年人模式 / 什么都太大」同源。** AUI 口径是 1 CSS px = 1 GUI px，字号 13~16px 在高缩放档下被放大成 52~96 物理像素。玩家想全屏高分辨率（更清晰）就被迫接受巨大 UI，二者被 guiScale 一根绳拴死。
3. **输入框深色底黑字/光标看不见**：是 yumoai 聊天输入框的默认样式，本仓 `yumoai-theme.css` 只覆盖了气泡/底色变量，**没覆盖输入框文字色和光标色**——缺口在主题覆盖层，不在 yumoai 内核。
4. **按钮没声音**：全客户端只注册了瀑布环境音（`WorldBoxSounds` 两个 SoundEvent），**UI 交互音效为零**——点击、悬浮、确认、报错、放火都没有声音。
5. **左下角聊天栏疯狂弹后台信息**：命令回执（`CommandReceipts`）、世界读数上下文（`WorldInfo`）、君主进言（`WorldVoice`）、命令回执多路同时往左下/聊天区灌，缺一个「收敛/免打扰」总闸。
6. **语音 / 拍照 / LLM 看图都归 yumoai（依赖库），不归本仓。** 本仓的 `WorldVoice` 是「规则驱动的君主进言文本」，跟麦克风无关；麦克风、拍照发图、LLM 多模态看图都在 `com.yumo233.yumoai` 里。本仓能动的杠杆是「主题覆盖 + 调用 yumoai 的入口/回调」。**「LLM 看不到图片」的根因**：拍照后走的是 `WorldInfo.lastAim` 文本上下文（「刚才对准了哪」），**图片本身没作为图像附件进 LLM**，所以模型只看到一行字、看不到图。

**三版方案一句话**：A「手抄本作坊」延续已拍板暖羊皮纸、重做成中世纪告示板语汇（最有世界盒子味）；B「夜巡星盘」深墨蓝 + 马卡龙微光、仪表化高密度（最像现代策略、信息最强）；C「青瓷纹章」冷青瓷 + 纹章格、瓷砖拼贴（最清爽、防同质化最强）。**三版共用同一套「缩放治理 + 状态矩阵 + 音效 + 输入框修复」地基**，差别在视觉语汇、密度与交互个性。

---

## 1. 排查方法与环境

- 原版缩放源码：从 gradle 缓存 `sourcesAndCompiledWithNeoForge_*_output.jar` 提取 `com/mojang/blaze3d/platform/Window.java`（1.21.1 的 GUI 缩放在这个类，不在 `net.minecraft.client.gui`）、`net/minecraft/client/Options.java`、`Minecraft.java`、`GuiGraphics.java`。
- 模组 UI：`client/ui/`（AuiHud、AuiHudScale、OverlayBudget、GameSetupScreen、SetupButtons、SetupEnter、SetupHitTest、SetupPresets、AiscaffoldBridge）、`resources/worldbox/pages/hud/*.html`、`hud.css`、`aui/yumoai-theme.css`、`audio/WorldBoxSounds.java`、`client/audio/WaterfallAmbience.java`、`advisor/WorldVoice.java`、`client/chat/WorldInfo.java`、`client/ui/CommandReceipts.java`。
- 规范：skill `ui-design-system`（结论区 A~K + 增量结论三套配色基线）；`docs/ui/design-language.md`（Item 351 已落地的 DawnPanchment token 体系）。
- 对比度：沿用 `scripts/ui-research/contrast.py` 的实测口径（正文≥4.5 / 大字≥3 / 非文本 UI≥3，WCAG AA）。

---

## 2. 阶段一（其一）：原版缩放机制（精确，含源码）

### 2.1 关键源码（MC 1.21.1）

`com.mojang.blaze3d.platform.Window`：
```java
public static final int BASE_WIDTH = 320;    // Window.java:35
public static final int BASE_HEIGHT = 240;   // Window.java:36

public int calculateScale(int guiScale, boolean forceUnicode) {   // Window.java:385
    int i = 1;
    while (i != guiScale                      // 到达目标档就停
        && i < this.framebufferWidth
        && i < this.framebufferHeight
        && this.framebufferWidth  / (i + 1) >= 320   // 逻辑宽必须 >= 320
        && this.framebufferHeight / (i + 1) >= 240)  // 逻辑高必须 >= 240
        i++;
    if (forceUnicode && i % 2 != 0) i++;      // Unicode 字体要求偶数档
    return i;
}

public void setGuiScale(double s) {           // Window.java:405
    this.guiScale = s;
    this.guiScaledWidth  = ceil(framebufferWidth  / s);
    this.guiScaledHeight = ceil(framebufferHeight / s);
}
```

`Options.java:685` GUI 缩放选项：`AUTO_GUI_SCALE = 0`，滑条范围 `[0, calculateScale(0,…)]=` 自动档值；显示为「Auto」或数字。**也就是说滑条最高只能拉到自动档，拉不过它。**

`Minecraft.java:1298` `resizeDisplay()`：`setGuiScale(calculateScale(…))` → `screen.resize(getGuiScaledWidth(), getGuiScaledHeight())`。

### 2.2 算法翻译成人话

- **逻辑分辨率 = 物理分辨率 ÷ guiScale**。所有 GUI 用逻辑像素画，渲染时整体放大 guiScale 倍。
- **自动档（guiScale=0）= 把界面尽量放大，直到逻辑分辨率压到 320×240 地板为止**。分辨率越高，自动档选出的 guiScale 越大、逻辑分辨率越小、界面物理尺寸越大。
- **固定档 N**：直接用 N，但受地板约束（逻辑分辨率不会小于 320×240）。

### 2.3 各档实算表（forceUnicode=false，按上面源码逐档推）

| 物理分辨率 | 自动档值 | 自动档逻辑分辨率 | 手动 2 档逻辑 | 手动 3 档逻辑 |
| --- | --- | --- | --- | --- |
| 1280×720 | 3 | 427×240 | 640×360 | 427×240 |
| 1366×768 | 3 | 456×256 | 683×384 | 456×256 |
| 1920×1080 | 4 | 480×270 | 960×540 | 640×360 |
| 2560×1440 | **6** | **427×240** | 1280×720 | 853×480 |
| 3440×1440 | 6 | 574×240 | 1720×720 | 1147×480 |
| 3840×2160 | **9** | **427×240** | 1920×1080 | 1280×720 |

> 读法：1440p / 4K 的自动档把逻辑分辨率**正好压到 427×240 地板**——这是原版故意的（自动=「在不小于 320×240 的前提下把 UI 放到最大」）。郁酱「自动 UI 把屏幕全挡完」就是撞在这条地板上：逻辑视口只剩 427×240，模组面板写死 400×230，占宽 94%、占高 96%。

### 2.4 郁酱「854×480 窗口 + 缩放 2」设计基线 vs 全屏高分辨率

- 设计基线（`setup.html` 注释、`OverlayBudget.java:232`）：854×480 窗口 + GUI 2 档 → 逻辑 427×240，对局面板 400×230 刚好装下（留 6px 底边）。
- 全屏 1440p：自动 6 档 → 逻辑还是 427×240，但**物理像素是 2560×1440**，同样 400×230 的面板物理上放大 6 倍 → 挡满 + 字体巨大。
- 「几乎只有 2x 能玩」：2 档下逻辑 1280×720，面板走 720×440 放大档 = 56%×61%，勉强能玩；3 档逻辑 853×480，面板 720×440 = 84%×92%，开始挡；自动 6 档逻辑 427×240，面板 400×230 = 94%×96%，全挡。

---

## 3. 阶段一（其二）：模组自定义 UI 盘点（带 file:line）

### 3.1 AUI HUD 缩放模型（先讲清「1 CSS px = 1 GUI px」）

- 口径（`AuiHudScale.java` 类注释，2026-12-06 主人定）：**1 个 CSS px 永远等于 1 个 GUI px**，HUD 大小靠 CSS 里的原版控件尺寸锚定（字号 9px、状态条 22px、背包面板 176px），**不自己乘倍率**。
- 唯一补偿：AUI 1.3.2 gui 模式把文档档位夹在 5（`ApricityViewport.gui()` 的 `min(actualGuiScale,5)`），N>5 档时 HUD 只有原版 GUI 的 5/N 大，按 `compensatingZoom = min(4, N/5)` 放大回来（`AuiHudScale.java:44`）。N≤5 返回 1.0。
- 每 tick 由 `AuiHud.compensateHudDocuments()`（`AuiHud.java:441`）对白名单 HUD 文档下发：`applyGuiScaleCompensation`（zoom）→ `applyOverlayBudget`（裸 px 宽高 `--wb-ov-w/--wb-ov-h`）→ `applyViewportTier`（字号档 + 小视口类）。

### 3.2 视口与预算（`OverlayBudget.java`）

- GUI 视口 = 窗口像素 ÷ guiScale（`guiViewportWidth/Height`，:291/:296）。
- 小视口阈值：宽 <512 或 高 <300（`SMALL_VIEWPORT_WIDTH/HEIGHT`，:160/:162）。
- 形态表（从大到小，带占屏比 cap）：
  - PERSISTENT（常驻条，yumoai 对话 HUD / 顶部状态条）：320×104 / 240×52 / 176×22（:211）。
  - RAIL（信息侧栏，事件日志 / 选中面板）：176×106 / 176×73 / 152×63 / 140×44（:229），宽=原版背包 176（:186）。
  - MODAL（弹窗）：360×250 … 200×128 / 贴边 sheet（:216）。
- 小视口收紧 cap：HUD 宽≤0.42、弹窗≤0.50、侧栏≤0.38（:273）；高≤0.10 / 0.55 / 0.30（:282）。
- **这套是「占视口比例」连续驱动的，本身不挡屏**——问题不在这。

### 3.3 真正挡屏的：对局设置面板（固定 px + 二元 @media）

`hud.css:616 .wb-setup`：`width:400px; max-height:230px; top:4px`（基线档，服务 427×240 逻辑视口）；`hud.css:1969` 起一条 `@media (min-height:300px)` 放大档把面板撑到 720×440、字号 9→13/16。
- 这是**二元档**（逻辑高 ≥300 就 720×440，否则 400×230），不是连续比例；
- 在 853×480（3 档）和 427×240（自动 6 档）这两个逻辑视口上，720×440 / 400×230 都占到 84%~96%；
- `setup.html` 顶部注释自己写明「版面约束：逻辑屏幕只有 427×240」——面板是按这个固定视口画的，**没跟真实 GUI 视口走比例**。

### 3.4 控件尺寸与状态现状（状态矩阵 · 盘点，skill G3）

现状：`.wb-btn`（`hud.css:582`）44×14px、字号 9px、`background:rgba(46,54,70,.90)`、`border:1px solid rgba(255,255,255,.30)`，**没有 :hover / :active / :focus / :disabled 视觉**（只有 `.wb-btn-off` 给「落点非法」置灰，:606）。

| 控件 | 悬浮 | 按下 | 选中 | 键盘焦点 | 禁用 | 音效 |
| --- | --- | --- | --- | --- | --- | --- |
| `.wb-btn`（设置/外交按钮，44×14） | ✗ | ✗ | ✗ | ✗ | 仅 `.wb-btn-off` 置灰 | ✗ |
| `.wb-preset`（预设卡按钮） | ✗ | ✗ | 部分（`wb-btn-off`） | ✗ | 同左 | ✗ |
| `.wb-sel-more`（选中面板「更多」） | ✓ `:hover`(:1904) | ✓ `:active`(:1907) | — | — | — | ✗ |
| `.wb-god-pin`（上帝能力钉） | — | — | ✓ `.wb-on`(:1397) | ✓ `.wb-god-focus`(:1404，Java 加类) | — | ✗ |
| `.wb-god-btn`（上帝工具钮） | — | — | ✓ `.wb-selected`/`.wb-on`(:1326/:1332) | — | ✓ `.wb-god-cell-off`(:1512) | ✗ |
| `.wb-input`（设置数字输入，:703） | — | — | — | — | — | ✗ |
| yumoai 聊天输入框 | 未覆盖 | 未覆盖 | — | — | — | ✗ |

**两个硬结论**：
1. **绝大多数可点控件没有任何悬浮/按下反馈**——郁酱「鼠标悬浮不高亮、没有按下去的选中态」属实，且集中在对局设置/外交面板。
2. **键盘焦点只给少数控件、且靠 Java 加类名**（`hud.css:1402` 注释：「AUI 1.3.2 不保证伪类」）。**这意味着 :hover/:active/:focus 伪类在 AUI 里不可靠，状态样式必须走 Java 加类 + 内联 style，不能指望纯 CSS 伪类**——这是三版方案共同的技术约束（skill D4 键盘可达的落地前提）。

### 3.5 音效现状（`WorldBoxSounds.java` / `WaterfallAmbience.java`）

- 全仓注册的 SoundEvent 只有两个：`waterfall_bright` / `waterfall_dark`（复用原版雨声/水下环境音，做瀑布环境音交叉淡化，Item 427）。
- 客户端唯一的 `SoundManager.play` 调用在 `WaterfallAmbience.ensurePlaying`（:110-113，AMBIENT 声源）。
- **UI 交互音效 = 0**：按钮点击、悬浮、确认、报错、放火/灾难按钮，全部无声。郁酱「按钮还没声音」「放火都没音效」属实。

### 3.6 聊天 / 输入框归属与「深色底黑字」缺口

- 左下角聊天面板、麦克风、拍照发图、LLM 多模态**都是 yumoai（`com.yumo233.yumoai`）的功能**，本仓只在 `WorldInfo.java` 里 import 了 `com.yumo233.yumoai.ChatTurn` / `PhotoAim`。
- 本仓的杠杆是 `resources/worldbox/aui/yumoai-theme.css`（仅 2277 字符）：由 `YumoAiTheme.setOverride(...)` 写入运行目录，在 yumoai 自带 chat.css/config.css 之后加载，同特异性后加载者赢。**它只覆盖了气泡/底色/工具块/强调色等 `--ya-*` 变量**。
- **缺口**：没覆盖**输入框文字色（color）与光标色（caret-color）**。yumoai 默认输入框是深色底，若其默认文字/光标也是深色，就出现郁酱说的「深色底 + 黑字/深色光标看不见」。修复方向：在 `yumoai-theme.css` 补 `--ya-input-ink` / `--ya-caret`（或 yumoai 暴露的对应变量）指向样板浅色（DawnParchment 的 `--wb-color-text-primary #2B2419` 系）。**待云端 visual 复核 yumoai 是否暴露输入框/光标变量**（no-local-jvm，本机不验证）。

### 3.7 左下角「后台信息刷屏」来源

| 来源 | 文件 | 行为 |
| --- | --- | --- |
| 命令回执 | `client/ui/CommandReceipts.java` | 把命令成功/失败回执画在左下角一叠淡出小字（Item 255），不受 hud 总开关影响 |
| 世界读数上下文 | `client/chat/WorldInfo.java` | 每 tick 抓「天数/速度/视角/光标/选中/政体 + 最近拍照对准点」拼成文本喂 LLM |
| 君主进言 | `advisor/WorldVoice.java` | 规则驱动，命中阈值吐 0~1 句中文（Item 373），不出网 |
| 命令回执行 | `CommandReceiptLines.java` | 回执的淡出队列 |

- 这几路同时往左下/聊天区灌，缺一个**「免打扰/收敛」总闸**（skill I6 危险操作、F2 信息密度的反面：信息不该刷屏）。郁酱「点一下左下角聊天栏还疯狂弹各种后台信息」= 多路回执 + 读数 + 进言叠加。

### 3.8 语音 / 拍照 / LLM 看图的真实归属

- **麦克风语音**：本仓 `WorldVoice` 是「规则文本进言」，**不是麦克风**。麦克风/实时转写是 yumoai 能力。郁酱要「聊天栏麦克风按钮：点击进语音→再点终止→实时转写进聊天栏+背景声波→结束自动发送→可再编辑/继续语音」——这是 **yumoai 聊天面板的交互改造**，本仓只能从主题/入口配合，**需单独立项给 yumoai**（本报告只给交互规格，见 §5.5）。
- **拍照发图**：`WorldInfo.lastAim` 注释写明「拍完照之后照片不进聊天历史，只有一行文本告诉玩家刚才对准了哪」。**即：拍照 → 生成文本上下文，图片本身不进 LLM。**
- **「LLM 看不到图片」根因**：图片没作为图像附件进多模态请求，模型只收到 `lastAim` 文本。**这是「图片→文本」的降级，不是模型能力问题。** 郁酱要的「拍照不直接发、先存输入框、玩家配好文字再发」+「让 LLM 真看到图」需要 yumoai 支持图像附件 + 本仓把拍照结果从「文本回执」改成「输入框草稿 + 图像附件」。

---

## 4. 痛点逐条根因 + 修复方向（对应郁酱原话，设计层面，不改代码）

| # | 郁酱原话 | 根因（file:line） | 修复方向（设计层） |
| --- | --- | --- | --- |
| 1 | 只有 2x 能玩，3x/自动挡满屏 | 原版自动档把逻辑视口压到 427×240 地板（Window.java:385）+ 对局面板固定 400×230/720×440（hud.css:616/:1969） | **缩放治理**：所有面板改成「占 GUI 视口比例 + cap」连续驱动（复用 OverlayBudget 形态表思路），废二元 @media；见 §5.0 |
| 2 | 老年人模式、什么都太大、占满屏 | 1 CSS px=1 GUI px，字号 13~16px 高缩放档下=52~96 物理 px（AuiHudScale 口径） | 引入**玩家可调「UI 密度档」**（紧凑/标准/宽松），独立于视频 guiScale 控制 UI 物理大小；字号锚定「最小物理可读尺寸」而非逻辑 px |
| 3 | 开始面板太大、字体排版乱 | 同上 + `.wb-btn` 44×14 字号 9px 挤（hud.css:582） | 重排信息层级（skill I2：标题+当前值+chevron；I1：>15 项拆总览/二级）；按钮命中区≥24×24（D1） |
| 4 | 按钮无音效、放火无音效 | UI 音效=0（WorldBoxSounds 只有瀑布） | 新增 UI 音效组：hover 微声 / 点击 / 确认 / 报错 / 灾难（放火用低频轰鸣）；见 §5.6 |
| 5 | 输入框深色底黑字、光标看不见 | yumoai-theme.css 未覆盖输入框 color/caret（§3.6） | 补 `--ya-input-ink`/`--ya-caret` 指向样板浅色；待云端复核 yumoai 变量名 |
| 6 | 对局设置无音效、无反馈、不悬浮高亮、无按下选中态 | `.wb-btn` 无 hover/active/focus（hud.css:582）；AUI 伪类不可靠（:1402） | **全控件状态矩阵**（§5.3）：Java 加类驱动 hover/active/selected/focus/disabled 五态 + 音效 |
| 7 | 点左下角聊天栏疯狂弹后台信息 | 命令回执+读数+进言多路叠加（§3.7） | **聊天收敛总闸**：回执/读数/进言分级（重要=常驻、噪音=折叠进「查看」），免打扰模式 |
| 8 | 语音别配按键、改聊天栏麦克风按钮 | 麦克风是 yumoai 能力，本仓 WorldVoice 是规则文本 | 交互规格见 §5.5（点击进语音→再点终止→实时转写+声波→结束自动发送→可编辑/续说）；需立项 yumoai |
| 9 | 拍照不应直接发、应存输入框再发 | 拍照走 lastAim 文本、图不进 LLM（WorldInfo） | 拍照→存输入框草稿（可编辑）+ 图像附件；「准备好玩意再发」 |
| 10 | LLM 的 AI 说自己看不到图是 bug | 图片没作为图像附件进多模态请求（§3.8） | 同上：接 yumoai 图像附件通道，让模型真收到图 |

---

## 5. 阶段二：三版设计方案

### 5.0 三版共用地基（先于选型，必须都做）

无论选哪版，下面四件是**根因级修复**，郁酱的 1/2/6 号痛点全靠它们：

**① 缩放治理（治「挡满屏/老年人模式」）**
- 把「GUI 视口（物理÷guiScale）」作为唯一尺寸事实源，**所有面板尺寸 = 视口比例 + cap**（照搬 OverlayBudget 形态表：宽≤0.38~0.45、高≤0.30，`OverlayBudget.java:273`），废掉 `hud.css:1969` 的二元 `@media(min-height:300px)`。
- 对局设置面板从「写死 400×230 / 720×440」改成「宽 = clamp(0.34~0.50)×视口宽、高 = clamp(0.40~0.62)×视口高」，任何 guiScale 下都只占屏幕 ~1/3，不再挡满。
- **新增玩家可调「UI 密度档」**（紧凑 0.85 / 标准 1.0 / 宽松 1.15 三档乘子），独立于视频 guiScale：高分辨率玩家把密度调「紧凑」即可在 4K 全屏下拿到小而清晰的 UI，直接解「老年人模式」。密度乘子只作用在模组自绘 UI，不动原版。

**② 全控件状态矩阵（治「无反馈」，skill A5/D4/G3）**
- 每个可点控件五态齐全：default / hover / active(按下) / selected(选中) / disabled，外加 focus 环（≥2px、对比≥3:1，D7）。
- **技术约束**：AUI 1.3.2 伪类不可靠（hud.css:1402），状态一律 **Java 加类 + 内联 style** 驱动（沿用 `.wb-god-focus` 的成熟做法），不写裸 `:hover`。
- 状态层用「同色不同透明度」：hover 8%、press 12%、focus 12%（skill A2）。

**③ UI 音效组（治「无声」）**
- 新增一组轻量 UI 音效（复用原版 SoundEvent 或极短 ogg，不引外部素材）：`ui_hover`（极轻）、`ui_click`、`ui_confirm`、`ui_error`、`ui_danger`（放火/灾难用低频轰鸣 + 短暂预警）。
- 全部可总开关 + 音量独立于环境音；遵循 D5 不延迟信息出现。

**④ 聊天收敛 + 输入框修复（治「刷屏/看不见」）**
- 输入框：`yumoai-theme.css` 补文字色/光标色为样板浅色系（§3.6）。
- 后台信息分级：命令回执成功=轻提示可关、失败=常驻、世界读数/君主进言=折叠进「查看」徽标；提供「免打扰」模式（只留报错）。

### 5.1 方案 A 「手抄本作坊」Scriptorium（延续 DawnParchment）

- **设计语言**：中世纪**告示板 + 卷轴分区**。信息分区像教堂公告板：木框、羊皮纸卷、火漆封条；标题用书籍感衬线（≥20px，F5），正文人文无衬线。
- **配色**（skill 增量结论 A 套，contrast.py 全 PASS）：base `#EFE7D6` / surface `#F7F1E3` / raised `#FDFAF2`；正文 `#2B2419`(12.47:1)；强调赭石 `#8A3E14`、铜绿 `#2F5D50`、朱砂 `#A02020`、金箔 `#8A5A00`。马卡龙只做面/点（薄荷 `#D7F0E0`、蜜桃 `#FFE0C7`、樱粉 `#FFD9E2`），字一律用同色相压深的 ink（C2）。
- **密度**：中。HUD 常驻资源/人口/时间，密度高于 IM 但用分组卡片组织（F2）。
- **字号/间距/圆角**（E1~E5）：字阶 11/12/13/14/16/18/28；间距 4 的倍数；圆角 小 6 / 卡 10 / 弹层 14，一屏≤3 种。
- **状态矩阵**：按钮 default=羊皮底+墨字；hover=叠 8% 赭石；press=叠 12% + 下沉 1px；selected=实色赭石底+近白墨；focus=2px 赭石环；disabled=tertiary `#8B7B63` 字。
- **音效**：点击=木契轻叩、确认=翻页沙沙、报错=蜂鸣、放火=低频火燃。
- **防同质化**（F0~F5）：遮住 logo 是「中世纪工坊」，绝不像微信/Notion；用卷轴分区、火漆、色带做身份（F1/F3）。
- **适合**：想要「最有世界盒子味、叙事感最强」。复用已拍板的 DawnPanchment，落地成本最低。

### 5.2 方案 B 「夜巡星盘」Nightwatch Orrery（NightwatchInk）

- **设计语言**：**仪表 / 星盘**。数据密集、环形进度、刻度盘；像天文仪或战略沙盘仪表。
- **配色**（skill 增量结论 B 套）：base `#12151C` / surface `#191E28` / raised `#222936`（深墨蓝分层，非纯黑，B1/B2）；马卡龙微光做强调（薄荷青/藕粉/薰衣草紫只选一个主强调，C3）。暗色下浮层靠亮度差 + 1px 顶高光/底暗边（B3），分割线 8~12%（B4）。
- **密度**：高。多数值并置、环形进度行（skill H 节：轨道+填充分层、fill vs surface≥4.5、三态齐全）。
- **字号/间距**：同 E1 字阶；暗色正文 primary≥4.5:1（B5）。
- **状态矩阵**：暗色态——default=墨蓝底+浅字；hover=同色相提亮 8%；press=12% + 微光描边；selected=主强调实色+暗字；focus=2px 马卡龙微光环。
- **音效**：点击=黄铜按键、确认=星盘咔哒、报错=低鸣、放火=沉闷轰鸣（暗色氛围更沉）。
- **防同质化**：星盘/仪表语汇 + 暗色分层，不像任何浅色 IM；但**要小心别做成「Linear/深色 Notion」**（F0），靠刻度盘/纹章指针拉开差异。
- **适合**：想要「最像现代策略游戏、信息密度最强、夜间沉浸」。

### 5.3 方案 C 「青瓷纹章」Celadon Heraldry（CeladonGlaze）

- **设计语言**：**瓷砖拼贴 + 纹章格**。界面像青瓷砖墙，每个能力/势力是一枚纹章徽章（盾形/菱形格），分类靠色带 + 形状（C5 色盲可辨：红绿配形状/图标差异）。
- **配色**（skill 增量结论 C 套）：base `#E3EAE4` / surface `#EDF2EE` / raised `#F7FAF7`（冷调低饱和青瓷）；强调用雾蓝/薄荷青/藕粉其一；上帝能力 6 色、势力 8 色做徽章色带（沿用 design-language.md 已定义的 token 结构）。
- **密度**：中低、清爽。长时间盯盘不累（C 套定位）。
- **字号/间距/圆角**：E1~E5；徽章格圆角小 6、卡片 10。
- **状态矩阵**：default=青瓷底+墨字；hover=同色相加深 8%；press=12% + 徽章内凹；selected=纹章点亮（色带变实色+形状加粗）；focus=2px 雾蓝环。
- **音效**：点击=青瓷轻击、确认=玉磬、报错=短鸣、放火=瓷裂 + 低频。
- **防同质化**：**三版里最强**——青瓷 + 纹章格几乎不可能撞脸任何现成软件（F0 最优解）；徽章/盾形格是天然世界观语汇（F1）。
- **适合**：想要「最独特、最清爽、最防同质化」。

### 5.4 三版对比与推荐

| 维度 | A 手抄本作坊 | B 夜巡星盘 | C 青瓷纹章 |
| --- | --- | --- | --- |
| 配色基线 | DawnParchment（已拍板） | NightwatchInk | CeladonGlaze |
| 明暗 | 浅色暖调 | 深色墨蓝 | 浅色冷调 |
| 密度 | 中 | 高 | 中低 |
| 语汇 | 告示板/卷轴/火漆 | 仪表/星盘/环形进度 | 瓷砖/纹章/徽章 |
| 防同质化 | 强 | 中（需防像 Linear） | **最强** |
| 落地成本 | **最低**（复用现成 token） | 中（暗色态全重做） | 中（徽章体系新画） |
| 适合 | 最有世界盒子味 | 信息最强/夜间 | 最独特/最清爽 |

**推荐**：若郁酱要「最快看到效果、延续已拍板方向」→ **A**；要「信息密度和现代感」→ **B**；要「独一无二、最不像别人」→ **C**。三版的地基（§5.0）完全相同，**选型只影响视觉语汇，不影响缩放/状态/音效修复的收益**——可以先定地基，视觉语汇后拍板。

### 5.5 语音交互规格（聊天栏麦克风按钮，供 yumoai 立项）

郁酱原话拆成的规格（本仓不改 yumoai 内核，只给规格 + 本仓配合点）：
1. 聊天栏输入框右侧放**麦克风按钮**（不占游戏按键）。
2. 点一下 → 进入收音态：按钮变红、聊天栏背景出**实时声波图**、转写文字**实时出现在输入框**（可编辑）。
3. 再点一下 → 终止收音 → **自动把转写填入输入框**（不直接发送），玩家可继续编辑或继续语音补充。
4. 玩家点发送才发出；支持「边说边改」。
5. 本仓配合点：`yumoai-theme.css` 给麦克风按钮/声波图配色（跟所选方案）；声波图背景透明度随方案定。

### 5.6 UI 音效清单（供实现，复用原版或极短 ogg）

| 事件 | 音色方向 | 触发 |
| --- | --- | --- |
| `ui_hover` | 极轻点击/纸声 | 悬浮可点控件（可选，默认关） |
| `ui_click` | 木契/按键 | 任意按钮按下 |
| `ui_confirm` | 翻页/玉磬/星盘咔哒 | 确认、开始对局、发送 |
| `ui_error` | 短蜂鸣 | 命令失败、落点非法 |
| `ui_danger` | 低频轰鸣+预警 | 放火、灾难、不可逆操作（配 I6 二次确认） |

---

## 6. skill `ui-design-system` 规范逐条对照

| skill 条目 | 要求 | 本报告/方案如何满足 |
| --- | --- | --- |
| **D1** 点击目标≥24×24 | 硬约束 | 现状 `.wb-btn` 44×14 高仅 14<24 不达标；§5.0 状态矩阵把命中区提到≥24 高（紧凑档也≥20 物理 px，D1 注 I5） |
| **D2** 正文≥13px、关键数值≥14px | 硬约束 | 现状 HUD 字号 13/12（AuiHud.java:540）、设置面板 9px 不达标；三版字阶最低 11（仅非关键标签），正文≥13 |
| **D3** 信息不许为好看而藏 | 硬约束 | 聊天收敛用「折叠+徽标可一级可达」，不直接隐藏；小视口折行进「+N」可展开（现有 SelectionFold 机制保留） |
| **D4** 键盘可达、focus 态、查热键冲突 | 硬约束 | §5.0② 全控件 focus 环（Java 加类，AUI 伪类不可靠）；新增热键前查冲突（现有 `/worldbox` 命令树） |
| **D5** 动效 80~150ms、可关、不延迟信息 | 硬约束 | 沿用 `--wb-motion-fast` + `body.wb-reduce-motion` 归零机制（hud.css:154）；音效/回执不阻塞信息 |
| **D6** 对比度正文4.5/大字3/非文本3 | 硬约束 | 三套配色均 contrast.py 全 PASS（design-language.md §2 实测表） |
| **D7** 焦点环≥2px、对比≥3:1、颜色非唯一载体 | 硬约束 | focus 环 2px accent（hud.css:1404 已有 `.wb-god-focus`）；红绿语义配形状/图标（C5） |
| **E1** 字阶 11/12/13/14/16/18/22/28 | 直接用 | 三版字阶照抄，>28 仅标题 |
| **E2** 行高正文1.5/紧凑1.3 | 直接用 | 面板行高 11px（OverlayBudget.ROW_HEIGHT）配 1.3 |
| **E3** 间距 4 的倍数 | 直接用 | token `--wb-space-*` 已 4 倍数 |
| **E4** 圆角 6/10/14、一屏≤3 | 直接用 | `--wb-radius-sm/md/lg` 已分档 |
| **E5** 描边 1px 低对比 | 直接用 | 现状 border 1px；focus 环才 2px |
| **A2** 状态层同色不同透明度 | 原则 | §5.0② hover 8%/press 12%/focus 12% |
| **A5** 组件状态矩阵五态 | 原则 | §3.4 盘点 + §5.0② 目标五态 |
| **B1~B5** 暗色分层 | 原则 | 方案 B 用（base/surface/raised 三层差 3~6%、非纯黑、亮度差+顶高光、分割线 8~12%、文字三级） |
| **C1~C6** 马卡龙用法 | 原则 | 三版都遵守：马卡龙只做面/点、配 ink、同屏主色相≤3、红绿配形状 |
| **F0~F5** 防同质化 | 原则 | §5.1~5.3 各给语汇 + 判定法；C 最强 |
| **G1~G3** 盘点→token→状态矩阵 | 流程 | §3 = G1（带 file:line）+ G2（复用 design-language.md token）+ G3（状态矩阵） |
| **G4** 2~3 套配色+对比度实测 | 流程 | §5.1~5.3 三套 = G4，contrast.py 实测 |
| **G5** 主人选定 | 流程 | 本报告交付郁酱三选一 |
| **H1~H7** 进度指示器 | 原则 | 方案 B 环形进度/进度行照 H 节（轨道+填充分层、三态、对比断言） |
| **I1~I8** 设置页 IA | 原则 | 对局设置>15 项 → I1 拆「总览+二级」；I2 行=标题+当前值+chevron；I6 放火等危险操作置末+二次确认+动词按钮 |
| **增量结论·三套基线** | 实测配色 | A/B/C 三版分别对应 DawnParchment/NightwatchInk/CeladonGlaze |

---

## 7. 落地建议、风险与未确认项

**优先级（建议实施顺序）**：
1. **地基先行**（§5.0 ①缩放治理 + ②状态矩阵 + ③音效 + ④输入框/收敛）——这三件不管选哪版都要做，且直接解郁酱 1/2/6 号痛点，收益最大。
2. 视觉语汇（A/B/C）后拍板——只改 token 与少量结构，地基不动。

**需要郁酱拍板的取舍**：
- 三版视觉语汇选一（A 最省事 / B 信息最强 / C 最独特）。
- 「UI 密度档」是否要、默认哪档（建议默认「标准」，给紧凑/宽松开关）。
- 音效默认开还是关、是否要悬浮音（建议悬浮音默认关）。
- 聊天收敛的「免打扰」粒度（只留报错 / 折叠读数 / 全收）。

**未确认项（需云端 visual 复核，no-local-jvm 本机不验证）**：
1. yumoai 是否暴露输入框 `color`/`caret-color` 变量（决定 §3.6 修复是改 theme.css 还是要给 yumoai 提 PR）。
2. 各逻辑分辨率下三版面板的实际占屏比（用 .github/workflows 既有 visual 通道在 854×480@2 / 1280×720@2 / 2560×1440@自动 三档截图复核）。
3. AUI 1.3.2 对 Java 加类驱动 hover/active 的渲染稳定性（`.wb-god-focus` 已验证可行，但按钮级全量未压过）。
4. 麦克风/图像附件在 yumoai 的支持度（决定 §5.5/§3.8 是配置还是立项）。

**风险**：
- 缩放治理改的是「尺寸事实源」，动到 OverlayBudget 与所有面板 CSS，回归面大——建议先在对局设置面板单点验证，再推广。
- 暗色方案 B 的对比度需逐对重测（contrast.py 跑 NightwatchInk 全配对），不能只信基线表。
- 音效若引外部素材违反交付物红线（不带生成痕迹/品牌），优先复用原版 SoundEvent。

---

## 附：关键 file:line 索引

- 原版缩放：`com/mojang/blaze3d/platform/Window.java:35-36,385-411`；`net/minecraft/client/Options.java:685-694`；`Minecraft.java:1298-1300`。
- AUI 缩放：`client/ui/AuiHudScale.java`（compensatingZoom、AUI_MAX_DOCUMENT_GUI_SCALE=5）；`client/ui/AuiHud.java:416-475,554-600`；`client/ui/OverlayBudget.java:160-298`。
- 对局面板：`resources/worldbox/pages/hud/hud.css:582-637,703-713,1969-1995`；`pages/hud/setup.html`（427×240 注释）。
- 状态/焦点：`hud.css:1402-1409,1904-1909,1326-1332,1397-1401`。
- 音效：`audio/WorldBoxSounds.java`；`client/audio/WaterfallAmbience.java:110-113`。
- 聊天/输入：`resources/worldbox/aui/yumoai-theme.css`；`client/chat/WorldInfo.java`；`client/ui/CommandReceipts.java`；`advisor/WorldVoice.java`。
- 规范：skill `ui-design-system`；`docs/ui/design-language.md`；`scripts/ui-research/contrast.py`。