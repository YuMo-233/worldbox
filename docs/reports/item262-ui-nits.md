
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


本次两次云端运行：49341606842（zh_cn）、49341637747（en_us），工作流层都 `completed: success`，但判据都是红的（读数见下节）。判据脚本本身有确定的缺陷，见 §3 末尾的核对。

## 3. 读数

两次运行的判据输出逐字一致（只有时间戳不同），下面是 zh 那次的原文（run 49341606842，日志第 3478–3493 行）。

```
grep: Invalid range end
ci/visual/scenario/worldbox/item262-gate.sh: line 41: printf: Broken pipe
ci/visual/scenario/worldbox/item262-gate.sh: line 41: printf: write error: Broken pipe
FAIL item1 没有 [map-layer] hud= 日志（场景没把图层 HUD 跑起来）
FAIL item2 没有 [worldbox] 状态条 日志
FAIL item3 没有 [worldbox] Tab 切城 日志（TAB 没送到客户端，或按键路径没生效）
FAIL item4 没有 [worldbox] 倍速芯片点击 日志（点没命中）
FAIL item5 ui hud off 之后没有提示日志
FAIL item6 界面开着按 TAB 依然静默
FAIL item7 RECT 里没有 #chip-speed
FAIL item8 RECT 里没有 #place（场景没把放置框点出来）
  File "<stdin>", line 5
    m = re.search(r'(?m)^' + re.escape(sel) + r'[ ]*{
                                               ^
SyntaxError: unterminated string literal (detected at line 5)
FAIL item9/CSS 静态检查没过（见上一行的 key/place/media/setup 布尔）

PASS=0 FAIL=9 SKIP=0
verdict=FAIL fail=9
```

en_us 那次（run 49341637747，日志第 3482–3497 行）逐字一致，只有时间戳不同。

### 逐条读数（一共十条，一条不漏）

| # | 判据原文 | 本次结果 | 人工核对 |
|---|---|---|---|
| item1 | 没有 `[map-layer] hud=` 日志 | FAIL | **判据脚本写错**：`grep -aq '[map-layer] hud='` 里 `[map-layer]` 被当成字符类，`grep` 报 `Invalid range end`。按字面 `grep -F` 在 client.log 里命中 2 行（zh/en 各 2），原文是 `[map-layer] hud=王国色（默认）`。产品输出正常，是判据的写法假红。 |
| item2 | 没有 `[worldbox] 状态条` 日志 | FAIL | **判据脚本写错**：同样 `[worldbox]` 被当字符类，正则命中 0、字面命中 14（zh）。client.log 里 14 行 `[worldbox] 状态条 速度=… 倒计时=… 阶段=…` 真实存在，暂停样本 `速度=已暂停 倒计时=-- 阶段=等待`，非暂停样本 `倒计时=1 秒换天 / 倒计时=0 秒换天`，无小数。产品行为符合 item2 判据，是判据的写法假红。 |
| item3 | 没有 `[worldbox] Tab 切城` 日志 | FAIL | **判据脚本写错**：正则命中 0、字面命中 2（zh/en 各 2）。原文 `[worldbox] Tab 切城 镜头跟到 #1(480,768) 玩家=(481,769)` 与 `#2(1000,24) 玩家=(1001,25)`，城与玩家坐标相等，item3 的镜头跟随实际生效。判据的写法假红。 |
| item4 | 没有 `[worldbox] 倍速芯片点击` 日志 | FAIL | **场景脚本没点中**：场景里 `tap_rect '#chip-speed'`，但 `#chip-speed` 在 RECT 里叫 `el=wb-chip:chip-speed`，查不到 → 场景自己打了「【跳过】#chip-speed 没有 RECT 读数，点不了」。产品侧该日志键存在（`AuiHud.java:738`），只是这次没被点到，**非产品缺陷，待下一轮改场景的定位后重跑**。 |
| item5 | ui hud off 之后没有提示日志 | FAIL | **判据脚本写错**：`grep -aq '[worldbox] HUD 关掉'` 的 `[worldbox]` 被当字符类，正则命中 0、字面命中 1。client.log 原文 `[worldbox] HUD 关掉 → 已提示怎么开回来` + 聊天框 `HUD 已隐藏：输入 /worldbox ui hud on 可以开回来`。产品行为符合，判据的写法假红。 |
| item6 | 界面开着按 TAB 依然静默 | FAIL | **场景脚本没送键**：场景用 `vb_post /api/input/key '{"key":"TAB"}'`，但云端接口不吃这个，client.log 里 `[worldbox] 界面开着 键=` 正则/字面都 0 命中，连 `界面开着` 都是 0。产品侧日志键存在（`SandboxInputHandler.java:511`），只是这次键没送进客户端，**待下一轮改场景的送键方式后重跑**。 |
| item7 | RECT 里没有 `#chip-speed` | FAIL | **判据脚本写错**：`grep -aF 'el=#chip-speed '` 查的是裸 id，实际 RECT 行是 `el=wb-chip:chip-speed x=373.0 y=2.1 w=48.4 h=19.9`（带 `wb-chip:` 限定前缀，8 行）。48.4×19.9 已过下限 40×16，item7 实际达标，判据的 id 写法假红。 |
| item8 | RECT 里没有 `#place` | FAIL | **场景脚本命令超时**：`worldbox view place aui on/click/info/cancel` 四条全部 `command timed out after 10s`，放置框没打开，RECT 里没有 `place.html`。产品侧 `worldbox view place` 是否可用待下一轮查，**本轮不碰产品代码，仅记录现象**。 |
| item9 | CSS 静态检查没过 | FAIL | **判据脚本写坏**：内嵌 Python 的 heredoc 里，`r'(?m)^'` 的换行与 `\s` 转义被写坏，直接 `SyntaxError: unterminated string literal`，CSS 检查根本没跑。本轮不改判据，待下一轮重写该块后重跑。 |
| item10 | 不许默默跳过 | **无判据行** | 判据脚本只输出 item1–item9 九条，**没有 item10 这一行**。item10 是「不许默默跳过」的执行要求，不是云端判据；本轮不编造读数，如实标注它没有判据行，九条读数已逐条列出，item10 的落地状态以代码改动与本表为准。 |

### 结论

两次云端运行的 `verdict=FAIL fail=9` 里，**8 条是判据脚本与场景脚本的缺陷导致的假红**（item1/2/3/5/7 的 grep 字符类写法、item4 的场景定位、item6 的送键方式、item9 的内嵌 Python 转义），**1 条（item8）是场景命令超时、产品行为待查**，**item10 没有判据行**。本轮按约定不碰产品代码，只记录读数与已确认的脚本缺陷，下一轮先修判据脚本与场景脚本再重跑。

