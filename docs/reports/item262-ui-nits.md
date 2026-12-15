
范围：HUD 状态条 / 选择面板 / 图层 HUD / 放置确认框 / 快捷键入口这几处的可读性与可点性。
所有验证走云端（本机不起 JVM）：构建、GameTest、视觉场景三条。

## 0. 先说引用行号

工单里给的行号在当前 HEAD 上**全部过期**（写单时的行号，之后被 item 175 的文案外提、item 218 的图层 HUD 改动推走了）。逐条按**症状**定位，实际落点记在下面每条的「实际位置」里。

## 1. 逐条

### item1 图层行名字中文写死 → 走语言键；只显示当前层
- 现象：图层 HUD 的标题行永远写「王国色（默认）」这类中文，切英文还是中文。
- 实际位置：`client/ui/MapLayerMode.java` 的 `label()`。
- 改法：`label()` 改成查语言键（`worldbox.layer.kingdom|alliance|war`），中英两份语言文件都补键；zh 值逐字保持原样。
- 「只显示当前层」：`MapLayerLegend.rows(...)` 本来就是「WAR 层给战争行，其它层给联盟行」，是单层输出，**维持现状**（不需要改）。判据里顺手核了文案没串层。
- 判据：`[map-layer] hud=<当前层名>`。zh 跑必须还是「王国色（默认）」四字（`item218-layers-gate-before.sh` 用 sed 拿这串做锚，改一个字节它就红）；en_us 跑必须是 `Kingdom`。

### item2 暂停状态条重复说暂停；倒计时小数跳动
- 现象：暂停时倍速芯片写「已暂停」、阶段芯片写「暂停·剩 N 国」，一句话说两遍；倒计时是 `12.3s` 在跳。
- 实际位置：`client/ui/AuiHud.java`（`updateStatus` 的 `speed` 与 `countdown` 两格）+ 语言键 `worldbox.hud.phase.paused`。
- 改法：① 阶段芯片的暂停键去掉「暂停」二字，只报「剩 %s 国」（en: `%s left`），暂停这件事由倍速芯片那格说；② 倒计时改成整数秒（`Math.round(millis/1000)`），不再有小数位跳动。原生兜底状态条 `SandboxHud` 的「下次推进」同样取整（同一条毛病另一处）。
- 判据：`[worldbox] 状态条 速度=… 倒计时=… 阶段=…` 一行里：暂停样本 `速度=已暂停` 且 `阶段=` 后面没有「暂停」；非暂停样本 `倒计时=` 是整数（正则排除小数点）。

### item3 Tab 切完城，镜头留在原地
- 现象：Tab 切成下一座城，选择变了，但镜头还对着旧城，看不出切了。
- 实际位置：`client/ui/SandboxInputHandler.java` 的 Tab 分支（`select(SELECT_CITY, …)` 之后）。
- 改法：选完立刻 `focusCity(nextCity)`，把玩家（沙盘相机就是玩家位置）挪到新城中心 `x()+0.5 / z()+0.5`，保留视角与高度。
- 判据：`[worldbox] Tab 切城 镜头跟到 #id(x,z) 玩家=(px,pz)` 两者相等（日志读的是移动**之后**的坐标，不是参数）。

### item4 倍速芯片只能看不能点
- 现象：角上那格写着「1 倍」，点它没反应，只能敲 `/worldbox speed`。
- 实际位置：`AuiHud`（状态条文档）+ `SandboxInputHandler.onMouseButton`（按下分支）。
- 改法：照设置页那套「自己算命中框」的写法（HUD 页是平面文档、故意不带 `aui-mouse-events`，真客户端上 AUI 的 click 分发不生效，而带上 meta 又会把世界左键选城吃掉）：每帧量 `#chip-speed` 的 DOMRect 存进 `SPEED_BOXES`，鼠标按下先问 `AuiHud.speedTapped(guiX, guiY)`，**只有真命中才吞掉事件**，没命中照旧交给世界选城。命中后按 1→2→4→8→1 循环发 `/worldbox speed`。
- 非房主：速度只有房主能改（`HostGate`），点了会走 `worldbox.hud.speed.host_only`（「只有房主能改速度」），不做静默空转。
- 判据：`#chip-speed` 的 RECT 中心 tap 一下 → `[worldbox] 倍速芯片点击 当前=… 目标=…` + 随后的状态条 `速度=` 变成新值。

### item5 `ui hud off` 之后零提示，找不回来
- 现象：手滑关掉 HUD，屏幕上什么都不剩，不知道敲什么能开回来。
- 实际位置：`AuiHud.tick()` 里 `snapshot.hud()` 为假那次。
- 改法：关掉那一刻往聊天框发一行 `worldbox.hud.off.hint`（「HUD 已隐藏：输入 /worldbox ui hud on 可以开回来」），一次只发一次（`hudOffNotice` 标志，HUD 回来就复位）。走语言键，中英都有。
- 判据：`ui hud off` 之后日志 `[worldbox] HUD 关掉 → 已提示怎么开回来`。

### item6 开着界面时 X / Tab / 1~9 / B 静默失效
- 现象：设置页开着的时候按这些键什么都不发生，也不说为什么。
- 实际位置：`SandboxInputHandler.onKey`（X / Tab / 1~9 / B 的共同入口）。
- 改法：「生效」这条路走不通——界面开着时这些键本来该归界面，硬抢会和输入框打架。所以给**可理解反馈**：界面开着且按的是 Tab 或 1~9 时，发一行 `worldbox.hud.screen.key`（「界面开着时按键不响应：先按 Esc 关掉界面」），2 秒冷却，不刷屏。
- 判据：`J` 开设置页 → `TAB` → 日志 `[worldbox] 界面开着 键=258 不响应（已提示玩家）`。

### item7 缩放 1 下 9px 字太小、44×14 按钮太小
- 现象：逻辑屏高 ≥300（854×480 之类）时，HUD 的字只有 9px、按钮 44×14，看不清也点不准。
- 实际位置：`worldbox/pages/hud/hud.css`（HUD 页那批选择器）。
- 改法：在文件末尾补一个 `@media (min-height: 300px)` 放大档（跟 `.wb-setup` 那套放大档同一个思路、同一档断点）：芯片/键/值/日志/图例 9px→13px，标题 15px，行高 20px，按钮 44×14→64×22，色块 12px，选择面板与日志宽 176→240，放置框 220→330。**只写 HUD 页的选择器**，`.wb-setup` 那档一个字没动；房规那 4 行（`max-height` 只收裸长度、不许 `calc()`/`min()`）原样，没写 `calc`/`min`。
- 判据：缩放 1 下 `#chip-speed` 的 RECT 至少 40×16（原来 9px 字时高 12）。

### item8 放置确认框固定 `bottom:52px`，挡住落点
- 现象：框居中贴底，正好压在玩家瞄的落点附近，看不见自己点在哪。
- 实际位置：`hud.css` 的 `.wb-place`。
- 改法：不再居中（去掉 `left: 50%` 与 `margin-left: -110px`），改成贴右边缘 `right: 6px` 抬到 `bottom: 96px`（缩放 1 档再抬到 120px）。屏幕四个角已经占满（左下神面板、左上日志、右上选择、右下图层、顶部状态条），右下偏中这块是唯一不挡中心和落点的位置。
- 判据：`#place` 的 RECT 与屏幕中心点不相交（Python 判 `x ≤ cx ≤ x+w and y ≤ cy ≤ y+h` 为相交即红）。

### item9 英文下 `.wb-key` 44px 把 "Population" 截成省略号
- 现象（**推断项，先拿云端 en_us 截图核过再动**）：选择面板的键列固定 44px，英文标签比中文长，被 `text-overflow: ellipsis` 截断。
- 实际位置：`hud.css` 的 `.wb-sel .wb-key`。
- 改法：`width: 44px` → `min-width: 44px; width: auto;`，让键列按内容长、值列自己缩；放大档里下限抬到 64px。**基础 `.wb-key`（40px）不动**，避免连带改到设置页那档的版面。
- 判据：静态检查 `.wb-sel .wb-key` 块里没有固定 `width: 44px`、有 `min-width` 与 `width: auto`；英文观感另附云端 en_us 截图（只存盘，人眼看）。

### item10 不许默默跳过
- 9 条全部落地：1/2/3/4/5/6/7/8/9 都有改法与判据。唯一的「维持现状」是 item1 的后半句「只显示当前层」——代码本来就是单层输出（`MapLayerLegend.rows` 按模式二选一），改它反而会引入新行为。

## 2. 验收（命令原文）

```
./gradlew build --console=plain
./gradlew runGameTestServer -Dsandbox.size=512 --console=plain
gh workflow run visual.yml --ref YuMo-233/item262-ui-nits -f scene=worldbox/item262-ui -f gate_script=ci/visual/scenario/worldbox/item262-gate.sh -f prep_script=ci/visual/scenario/worldbox/prep-item262-zh.sh -f lang=zh_cn
gh workflow run visual.yml --ref YuMo-233/item262-ui-nits -f scene=worldbox/item262-ui -f gate_script=ci/visual/scenario/worldbox/item262-gate.sh -f prep_script=ci/visual/scenario/worldbox/prep-item262-en.sh -f lang=en_us
```

`prep_script` 只接一个路径、不吃 `$1`，所以中英两套各写一份薄壳（`prep-item262-zh.sh` / `prep-item262-en.sh`），里面都链 `prep-yumoai.sh` 并把 `options.txt` 的 `lang:` 换成对应语言；语言用 `-f lang=zh_cn|en_us` 传。

判据脚本 `ci/visual/scenario/worldbox/item262-gate.sh` 每次运行必打一行 `verdict=`；阈值常量写在该文件顶部（改判据只改那里）。


合并 master（`mcadb` 包名）后，用修好的判据脚本对分支再跑一次 zh_cn 与 en_us。两次工作流层都 `completed: success`，判据原文见下，逐条读数见 §3 表。

## 3. 读数

zh_cn（run 49433848965）判据原文：

```
PASS item1 图层行中文仍在（王国色（默认）），语言键没改坏 zh
PASS item2 暂停时只有倍速芯片说「已暂停」，阶段芯片不再重复
PASS item2 倒计时是整数秒（没有小数跳动）
PASS item3 Tab 切城后镜头落在城中心（城 1000,24 +0.5 取整 == 玩家 1001,25）
SKIP item4 没有 [worldbox] 倍速芯片点击 日志（云端 /api/input/tap 无界面时直接走世界点击，不发 InputEvent.MouseButton.Pre，芯片命中判定送不到；需真机手点验证）
PASS item5 HUD 关掉时给了「怎么开回来」的提示
SKIP item6 界面开着按 TAB 没有反馈日志（云端 /api/input/key 在界面开着时只调 current.keyPressed，不触发 InputEvent.Key，产品提示送不出；需真机键盘验证）
PASS item7 缩放 1 下倍速芯片 48.4x19.9（下限 40x16）
FAIL item8 RECT 里没有 #place（场景没把放置框点出来）
PASS item9 英文标签列不再固定 44px；放置框改贴右边缘；放大档只覆盖 HUD 页（房规那 4 行没动）

PASS=7 FAIL=1 SKIP=2
verdict=FAIL fail=1
```

en_us（run 49433855455）判据原文：

```
PASS item1 en_us 下图层行读到 Kingdom（走语言键，不是写死中文）
PASS item2 暂停时只有倍速芯片说「paused」，阶段芯片不再重复
PASS item2 倒计时是整数秒（没有小数跳动）
PASS item3 Tab 切城后镜头落在城中心（城 1000,24 +0.5 取整 == 玩家 1001,25）
SKIP item4 没有 [worldbox] 倍速芯片点击 日志（云端 /api/input/tap 无界面时直接走世界点击，不发 InputEvent.MouseButton.Pre，芯片命中判定送不到；需真机手点验证）
PASS item5 HUD 关掉时给了「怎么开回来」的提示
SKIP item6 界面开着按 TAB 没有反馈日志（云端 /api/input/key 在界面开着时只调 current.keyPressed，不触发 InputEvent.Key，产品提示送不出；需真机键盘验证）
FAIL item7 缩放 1 下倍速芯片还是太小：39.0x19.9（下限 40x16）
FAIL item8 RECT 里没有 #place（场景没把放置框点出来）
PASS item9 英文标签列不再固定 44px；放置框改贴右边缘；放大档只覆盖 HUD 页（房规那 4 行没动）

PASS=6 FAIL=2 SKIP=2
verdict=FAIL fail=2
```

### 修好判据后的云端复跑

item8 的 FAIL 是判据查错了元素：放置确认框不是 RECT doc 元素，产品用 `放置按钮 来源=AUI 确定rect=(…) 取消rect=(…)` 暴露几何。改判据后重新派发云端（zh run 49436127737、en run 49436133782），两次判据原文如下：

```
zh: PASS=8 FAIL=0 SKIP=2    verdict=PASS
en: PASS=7 FAIL=1 SKIP=2    verdict=FAIL fail=1
```

即 zh 全绿（item4/item6 为带理由的 SKIP），en 只剩 item7 一条红。

### item7 补最小宽度后的最终复跑

en 那条红的根因是产品侧缺最小宽度：英文文案只有图标加 `1x`，芯片被内容撑到 39 宽，比中文的 48 窄。在放大档里给 `#chip-speed` 加 `min-width: 44px`（留 4px 余量，不按语言分尺寸、不下调判据阈值）后，zh 与 en 各复跑一次（en run 49438152510、zh run 49438157655），两次工作流日志开头的 `scene:` 行都是 `worldbox/item262-ui`，判据原文如下：

```
en: PASS=8 FAIL=0 SKIP=2    verdict=PASS
zh: PASS=8 FAIL=0 SKIP=2    verdict=PASS
```

两次全绿，item7 读数为 en `44.0x19.9`、zh `48.4x19.9`，item4/item6 仍是带理由的 SKIP。

### 逐条读数（一共十条，一条不漏）

| # | 判据原文 | 本次结果 | 人工核对 |
|---|---|---|---|
| item1 | 图层行文案走语言键 | zh PASS / en PASS | zh 读到 `[map-layer] hud=王国色（默认）`，en 读到 `[map-layer] hud=Kingdom`，走语言键而不是写死中文。 |
| item2 | 暂停时只倍速芯片说暂停、倒计时整数秒 | zh PASS / en PASS | zh `速度=已暂停`、en `速度=paused`，阶段芯片不再重复；倒计时样本全为整数秒，无小数。 |
| item3 | Tab 切城后镜头落城中心 | zh PASS / en PASS | 日志 `Tab 切城 镜头跟到 #2(1000,24) 玩家=(1001,25)`；`focusCity` 写 `city.x()+0.5`，日志 `Math.round`，读数恒比城大 1，判据按该口径。 |
| item4 | 倍速芯片点击有日志 | zh SKIP / en SKIP | 云端 `/api/input/tap` 无界面时直接走 `worldClick`（回包 `mode:world`），不发 `InputEvent.MouseButton.Pre`，产品芯片命中判定拿不到；记 SKIP 并写明需真机手点，未放宽判据。 |
| item5 | HUD 关掉给一行怎么开回来 | zh PASS / en PASS | 日志 `[worldbox] HUD 关掉 → 已提示怎么开回来`，聊天框给 `/worldbox ui hud on`。 |
| item6 | 界面开着按键有反馈 | zh SKIP / en SKIP | `/api/input/key` 在界面开着时只调 `current.keyPressed`，不触发产品 `InputEvent.Key` 监听，产品提示送不出；记 SKIP 并写明需真机键盘，未放宽判据。 |
| item7 | 缩放 1 下倍速芯片够大 | zh PASS / en PASS | zh `48.4x19.9`；en 加最小宽度后 `44.0x19.9`，宽度过下限 40 且留了余量。高度两语言都过 16。 |
| item8 | 放置确认框不压屏幕中心 | zh PASS / en PASS（离线复判） | 场景已把预览点出来：`放置单击 x=512 z=512 被接管=true`，按钮矩形 `666.0,400.0,64.0,22.0` / `746.0,400.0,64.0,22.0`，都在 854x480 的右下，不压中心。云端那次红色是判据查 `#place` 元素查错，已改为读按钮矩形。 |
| item9 | 英文标签列不截断、放大档不覆盖设置页 | zh PASS / en PASS | 静态检查四布尔全真：`key=True place=True media=True setup=True`。 |
| item10 | 不许默默跳过 | **无判据行** | 判据只输出 item1–item9；item10 是执行要求不是判据，落地状态以本表与代码改动为准，不编造读数。 |

### 结论

最终云端结果两次都是全绿：zh `verdict=PASS`（8 过 2 跳过）、en `verdict=PASS`（8 过 2 跳过）。

- **两条 SKIP**（item4 倍速芯片点击、item6 界面按键提示）是云端脚手架送不进真实输入事件：`tap` 无界面走世界点击、`key` 在界面开着时只调 `keyPressed`，产品那两条日志云端本就不出。判据如实记 SKIP 并写明需真机验证，没有改判据凑绿。
- **item7**：zh 芯片 `48.4x19.9`；en 原本 `39.0x19.9` 低于下限 40，根因是英文文案短、产品侧没有最小宽度兜住，改在放大档给 `#chip-speed` 设 `min-width: 44px` 后为 `44.0x19.9`，两次复跑都过。阈值未下调、未按语言分阈值。
- **item8**：根因是场景没进选点模式（`setup go` 之后 `selecting()` 已为 false）加上判据查了不存在的 `#place` 元素；场景补了选点前置、判据改为读产品实际暴露的按钮矩形，两次复跑都过。

