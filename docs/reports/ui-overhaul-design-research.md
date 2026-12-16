# WorldBox UI 大改版 · 外部设计哲学与配色调研（Item 351 / 子任务 C）

> 范围：仅做设计规范素材，不含产品代码、不改任何界面。所有对比度与色值频次数字均由仓库脚本 `scripts/ui-research/contrast.py` 生成，本文粘贴其原始输出；外部结论均附来源链接。运行方式：`python scripts/ui-research/contrast.py`（任一配对不达标即非零退出，可直接当门禁用）。

## 0 结论先行（给拍板用）

- 三套候选配色 **全部通过 WCAG 2.1 AA**：正文 ≥4.5、大字 ≥3.0、非文本 UI ≥3.0，无一项 FAIL（见第五节脚本输出）。
- 三套共用同一套令牌骨架——**背景 3 层 / 文字 3 级 / 强调 6 色 / 上帝能力 6 色 / 阵营 8 色**；切换主题只换值、不改结构，前端一次接入即可换肤。
- 推荐主线：**A 晨光羊皮 = 日间默认，B 夜巡墨蓝 = 夜间与沉浸，C 青瓷釉彩 = 清爽备选**。
- 核心纪律（贯穿全文）：马卡龙/柔和色 **只做填充与点缀，不做浅底上的正文与细小图标**；浅底上承载信息的前景一律用同色相压深的 **ink 深墨**版本，对比度自然过线。这一点由脚本频次印证：浅色 A/C 里约 85% 的令牌是 ink，深色 B 里约 85% 是 mid/pastel。

## 一、大厂设计哲学与规范要点

> 每个系统提炼七维：色彩语义、字号阶梯、间距网格、圆角与阴影、动效原则、信息密度、无障碍底线。数值以各自官方文档为准，链接见文末。

### 1.1 Apple Human Interface Guidelines（HIG）
- **色彩语义**：语义色按用途命名而非色值。文字分四级 label / secondaryLabel / tertiaryLabel / quaternaryLabel；背景三层 systemBackground / secondarySystemBackground / tertiarySystemBackground；状态色 systemBlue/Red/Green/Orange；深浅色模式自动翻转（[HIG Color](https://developer.apple.com/design/human-interface-guidelines/color)）。
- **字号阶梯**：Dynamic Type 共 11 级，Large Title 34 → Caption2 11；标题用 semibold，正文 Body 17（[HIG Typography](https://developer.apple.com/design/human-interface-guidelines/typography)）。
- **间距网格**：8pt 基线（4pt 半格），配合安全区与自适应布局。
- **圆角与阴影**：连续圆角（cornerCurve continuous）；层级主要靠材质（materials）与 vibrancy，而非重阴影。
- **动效原则**：有目的、物理化、可中断；尊重「减弱动态效果」。
- **信息密度**：偏低，内容优先、留白充足。
- **无障碍底线**：支持 Dynamic Type 缩放与 VoiceOver；颜色不作唯一信息载体。

### 1.2 Material Design 3（含 Expressive）
- **色彩语义**：主/次/第三色各带 on- 与 -container 成对；error 与 error-container；surface / surface-variant；outline / outline-variant；由种子色生成 0–100 色调板（tonal palette）。Expressive 更强调动态配色与情绪化强调色（[M3 色彩角色](https://m3.material.io/styles/color/roles)、[M3](https://m3.material.io/)）。
- **字号阶梯**：Display 57/45/36、Headline 32/28/24、Title 22/16/14、Body 16/14/12、Label 14/12/11（字号/行高，[M3 字号令牌](https://m3.material.io/styles/typography/type-scale-tokens)）。
- **间距网格**：4dp 基准，常用 4/8/12/16/24。
- **圆角与阴影**：形状比例（shape scale）从 none 到 full；层级用「色调高度」（tonal elevation，给表面叠主色）而非重阴影。
- **动效原则**：表达性缓动、有回弹，容器变换（container transform）。
- **信息密度**：中等，卡片化。
- **无障碍底线**：动态配色保证 on-color 对比；触控目标 48dp。

### 1.3 Microsoft Fluent 2
- **色彩语义**：别名令牌分组——NeutralBackground1–6 表层级背景、SubtleBackground、BrandBackground；状态色 danger/success/warning/info 各带 hover/pressed；前景色分级（[Fluent 2 色彩令牌](https://fluent2.microsoft.design/color-tokens/)）。
- **字号阶梯**：Caption 10/12、Body 14/16、Subtitle 16/20、Title 24/28/32、LargeTitle 40、Display 68。
- **间距网格**：4px 基准，常用 4/8/12/16/20/24。
- **圆角与阴影**：圆角 4/8；阴影分 shadow2/4/8/16/28/64 多级。
- **动效原则**：Fluent motion 曲线（cubic-bezier），区分「生产力」与「沉浸」两套节奏。
- **信息密度**：中高，偏生产力工具。
- **无障碍底线**：令牌级对比、键盘可达、焦点可见。

### 1.4 IBM Carbon Design System
- **色彩语义**：background / layer（层级）/ field / border-subtle / text-primary·secondary·placeholder·helper；support-error/success/warning/info 各带状态色；**用「分层」表深度，几乎不用阴影**（[Carbon 色彩令牌](https://carbondesignsystem.com/building-blocks/foundations/color/tokens)）。
- **字号阶梯**：productive 与 expressive 两套 type set——caption 12、label 12/14、body-compact 14、body 16、heading 14/16/20/28/36、display 42/54/76/92（[Carbon 字号](https://carbondesignsystem.com/building-blocks/foundations/typography/type-sets)）。
- **间距网格**：2/4/8/12/16/24/32/40/48，8px 主网格。
- **圆角与阴影**：圆角极小（0–8），深度靠 layer 颜色分层。
- **动效原则**：克制、功能性，标准 ease。
- **信息密度**：高，数据密集型。
- **无障碍底线**：对比严格；层级靠色阶而非仅阴影，对色弱更友好。

### 1.5 Atlassian Design System
- **色彩语义**：background.*（neutral/sunken/brand/danger…）、text.*（primary/subtle/subtlest/inverse/link）、border.*、elevation.surface/raised/overlay/sunken；状态色 danger/success/warning/information（[Atlassian 令牌](https://atlassian.design/components/tokens/all-tokens)）。
- **字号阶梯**：heading 与 body 分离，正文以 14 为主。
- **间距网格**：4px 基准（space.025=2 … .100=8 … .200=16 … .400=32 … .800=64，[Atlassian 间距](https://atlassian.design/foundations/spacing)）。
- **圆角与阴影**：elevation 以 surface/raised/overlay 分层 + 轻阴影（[Atlassian 高度](https://atlassian.design/foundations/elevation)）。
- **动效原则**：短促、功能性，强调「减少动画」选项。
- **信息密度**：中高，协作工具。
- **无障碍底线**：AA 对比、焦点环、键盘导航。

### 1.6 Shopify Polaris
- **色彩语义**：bg / bg-surface / bg-surface-secondary、text/secondary/subdued、border/border-subdued、icon；状态色 critical/success/warning/info/attention、interactive（[Polaris 色彩](https://polaris-react.shopify.com/tokens/color)）。
- **字号阶梯**：headingXs…3xl；bodySm 12 / bodyMd 14 / bodyLg 16（[Polaris 字号](https://polaris-react.shopify.com/design/typography)）。
- **间距网格**：space-025=1 … 100=4 / 200=8 / 300=12 / 400=16 / 500=20 / 600=24 / 800=32 / 1000=40。
- **圆角与阴影**：radius 100=8 / 200=12 / 300=16 / 500=20 / full；shadow-100/200/300 三级。
- **动效原则**：轻量，以状态反馈为主。
- **信息密度**：中等，商家后台。
- **无障碍底线**：AA、focus ring、语义化状态。

### 1.7 Linear
- 说明：Linear **未公开完整设计规范**，以下按产品界面与公开品牌资料归纳（[linear.app](https://linear.app/)）。
- **色彩语义**：深色优先，低饱和中性灰阶 + 单一品牌强调色（靛蓝系）；几乎无彩色，靠明度分层。
- **字号阶梯**：紧凑，正文约 13–14，标题与正文差距小。
- **间距网格**：4px 基准，密度很高。
- **圆角与阴影**：小圆角、极轻阴影 + 1px 发丝边框表层级。
- **动效原则**：快、克制、几乎无弹跳；键盘优先。
- **信息密度**：很高（issue 列表密集）。
- **无障碍底线**：对比达标、键盘可达；整体走「精致暗色」路线。

### 1.8 Notion
- 说明：Notion 无完整公开设计规范，据产品与帮助文档归纳（[notion.com](https://www.notion.com/)）。
- **色彩语义**：黑白灰中性底 + 十种「文本色/背景高亮色」（gray/brown/orange/yellow/green/blue/purple/pink/red），背景高亮是低饱和浅色块。
- **字号阶梯**：内容级 heading 与正文，正文约 16，行高宽松。
- **间距网格**：块（block）级留白，宽松。
- **圆角与阴影**：小圆角（3–8），几乎无阴影，靠分隔线与留白。
- **动效原则**：极少、温和。
- **信息密度**：低，文档优先、留白大。
- **无障碍底线**：AA；浅色高亮块上的文字需选对配色对。

### 1.9 共性小结
- **共性**：①令牌按「用途」命名而非色值；②三层背景 + 文字分级；③一组语义状态色（成功/警告/危险/信息）；④4/8 网格；⑤AA 对比为底线。
- **分野**：深度表达哲学不同——Carbon 用「分层色」，Material 用「色调高度」，Linear 用「发丝边框」，Apple 用「材质模糊」；信息密度从 Notion（低）到 Linear/Carbon（高）。WorldBox 取 Carbon 的分层 + Linear 的边框纪律 + Apple 的克制动效，避开 Notion 的过大留白与 Material 的强弹动效。

## 二、马卡龙色系的系统化用法

先定义口径：本文的「马卡龙/柔和色」= 高明度（HSL 亮度约 78–92）、中低饱和（S 约 30–55）的粉/薄荷/淡黄/淡紫/天蓝一类。它的通病是「一铺就廉价、一浅就糊字」。系统化做法如下。

1. **分工：pastel 只当「面」与「点」，不当「线」与「字」**。pastel 用于大色块填充、选中态容器、图标底；浅底上的正文与细小图标一律用**同色相压深的 ink 版本**（亮度降到 30–45）。脚本频次即为证据：浅色 A/C 的 26 个令牌里 22 个是 ink，深色 B 里 22 个是 mid/pastel——浅底靠 ink 承载信息，深底靠亮色承载信息。
2. **防廉价的四招**：①一屏内 pastel 主色 ≤2 个 + 1 个强调色，色相越少越高级；②pastel 之间用中性底隔开，不满屏铺；③给每个 pastel 块加 1px 同色相压深的发丝描边，去掉「塑料感」；④控制面积——pastel 大面积只给容器/选中态，不给每个按钮都上色。
3. **对比度**：pastel 填充上的文字必须走 ink。脚本实测：A/C 的 ink 正文对各自 pastel 底为 4.8–14.7:1，充分过 4.5。
4. **色盲可辨**：禁止只用「红-绿」「蓝-紫」做唯一区分；每色必须叠加**第二通道**——图标形状、点阵纹理、文字标签或位置。阵营 8 色每色配一个纹章符号，就是为此。
5. **深色底上怎么用**：pastel 在深底上**反转为「高亮前景」**——作发光、描边、图标、或 surface 上叠 8–12% 色相的微光底，**不要大面积铺**（会脏、会糊）。B 套即此路线：bg 墨蓝，pastel 作图标与强调，实测 7–14:1。
6. **层级映射**：pastel 做 `-container`（容器色），ink 做 on-container/文字，中间态用 mid（如 hover）。这与 Material 3 的 container/on-container 成对思路一致，但取值改为「低饱和高明度」配方。

## 三、与世界盒子 + 中世纪氛围的融合

**原则：不靠做旧贴图、不靠羊皮纸纹理**，靠「色彩 + 字体 + 边角 + 装饰线」的克制表达。全部可 token 化。

1. **色相取自中世纪颜料，而非滤镜**：赭石（ochre / terracotta）、铁胆墨（iron-gall，近黑偏暖）、铜绿（verdigris 青绿）、群青（ultramarine 深蓝）、朱砂（vermilion 偏暖红）、金箔（gold 暗金）。这些直接映射为 accent / god / faction 令牌（如 A 套 accent.primary 用朱砂赭 `#8A3E14`、secondary 用铜绿 `#2F5D50`）。
2. **背景**：温中性底（A）或墨蓝底（B），三层只用「同色相不同明度」，**不加纹理**；若要一点质感，只允许 2–4% 透明的噪点叠加，且必须可关。
3. **字体**：标题用有「书籍感」的衬线（思源宋体 / Spectral 一类）做 display，正文用人文无衬线保可读；衬线只用于大字号（≥20px），正文不用衬线以免小字发虚。
4. **边角**：小圆角 2–4px，或直角 + 1px 双线描边做出「刻」感；**避免大圆角药丸**（药丸会立刻像 iOS / 微信）。
5. **装饰线**：用矢量「细分隔线 + 角花」（SVG，非位图），只出现在面板标题下与卡片四角；颜色取 accent 的 20–30% 透明度，绝不喧宾夺主。
6. **动效**：慢半拍、有重量感——180–260ms、ease-out、**无回弹**，像翻页而不是弹窗。
7. **禁止清单**：羊皮纸位图、做旧噪点当主背景、卷轴/火焰等具象 GIF 装饰、仿古花体英文。

## 四、差异化原则（不能一眼像微信 / Telegram / Notion / Linear）

**逐一对标：**
- **不像微信**：微信 = 会话列表 + 稀疏留白 + 绿白。我们 = 地图画布为主 + 悬浮密集 HUD + 中世纪装饰线；没有「聊天列表」骨架。
- **不像 Telegram**：Telegram = 聊天气泡 + 蓝白 + 弹性动效。我们 = 无气泡、动效克制无弹、用纹章与旗带表身份。
- **不像 Notion**：Notion = 白纸文档 + 大量留白 + 十色高亮块。我们 = 高信息密度面板 + 暖/暗底 + 装饰语汇，密度明显更高。
- **不像 Linear**：Linear = 冷灰暗底 + 单一靛蓝 + 发丝边框 + issue 列表。我们 = 暖/墨蓝 + 多色阵营/上帝语义色 + 纹章装饰；**暖度与装饰语汇是硬区分**。

**可落地区分手段：**
1. **布局结构**：地图永远是第一层画布，面板是浮在地图上的「羊皮纸卡片」（A）或「羊皮灯箱」（B），**不用左侧抽屉式导航**（微信/Telegram/Linear 都是侧栏或列表）。
2. **信息密度**：HUD 常驻显示资源/人口/时间，密度高于 Notion/微信，但用「分组卡片」而非 Linear 的长列表来组织。
3. **装饰语汇**：双线分隔 + 角花 + 阵营纹章 + 上帝能力辐射盘；这四家都没有装饰语汇，这是最强识别点。
4. **动效节奏**：180–260ms、无回弹、可关；Linear/Telegram 更快且带弹，Notion 几乎无——我们的「慢半拍」成为识别。
5. **颜色签名**：阵营 8 色 + 上帝 6 色做成「色 + 符号」双编码，形成独特视觉签名，而非单靠色块。

## 五、三套候选配色系统

三套结构完全一致（背景 3 层 / 文字 3 级 / 强调 6 色 / 上帝 6 色 / 阵营 8 色 = 26 令牌），仅取值不同。下方每套附令牌全表，随后附脚本原始实测输出。

### 五.1 配色 A —— 晨光羊皮 DawnParchment（浅色暖底）

**一句话调性**：暖白手抄本色调，适合日间主界面与新手引导，像摊开的羊皮书而不是手机 App。

| 分类 | 令牌 | HEX | 用途 |
| --- | --- | --- | --- |
| 背景层 | 背景·底层 base | `#EFE7D6` | 画布/面板/浮层卡片底色 |
| 背景层 | 背景·中层 surface | `#F7F1E3` | 画布/面板/浮层卡片底色 |
| 背景层 | 背景·浮层 raised | `#FDFAF2` | 画布/面板/浮层卡片底色 |
| 文字级 | 文字·主 | `#2B2419` | 正文/次要说明/三级信息 |
| 文字级 | 文字·次 | `#574B39` | 正文/次要说明/三级信息 |
| 文字级 | 文字·三级（≥3:1） | `#8B7B63` | 正文/次要说明/三级信息 |
| 语义强调 | 强调·主 | `#8A3E14` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·次 | `#2F5D50` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·成功 | `#2F6B3A` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·警告 | `#8A5A00` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·危险 | `#A02020` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·信息 | `#2C5C8A` | 操作与图标（承载文字，≥4.5） |
| 上帝能力 | 创造 creation | `#9A6A00` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 毁灭 destruction | `#A83A18` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 生命 life | `#2F7A45` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 死亡 death | `#5A3A7A` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 水 water | `#2C6A8A` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 火 fire | `#B5541E` | 能力图标与描边（非文本，≥3） |
| 阵营色 | 赤 crimson | `#A0342A` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 蓝 azure | `#1F5C8A` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 绿 verdant | `#2F6B3A` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 赭 ochre | `#7A5A12` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 紫 amethyst | `#5A3A7A` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 青 teal | `#146B6B` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 橙 ember | `#8A4A1E` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 玫 rose | `#8A2A5A` | 阵营旗带/标记（非文本，≥3） |

### 五.2 配色 B —— 夜巡墨蓝 NightwatchInk（深色）

**一句话调性**：深墨蓝底配马卡龙微光，适合夜间、沉浸与战斗高光，像烛光下的沙盘。

| 分类 | 令牌 | HEX | 用途 |
| --- | --- | --- | --- |
| 背景层 | 背景·底层 base | `#12151C` | 画布/面板/浮层卡片底色 |
| 背景层 | 背景·中层 surface | `#191E28` | 画布/面板/浮层卡片底色 |
| 背景层 | 背景·浮层 raised | `#222936` | 画布/面板/浮层卡片底色 |
| 文字级 | 文字·主 | `#ECE7DC` | 正文/次要说明/三级信息 |
| 文字级 | 文字·次 | `#BAB4A7` | 正文/次要说明/三级信息 |
| 文字级 | 文字·三级（≥3:1） | `#8B8578` | 正文/次要说明/三级信息 |
| 语义强调 | 强调·主 | `#E8B96A` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·次 | `#8FD3C1` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·成功 | `#7FD18B` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·警告 | `#F0C060` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·危险 | `#FF8A8A` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·信息 | `#8FBEFF` | 操作与图标（承载文字，≥4.5） |
| 上帝能力 | 创造 creation | `#F2C86B` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 毁灭 destruction | `#FF8F6B` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 生命 life | `#86D89A` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 死亡 death | `#C39BFF` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 水 water | `#78C6F0` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 火 fire | `#FF9A5A` | 能力图标与描边（非文本，≥3） |
| 阵营色 | 赤 crimson | `#FF7A7A` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 蓝 azure | `#8FB4FF` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 绿 verdant | `#7FD88F` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 赭 ochre | `#E8C15A` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 紫 amethyst | `#C79BFF` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 青 teal | `#63D6C4` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 橙 ember | `#FFA45C` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 玫 rose | `#FF8FC4` | 阵营旗带/标记（非文本，≥3） |

### 五.3 配色 C —— 青瓷釉彩 CeladonGlaze（浅色冷底）

**一句话调性**：青瓷冷调低饱和，适合长时间盯盘的策略视图，清爽但不刺眼。

| 分类 | 令牌 | HEX | 用途 |
| --- | --- | --- | --- |
| 背景层 | 背景·底层 base | `#E3EAE4` | 画布/面板/浮层卡片底色 |
| 背景层 | 背景·中层 surface | `#EDF2EE` | 画布/面板/浮层卡片底色 |
| 背景层 | 背景·浮层 raised | `#F7FAF7` | 画布/面板/浮层卡片底色 |
| 文字级 | 文字·主 | `#1E2A26` | 正文/次要说明/三级信息 |
| 文字级 | 文字·次 | `#46564F` | 正文/次要说明/三级信息 |
| 文字级 | 文字·三级（≥3:1） | `#75867E` | 正文/次要说明/三级信息 |
| 语义强调 | 强调·主 | `#1F6F5C` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·次 | `#3A5A8A` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·成功 | `#2F6B3A` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·警告 | `#7A5A00` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·危险 | `#A03030` | 操作与图标（承载文字，≥4.5） |
| 语义强调 | 强调·信息 | `#2C5C8A` | 操作与图标（承载文字，≥4.5） |
| 上帝能力 | 创造 creation | `#8A6A00` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 毁灭 destruction | `#A84A28` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 生命 life | `#2F7A45` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 死亡 death | `#5A3A7A` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 水 water | `#1F6A8A` | 能力图标与描边（非文本，≥3） |
| 上帝能力 | 火 fire | `#B5541E` | 能力图标与描边（非文本，≥3） |
| 阵营色 | 赤 crimson | `#A0342A` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 蓝 azure | `#1F5C8A` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 绿 verdant | `#2F6B3A` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 赭 ochre | `#7A6412` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 紫 amethyst | `#5A3A7A` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 青 teal | `#146B6B` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 橙 ember | `#8A4A1E` | 阵营旗带/标记（非文本，≥3） |
| 阵营色 | 玫 rose | `#8A2A5A` | 阵营旗带/标记（非文本，≥3） |

### 五.4 三套配色对比度实测（`scripts/ui-research/contrast.py` 原始输出）

> 阈值：正文 ≥4.5、大字 ≥3.0、非文本 UI ≥3.0。脚本对任一配对不达标即以非零退出，本输出末尾为「所有配色对比度审计通过」，即三套全过。

```text
WCAG 2.1 对比度审计  |  正文>=4.5  大字>=3.0  非文本UI>=3.0
公式：contrast=(L1+0.05)/(L2+0.05)，L 为相对亮度（IEC 61966-2-1）

==============================================================================
配色 A 晨光羊皮 DawnParchment (light warm)
调性： 浅色暖底 / 中世纪手抄本 / 日间主界面
------------------------------------------------------------------------------
[文字层级 vs 三层背景]  阈值：primary/secondary=4.5   tertiary=3.0(大字/次级)
  text.primary / bg.base     #2B2419 on #EFE7D6  12.47:1  need>=4.5  [正文] PASS
  text.secondary / bg.base   #574B39 on #EFE7D6   6.91:1  need>=4.5  [正文] PASS
  text.tertiary / bg.base    #8B7B63 on #EFE7D6   3.34:1  need>=3.0  [大字] PASS
  text.primary / bg.surface  #2B2419 on #F7F1E3  13.62:1  need>=4.5  [正文] PASS
  text.secondary / bg.surface #574B39 on #F7F1E3   7.55:1  need>=4.5  [正文] PASS
  text.tertiary / bg.surface #8B7B63 on #F7F1E3   3.65:1  need>=3.0  [大字] PASS
  text.primary / bg.raised   #2B2419 on #FDFAF2  14.71:1  need>=4.5  [正文] PASS
  text.secondary / bg.raised #574B39 on #FDFAF2   8.15:1  need>=4.5  [正文] PASS
  text.tertiary / bg.raised  #8B7B63 on #FDFAF2   3.94:1  need>=3.0  [大字] PASS
  强调色 vs bg.raised / bg.base（作文字与图标，阈值 4.5）
  accent.primary / bg.raised #8A3E14 on #FDFAF2   7.24:1  need>=4.5  [文字/图标] PASS
  accent.primary / bg.base   #8A3E14 on #EFE7D6   6.14:1  need>=4.5  [文字/图标] PASS
  accent.secondary / bg.raised #2F5D50 on #FDFAF2   7.18:1  need>=4.5  [文字/图标] PASS
  accent.secondary / bg.base #2F5D50 on #EFE7D6   6.09:1  need>=4.5  [文字/图标] PASS
  accent.success / bg.raised #2F6B3A on #FDFAF2   6.13:1  need>=4.5  [文字/图标] PASS
  accent.success / bg.base   #2F6B3A on #EFE7D6   5.20:1  need>=4.5  [文字/图标] PASS
  accent.warning / bg.raised #8A5A00 on #FDFAF2   5.68:1  need>=4.5  [文字/图标] PASS
  accent.warning / bg.base   #8A5A00 on #EFE7D6   4.82:1  need>=4.5  [文字/图标] PASS
  accent.danger / bg.raised  #A02020 on #FDFAF2   7.40:1  need>=4.5  [文字/图标] PASS
  accent.danger / bg.base    #A02020 on #EFE7D6   6.27:1  need>=4.5  [文字/图标] PASS
  accent.info / bg.raised    #2C5C8A on #FDFAF2   6.70:1  need>=4.5  [文字/图标] PASS
  accent.info / bg.base      #2C5C8A on #EFE7D6   5.68:1  need>=4.5  [文字/图标] PASS
  上帝能力 6 色 vs bg.surface（作图标/描边，阈值 3.0 非文本）
  god.creation / bg.surface  #9A6A00 on #F7F1E3   4.20:1  need>=3.0  [非文本] PASS
  god.destruction / bg.surface #A83A18 on #F7F1E3   5.68:1  need>=3.0  [非文本] PASS
  god.life / bg.surface      #2F7A45 on #F7F1E3   4.67:1  need>=3.0  [非文本] PASS
  god.death / bg.surface     #5A3A7A on #F7F1E3   8.03:1  need>=3.0  [非文本] PASS
  god.water / bg.surface     #2C6A8A on #F7F1E3   5.27:1  need>=3.0  [非文本] PASS
  god.fire / bg.surface      #B5541E on #F7F1E3   4.39:1  need>=3.0  [非文本] PASS
  阵营 8 色 vs bg.base（作旗带/标记，阈值 3.0 非文本）
  faction.crimson / bg.base  #A0342A on #EFE7D6   5.65:1  need>=3.0  [非文本] PASS
  faction.azure / bg.base    #1F5C8A on #EFE7D6   5.77:1  need>=3.0  [非文本] PASS
  faction.verdant / bg.base  #2F6B3A on #EFE7D6   5.20:1  need>=3.0  [非文本] PASS
  faction.ochre / bg.base    #7A5A12 on #EFE7D6   5.18:1  need>=3.0  [非文本] PASS
  faction.amethyst / bg.base #5A3A7A on #EFE7D6   7.36:1  need>=3.0  [非文本] PASS
  faction.teal / bg.base     #146B6B on #EFE7D6   5.10:1  need>=3.0  [非文本] PASS
  faction.ember / bg.base    #8A4A1E on #EFE7D6   5.54:1  need>=3.0  [非文本] PASS
  faction.rose / bg.base     #8A2A5A on #EFE7D6   6.67:1  need>=3.0  [非文本] PASS
------------------------------------------------------------------------------
  结论： 全部通过

==============================================================================
配色 B 夜巡墨蓝 NightwatchInk (dark)
调性： 深色墨蓝底 / 马卡龙发光点缀 / 夜间与沉浸模式
------------------------------------------------------------------------------
[文字层级 vs 三层背景]  阈值：primary/secondary=4.5   tertiary=3.0(大字/次级)
  text.primary / bg.base     #ECE7DC on #12151C  14.81:1  need>=4.5  [正文] PASS
  text.secondary / bg.base   #BAB4A7 on #12151C   8.85:1  need>=4.5  [正文] PASS
  text.tertiary / bg.base    #8B8578 on #12151C   4.98:1  need>=3.0  [大字] PASS
  text.primary / bg.surface  #ECE7DC on #191E28  13.54:1  need>=4.5  [正文] PASS
  text.secondary / bg.surface #BAB4A7 on #191E28   8.09:1  need>=4.5  [正文] PASS
  text.tertiary / bg.surface #8B8578 on #191E28   4.55:1  need>=3.0  [大字] PASS
  text.primary / bg.raised   #ECE7DC on #222936  11.84:1  need>=4.5  [正文] PASS
  text.secondary / bg.raised #BAB4A7 on #222936   7.07:1  need>=4.5  [正文] PASS
  text.tertiary / bg.raised  #8B8578 on #222936   3.98:1  need>=3.0  [大字] PASS
  强调色 vs bg.raised / bg.base（作文字与图标，阈值 4.5）
  accent.primary / bg.raised #E8B96A on #222936   8.05:1  need>=4.5  [文字/图标] PASS
  accent.primary / bg.base   #E8B96A on #12151C  10.07:1  need>=4.5  [文字/图标] PASS
  accent.secondary / bg.raised #8FD3C1 on #222936   8.52:1  need>=4.5  [文字/图标] PASS
  accent.secondary / bg.base #8FD3C1 on #12151C  10.66:1  need>=4.5  [文字/图标] PASS
  accent.success / bg.raised #7FD18B on #222936   7.92:1  need>=4.5  [文字/图标] PASS
  accent.success / bg.base   #7FD18B on #12151C   9.91:1  need>=4.5  [文字/图标] PASS
  accent.warning / bg.raised #F0C060 on #222936   8.63:1  need>=4.5  [文字/图标] PASS
  accent.warning / bg.base   #F0C060 on #12151C  10.80:1  need>=4.5  [文字/图标] PASS
  accent.danger / bg.raised  #FF8A8A on #222936   6.43:1  need>=4.5  [文字/图标] PASS
  accent.danger / bg.base    #FF8A8A on #12151C   8.05:1  need>=4.5  [文字/图标] PASS
  accent.info / bg.raised    #8FBEFF on #222936   7.63:1  need>=4.5  [文字/图标] PASS
  accent.info / bg.base      #8FBEFF on #12151C   9.55:1  need>=4.5  [文字/图标] PASS
  上帝能力 6 色 vs bg.surface（作图标/描边，阈值 3.0 非文本）
  god.creation / bg.surface  #F2C86B on #191E28  10.53:1  need>=3.0  [非文本] PASS
  god.destruction / bg.surface #FF8F6B on #191E28   7.47:1  need>=3.0  [非文本] PASS
  god.life / bg.surface      #86D89A on #191E28   9.78:1  need>=3.0  [非文本] PASS
  god.death / bg.surface     #C39BFF on #191E28   7.52:1  need>=3.0  [非文本] PASS
  god.water / bg.surface     #78C6F0 on #191E28   8.85:1  need>=3.0  [非文本] PASS
  god.fire / bg.surface      #FF9A5A on #191E28   7.97:1  need>=3.0  [非文本] PASS
  阵营 8 色 vs bg.base（作旗带/标记，阈值 3.0 非文本）
  faction.crimson / bg.base  #FF7A7A on #12151C   7.23:1  need>=3.0  [非文本] PASS
  faction.azure / bg.base    #8FB4FF on #12151C   8.82:1  need>=3.0  [非文本] PASS
  faction.verdant / bg.base  #7FD88F on #12151C  10.54:1  need>=3.0  [非文本] PASS
  faction.ochre / bg.base    #E8C15A on #12151C  10.62:1  need>=3.0  [非文本] PASS
  faction.amethyst / bg.base #C79BFF on #12151C   8.32:1  need>=3.0  [非文本] PASS
  faction.teal / bg.base     #63D6C4 on #12151C  10.39:1  need>=3.0  [非文本] PASS
  faction.ember / bg.base    #FFA45C on #12151C   9.32:1  need>=3.0  [非文本] PASS
  faction.rose / bg.base     #FF8FC4 on #12151C   8.68:1  need>=3.0  [非文本] PASS
------------------------------------------------------------------------------
  结论： 全部通过

==============================================================================
配色 C 青瓷釉彩 CeladonGlaze (light cool)
调性： 浅色冷底 / 青瓷低饱和 / 清爽但不失克制
------------------------------------------------------------------------------
[文字层级 vs 三层背景]  阈值：primary/secondary=4.5   tertiary=3.0(大字/次级)
  text.primary / bg.base     #1E2A26 on #E3EAE4  12.13:1  need>=4.5  [正文] PASS
  text.secondary / bg.base   #46564F on #E3EAE4   6.34:1  need>=4.5  [正文] PASS
  text.tertiary / bg.base    #75867E on #E3EAE4   3.14:1  need>=3.0  [大字] PASS
  text.primary / bg.surface  #1E2A26 on #EDF2EE  13.11:1  need>=4.5  [正文] PASS
  text.secondary / bg.surface #46564F on #EDF2EE   6.85:1  need>=4.5  [正文] PASS
  text.tertiary / bg.surface #75867E on #EDF2EE   3.39:1  need>=3.0  [大字] PASS
  text.primary / bg.raised   #1E2A26 on #F7FAF7  14.12:1  need>=4.5  [正文] PASS
  text.secondary / bg.raised #46564F on #F7FAF7   7.38:1  need>=4.5  [正文] PASS
  text.tertiary / bg.raised  #75867E on #F7FAF7   3.65:1  need>=3.0  [大字] PASS
  强调色 vs bg.raised / bg.base（作文字与图标，阈值 4.5）
  accent.primary / bg.raised #1F6F5C on #F7FAF7   5.73:1  need>=4.5  [文字/图标] PASS
  accent.primary / bg.base   #1F6F5C on #E3EAE4   4.92:1  need>=4.5  [文字/图标] PASS
  accent.secondary / bg.raised #3A5A8A on #F7FAF7   6.64:1  need>=4.5  [文字/图标] PASS
  accent.secondary / bg.base #3A5A8A on #E3EAE4   5.70:1  need>=4.5  [文字/图标] PASS
  accent.success / bg.raised #2F6B3A on #F7FAF7   6.08:1  need>=4.5  [文字/图标] PASS
  accent.success / bg.base   #2F6B3A on #E3EAE4   5.22:1  need>=4.5  [文字/图标] PASS
  accent.warning / bg.raised #7A5A00 on #F7FAF7   6.07:1  need>=4.5  [文字/图标] PASS
  accent.warning / bg.base   #7A5A00 on #E3EAE4   5.21:1  need>=4.5  [文字/图标] PASS
  accent.danger / bg.raised  #A03030 on #F7FAF7   6.75:1  need>=4.5  [文字/图标] PASS
  accent.danger / bg.base    #A03030 on #E3EAE4   5.80:1  need>=4.5  [文字/图标] PASS
  accent.info / bg.raised    #2C5C8A on #F7FAF7   6.65:1  need>=4.5  [文字/图标] PASS
  accent.info / bg.base      #2C5C8A on #E3EAE4   5.71:1  need>=4.5  [文字/图标] PASS
  上帝能力 6 色 vs bg.surface（作图标/描边，阈值 3.0 非文本）
  god.creation / bg.surface  #8A6A00 on #EDF2EE   4.47:1  need>=3.0  [非文本] PASS
  god.destruction / bg.surface #A84A28 on #EDF2EE   5.04:1  need>=3.0  [非文本] PASS
  god.life / bg.surface      #2F7A45 on #EDF2EE   4.64:1  need>=3.0  [非文本] PASS
  god.death / bg.surface     #5A3A7A on #EDF2EE   7.99:1  need>=3.0  [非文本] PASS
  god.water / bg.surface     #1F6A8A on #EDF2EE   5.32:1  need>=3.0  [非文本] PASS
  god.fire / bg.surface      #B5541E on #EDF2EE   4.36:1  need>=3.0  [非文本] PASS
  阵营 8 色 vs bg.base（作旗带/标记，阈值 3.0 非文本）
  faction.crimson / bg.base  #A0342A on #E3EAE4   5.68:1  need>=3.0  [非文本] PASS
  faction.azure / bg.base    #1F5C8A on #E3EAE4   5.80:1  need>=3.0  [非文本] PASS
  faction.verdant / bg.base  #2F6B3A on #E3EAE4   5.22:1  need>=3.0  [非文本] PASS
  faction.ochre / bg.base    #7A6412 on #E3EAE4   4.69:1  need>=3.0  [非文本] PASS
  faction.amethyst / bg.base #5A3A7A on #E3EAE4   7.39:1  need>=3.0  [非文本] PASS
  faction.teal / bg.base     #146B6B on #E3EAE4   5.13:1  need>=3.0  [非文本] PASS
  faction.ember / bg.base    #8A4A1E on #E3EAE4   5.57:1  need>=3.0  [非文本] PASS
  faction.rose / bg.base     #8A2A5A on #E3EAE4   6.70:1  need>=3.0  [非文本] PASS
------------------------------------------------------------------------------
  结论： 全部通过

==============================================================================
色值频次统计（pastel vs ink）
==============================================================================
[色值频次] A 晨光羊皮 DawnParchment (light warm)
  令牌总数 26  pastel(高明度低饱和)=2  mid=2  ink(深墨)=22

[色值频次] B 夜巡墨蓝 NightwatchInk (dark)
  令牌总数 26  pastel(高明度低饱和)=1  mid=22  ink(深墨)=3

[色值频次] C 青瓷釉彩 CeladonGlaze (light cool)
  令牌总数 26  pastel(高明度低饱和)=3  mid=1  ink(深墨)=22

==============================================================================
所有配色对比度审计通过。
```

## 六、可操作性底线（草案）

1. **最小点击目标 24×24 px**（对齐 WCAG 2.2 Target Size Minimum 的 AA 下限）；主操作按钮建议 ≥32，触屏重要操作 ≥44。
2. **正文字号**：正文 ≥14px（理想 16px），辅助文字 ≥12px，且**不得低于 12px**；正文与背景对比 ≥4.5。
3. **信息不因美化而隐藏或缩小**：禁止为「留白好看」折叠关键数值；禁止用低对比浅色弱化必须读的信息；状态不得仅靠颜色，必须叠图标或文字。
4. **减少动效可关**：提供「减少动效」开关，关闭后去掉回弹/位移/缩放，只保留即时状态变化；同时遵循系统 Reduce Motion。
5. **焦点可见**：键盘焦点环 ≥2px、对比 ≥3:1。
6. **非文本控件/图标对比 ≥3:1**（WCAG 1.4.11）。
7. **颜色不作唯一信息载体**（WCAG 1.4.1），与第 3 条呼应。

## 七、参考来源

- Apple HIG · Color — https://developer.apple.com/design/human-interface-guidelines/color
- Apple HIG · Typography — https://developer.apple.com/design/human-interface-guidelines/typography
- Material Design 3 — https://m3.material.io/
- Material 3 · Color roles — https://m3.material.io/styles/color/roles
- Material 3 · Type scale tokens — https://m3.material.io/styles/typography/type-scale-tokens
- Fluent 2 · Color tokens — https://fluent2.microsoft.design/color-tokens/
- Fluent 2 · Design tokens — https://fluent2.microsoft.design/design-tokens
- IBM Carbon · Color tokens — https://carbondesignsystem.com/building-blocks/foundations/color/tokens
- IBM Carbon · Type sets — https://carbondesignsystem.com/building-blocks/foundations/typography/type-sets
- Atlassian Design System · All tokens — https://atlassian.design/components/tokens/all-tokens
- Atlassian · Spacing — https://atlassian.design/foundations/spacing
- Atlassian · Elevation — https://atlassian.design/foundations/elevation
- Shopify Polaris · Color tokens — https://polaris-react.shopify.com/tokens/color
- Shopify Polaris · Typography — https://polaris-react.shopify.com/design/typography
- Linear — https://linear.app/（未公开完整规范，据产品与公开品牌资料归纳）
- Notion — https://www.notion.com/（未公开完整规范，据产品与帮助文档归纳）
- WCAG 2.1 — https://www.w3.org/TR/WCAG21/
- WCAG 1.4.3 Contrast (Minimum) — https://www.w3.org/WAI/WCAG21/Understanding/contrast-minimum
- WCAG 1.4.11 Non-text Contrast — https://www.w3.org/WAI/WCAG21/Understanding/non-text-contrast

---

*本报告为设计规范素材，未改任何 UI 或产品代码；对比度与频次数字全部由 `scripts/ui-research/contrast.py` 生成。*
