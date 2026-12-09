# 名牌层压到 AUI 面板之下（Item 175 层级顺序）

## 结论

名牌层从「GUI 层最上层」挪到「GUI 层最底（index 0，z = 0）」，所有 AUI 面板（事件日志、选择面板、王国信息、确认框、提示条）一次全部压在名牌之上，不再逐个面板打补丁。世界层的牌底色四边形（`NameplateRenderer` 挂在 `RenderLevelStageEvent`）未动，本来就画在 GUI 层之前。

云端实跑结论：`verdict=True`（层级判据 + 原有事件日志判据双绿），2026-12-09 run [48286164067](https://github.com/YuMo-233/worldbox/actions/runs/48286164067)。

## 根因

`NameplateOverlay.onRegisterGuiLayers` 里用 `event.registerAboveAll(LAYER_ID, ...)` 把名牌注册在 GUI 层最上面。AUI 不在 `RegisterGuiLayersEvent` 里注册，而是在 `RenderGuiEvent.Post` 的自家 pass 画（`com/sighs/apricityui/client/Client.java`），z 从 `GLOBAL_DOCUMENT_Z_OFFSET = 1.0` 起。名牌的 `registerAboveAll` 拿到 z ≈ 200×(层数-1)（N≈29 → ≈5600），远大于 AUI 文档的 z ≈ 1.0，所以半透明事件日志面板盖不住名牌，第 0/1 行正文被城名牌搅乱。

## 改动（只动注册顺序，不动位置/尺寸/锚点/CSS）

- `src/main/java/com/yumo233/worldbox/client/ui/NameplateOverlay.java:76`：`registerAboveAll` → `registerBelowAll(LAYER_ID, new NameplateOverlay())`。
  `RegisterGuiLayersEvent.registerBelowAll` = `register(Ordering.BEFORE, null, ...)`，other==null 时 `insertPosition = 0` → z = 0 < 1.0，名牌一定在 AUI 之下。
  类注释第 38 行同步改为「注册在 GUI 层列表最底（index 0，z = 0），所有 AUI 面板盖在名牌上面（item 175）」。
- `src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java`（**只为取证的服务端诊断，不改绘制**）：
  - 诊断行补「偏航」与「牌面 #i 城|军 左/上 宽x高」（GUI 像素，最多 `MAX_RECT_SUMMARY = 16` 块，超出以 `…+N` 标出）；
  - 相机姿态改由 `capturePose(...)` 在 `draw()` 入口（早于一切提前 return）更新 —— 原来姿态在 labels off 的提前 return 之后才写，名牌一关诊断里的姿态就冻住，调机位脚本拿它核对相机等于拿旧读数；
  - 姿态包含偏航 `Math.toDegrees(Math.atan2(-look.x(), look.z()))`，与俯仰同帧输出，调机位脚本因此能确认「命令的 yaw/pitch 真的生效了」。
- 未改：`AuiHud`、`EventLogPanel`、`hud.css`、任何锚点/尺寸/预算代码（事件日志与城市信息面板的位置对换由另一工人负责，本分支不碰）。

## 副作用（可接受）

名牌同时落到 `SandboxHud`（`registerAboveAll`）与 `PlacementOverlay`（`registerAboveAll`）之下；沙盘里原版 25 层被 `SandboxHud.wrapLayer` 隐藏，不写深度，视觉无差。

## 门禁（为什么断言「≤ 透光上限」而不是「= 0」）

事件日志面板背景 `src/main/resources/worldbox/pages/hud/hud.css:199` = `rgba(9, 12, 20, 0.74)`。名牌挪到面板下后，白字只剩 26% 透出（255 × 0.26 ≈ 66 灰阶）；bug 态（名牌在面板上）差 ≈ 200。所以判据断言牌面矩形内最大通道差 ≤ 110（110 卡在 66 与 200 中间，给反锯齿留余量）。

**2026-12-09 取证口径大改（G414/G415 那套作废，以 G418 为准）**：

- 旧口径按「面板矩形内整体差分」量，而调机位失败时那个矩形里**根本没有牌**（相机被转到 −82.6° 朝天），量到的 63/74 是地形台阶噪声 —— 数值看着「有差」，其实与名牌无关；同时 E/F 的解包顺序写错（`outside_worst, outside_strong, _, _, mask = diff_frame(...)` 取的是面板内值），「面板外 219 / 强差 10729」也是假的。两处都已在 `item175_gate.py` 修正。
- 新口径：牌面矩形取**面板关、名牌开那一帧的当场诊断**（场景落盘的 `item175-<tag>-nopanel-diag.txt`），所有差分只在这个矩形里量；面板矩形内的其余强差按「所有牌面矩形都开洞」后不得超过牌面总面积的 10%（面板里往往不止一块牌，只挖一块会把别的牌算成噪声 —— 第二次云端跑就是这么假红的）；调机位用 `item175_aim.py`，要求诊断里的相机**位置 + 偏航 + 俯仰**都和命令一致，原机位已经有整块牌落在面板内就直接收工、相机一寸不动。
- 「面板开/关时牌面区域平均亮度」那条判据删掉：面板正文（日志金/白字）正好压在牌面矩形上，面板开反而把该区域照亮，与该缺陷无关且方向相反。层级对不对由 A/B 透光上限承担。

七张图（同机位、冻结时间天气、只切 `/worldbox ui labels|hud`）：
A `item175-on.png` 牌压面板 + 名牌开、A2 `item175-on-dup.png` 同状态连拍（量噪声）、B `item175-on-off.png` 牌压面板 + 名牌关、C `item175-nopanel.png` 面板关 + 名牌关、D `item175-nopanel-off.png` 面板关 + 名牌开；另一对原机位全景 E `item175-wide.png` / F `item175-wide-off.png`，只用于「面板外的牌仍可见」。

## 云端实跑

- run [48286164067](https://github.com/YuMo-233/worldbox/actions/runs/48286164067)，`completed success`，artifact `visual-worldbox-168`。
- 命令：`gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/nameplate-layer -f scene=worldbox/eventlog-i18n -f gate_script=ci/visual/scenario/worldbox/item175-gate.sh`
  （**必须带 `-f gate_script=...item175-gate.sh`**，否则跑的是场景默认的 `g167-gate.sh`，本单判据根本不会执行 —— 2026-12-09 第一次重跑就漏了这个参数。）
- 调机位：原机位 yaw=100 / pitch=8 上 `#5城 62/134 110x30` 已整块落在面板内（最近边距 9 GUI 像素）→ **不动相机**（`动相机=False`，机位 749/100/697）。
- 层级判据（`#eventlog x=6.0 y=67.0 w=176.0 h=106.0`，854×480 guiScale=2）：
  - 面板设备矩形 (12,134,364,346)；牌面设备矩形 (122,268,342,328)（牌面 13200 px）；面板矩形内一共 4 块牌、牌面总面积 41956 px（诊断共 9 块）。
  - 同状态噪声：面板内最大差 0（强差 0 像素）→ 透光上限 110。
  - C/D（面板关·名牌开 vs 名牌关）牌面矩形内：最大通道差 **255**、强差 **10045/13200 = 76%**；牌面矩形里亮像素 **13.2% vs 0.6%**。
  - C/D 面板矩形内·所有牌面之外：强差 **491 px**（上限 4196）—— 差分确实落在牌上。
  - A/B（牌压面板·开 vs 关）牌面矩形内：最大通道差 **59**（≤110，bug 态 237）。
  - E/F 全景：面板外最大差 **255**、强差 **51508**；整块在面板外的连通块 **5** 个，最大 (599,138,230,43,9805)。
  - `verdict=True`。
- 原有事件日志判据同轮 `verdict=True`：g1 `window=854x480 gui=427x240 guiScale=2 lang=en_us`、`x=6.0 y=67.0 w=176.0 h=106.0`、行数 3 最高行 23.4、金色 1966；g2 `window=1536x864 gui=512x288 guiScale=3`、`x=6.0 y=91.0 w=176.0 h=106.0`、行数 3、金色 4711。
- 截图只存盘不看：artifact `visual-worldbox-168` 全量落在 `docs/debug_shots/item175-48286164067/`（gitignored）。`item175-nopanel-off.png` 里那块牌位于设备像素 (122,268)-(342,328)，正在面板矩形 (12,134)-(364,346) 内；`item175-nopanel.png` 同位置没有牌。
- 作废的一轮：run [48281161418](https://github.com/YuMo-233/worldbox/actions/runs/48281161418)（head a85c407）判据红在「面板内牌面之外 14907 强差」与「平均亮度只差 −13.4」——两条都是判据自身的毛病（见上），不是层级问题；更早的 run [48268858445](https://github.com/YuMo-233/worldbox/actions/runs/48268858445) 七张图里一块牌都没有（相机被转到 −82.6° 朝天），面板内 63/74 是地形噪声。

## 本机实跑

- `./gradlew build test --no-build-cache --rerun-tasks`：`BUILD SUCCESSFUL in 36s`；解析 `build/test-results/test/*.xml` → 90 份、tests=623、failures=0、errors=0、skipped=0。
- 判据合成自测（`.tmp-item175/selftest.py`，临时脚本不入库）：854×480 合成图造三种形态 —— fixed 绿（C/D 牌面内 224 / 99%、牌面外 0、A/B 59、亮像素 30.0% vs 0.0%）、bug 红在「透光上限」（A/B 237 > 110）、sky 红在「没有一块牌整块落在面板矩形内」。三种形态的面板矩形里都放**两块牌**，专门盯「只挖一块 → 另一块被当噪声」这条回归。
- 调机位自测（`.tmp-item175/aim_test.py`）：14 条全过 —— 偏航解析、老格式（无偏航）明确报错、−83° 朝天被拒、命令 yaw 差 20° 被拒、yaw 跨 ±180 归一、位置差 20 格被拒、`fits/inset/best_inside/nearest` 几何。

## 产物

- `tools/overlay_audit/item175_aim.py`（调机位：原机位已满足就不动相机；否则按诊断实测增益只转 yaw/pitch，每步核对位置+偏航+俯仰，丢牌即停并回退到已量到的最好机位）
- `tools/overlay_audit/item175_gate.py`（判据：牌面矩形取面板关那一帧的当场诊断，差分只认牌面矩形，其余区域开洞后限额）
- `ci/visual/scenario/worldbox/item175-gate.sh`（判据入口，`visual.yml` 的 `gate_script`）
- `ci/visual/scenario/worldbox/eventlog-i18n.sh`（`layer_shots`：七张图 + 两份诊断落盘）