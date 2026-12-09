# 名牌层压到 AUI 面板之下（Item 175 层级顺序）

## 结论

名牌层从「GUI 层最上层」挪到「GUI 层最底（index 0，z = 0）」，所有 AUI 面板（事件日志、选择面板、王国信息、确认框、提示条）一次全部压在名牌之上，不再逐个面板打补丁。世界层的牌底色四边形（`NameplateRenderer` 挂在 `RenderLevelStageEvent`）未动，本来就画在 GUI 层之前。

云端实跑结论：`verdict=True`（层级判据 + 原有事件日志判据双绿）。

## 根因

`NameplateOverlay.onRegisterGuiLayers` 里用 `event.registerAboveAll(LAYER_ID, ...)` 把名牌注册在 GUI 层最上面。AUI 不在 `RegisterGuiLayersEvent` 里注册，而是在 `RenderGuiEvent.Post` 的自家 pass 画（`com/sighs/apricityui/client/Client.java`），z 从 `GLOBAL_DOCUMENT_Z_OFFSET = 1.0` 起。名牌的 `registerAboveAll` 拿到 z ≈ 200×(层数-1)（N≈29 → ≈5600），远大于 AUI 文档的 z ≈ 1.0，所以半透明事件日志面板盖不住名牌，第 0/1 行正文被城名牌搅乱。

## 改动（只动注册顺序，不动位置/尺寸/锚点/CSS）

- `src/main/java/com/yumo233/worldbox/client/ui/NameplateOverlay.java:76`：`registerAboveAll` → `registerBelowAll(LAYER_ID, new NameplateOverlay())`。
  `RegisterGuiLayersEvent.registerBelowAll` = `register(Ordering.BEFORE, null, ...)`，other==null 时 `insertPosition = 0` → z = 0 < 1.0，名牌一定在 AUI 之下。
  类注释第 38 行同步改为「注册在 GUI 层列表最底（index 0，z = 0），所有 AUI 面板盖在名牌上面（item 175）」。
- `src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java`：诊断行补「牌面 #i 城|军 左/上 宽x高」（前 5 块，GUI 像素），供门禁调机位脚本读。不改变绘制。
- 未改：`AuiHud`、`EventLogPanel`、`hud.css`、任何锚点/尺寸/预算代码（事件日志与城市信息面板的位置对换由另一工人负责，本分支不碰）。

## 副作用（可接受）

名牌同时落到 `SandboxHud`（`registerAboveAll`）与 `PlacementOverlay`（`registerAboveAll`）之下；沙盘里原版 25 层被 `SandboxHud.wrapLayer` 隐藏，不写深度，视觉无差。

## 门禁（为什么断言「≤ 透光上限」而不是「= 0」）

事件日志面板背景 `src/main/resources/worldbox/pages/hud/hud.css:199` = `rgba(9, 12, 20, 0.74)`。名牌挪到面板下后，白字只剩 26% 透出（255 × 0.26 ≈ 66 灰阶）；bug 态（名牌在面板上）差 ≈ 200。所以判据断言面板矩形内最大通道差 ≤ 110（110 卡在 66 与 200 中间，给反锯齿留余量），并另证「面板关掉时该区域有牌」「面板外仍有牌且至少一个连通块整块在面板外」。

云端判据 `tools/overlay_audit/item175_gate.py` 五张图（同机位、冻结时间天气、只切 `ui labels|hud`）：
A `item175-on.png`、A2 `item175-on-dup.png`（同状态连拍量噪声）、B `item175-on-off.png`、C `item175-nopanel.png`、D `item175-nopanel-off.png`；另加原机位全景一对 E `item175-wide.png` / F `item175-wide-off.png`，只用于「面板外的牌仍可见」。

## 云端实跑

- run [48268858445](https://github.com/YuMo-233/worldbox/actions/runs/48268858445)，`completed success` 13m32s，artifact `visual-worldbox-158`。
- 命令：`gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/nameplate-layer -f scene=worldbox/eventlog-i18n -f gate_script=ci/visual/scenario/worldbox/item175-gate.sh`
- 层级判据：`#eventlog x=6.0 y=67.0 w=176.0 h=106.0`（854×480 gui2）；调机位 牌 #0 城 26/140 87×23 整块在面板内=True，机位 749/100/697；同状态噪声 面板内最大差 0 → 透光上限 110；压面板 A/B 面板内最大差 **63**（≤110，bug 态 ≈200）；面板关 C/D 面板内最大差 74、强差 **303**（≥200）；全景 E/F 面板外最大差 **219**、强差 **10729**（≥400）；面板外连通块 **6** 个，最大 (599,138,230,43,9805)。`verdict=True`。
- 原有事件日志判据：g1 `[g1] window=854x480 gui=427x240 guiScale=2 lang=en_us`、`#eventlog x=6.0 y=67.0 w=176.0 h=106.0`、3 行、金色 1965；g2 `[g2] window=1536x864 gui=512x288 guiScale=3 lang=en_us`、`x=6.0 y=91.0 w=176.0 h=106.0`、3 行、金色 4711。`verdict=True`。
- 截图不读数不回看，落盘在 artifact 与 `docs/debug_shots/`。

## 本机实跑

- `./gradlew build test --no-build-cache --rerun-tasks`：`BUILD SUCCESSFUL`；解析 `build/test-results/test/*.xml` → 90 份、tests=623、failures=0、errors=0、skipped=0（合并 master 后基线）。
- 判据自测（合成数据，临时脚本已删）：400×240 GUI 造「面板压牌」与「牌压面板」两态，修好后 `verdict=True`、bug 态红，面板内差 51 vs 230。
- 调机位自测：假日志 + 线性投影模型（3 px/度），7 轮收敛到面板中心（误差 2 px），JSON 产物 `plate_inside_panel=True`。

## 产物

- `tools/overlay_audit/item175_aim.py`（调机位：读名牌诊断里的牌面矩形，按实测增益迭代 yaw/pitch，只转视角不动相机 XYZ）
- `tools/overlay_audit/item175_gate.py`（判据）
- `ci/visual/scenario/worldbox/item175-gate.sh`（判据入口，`visual.yml` 的 `gate_script`）
- `ci/visual/scenario/worldbox/eventlog-i18n.sh`（加 `layer_shots` 步骤）