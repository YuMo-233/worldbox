# 名牌层压到 AUI 面板之下（Item 175 层级顺序）

## 结论

名牌层从「GUI 层最上层」挪到「GUI 层最底（index 0，z = 0）」，所有 AUI 面板（事件日志、选择面板、王国信息、确认框、提示条）一次全部压在名牌之上，不再逐个面板打补丁。世界层的牌底色四边形（`NameplateRenderer` 挂在 `RenderLevelStageEvent`）未动，本来就画在 GUI 层之前。

云端实跑结论：`verdict=True`（层级判据 + 原有事件日志判据双绿），2026-12-09 run [48333679575](https://github.com/YuMo-233/worldbox/actions/runs/48333679575)，head `bd648cf4d261e9fcc865af81024b9dd936324f20`。

## 根因

`NameplateOverlay.onRegisterGuiLayers` 里用 `event.registerAboveAll(LAYER_ID, ...)` 把名牌注册在 GUI 层最上面。AUI 不在 `RegisterGuiLayersEvent` 里注册，而是在 `RenderGuiEvent.Post` 的自家 pass 画（`com/sighs/apricityui/client/Client.java`），z 从 `GLOBAL_DOCUMENT_Z_OFFSET = 1.0` 起。名牌的 `registerAboveAll` 拿到 z ≈ 200×(层数-1)（N≈29 → ≈5600），远大于 AUI 文档的 z ≈ 1.0，所以半透明事件日志面板盖不住名牌，第 0/1 行正文被城名牌搅乱。

## 改动（只动注册顺序，不动位置/尺寸/锚点/CSS）

- `src/main/java/com/yumo233/worldbox/client/ui/NameplateOverlay.java:74`：`registerAboveAll` → `registerBelowAll`。前后三行原文：

  ```java
          // 名牌原来 registerAboveAll（z ≈ 200×(层数-1)），比面板近得多，于是盖在事件日志、
          // 选择面板、确认框上（item 175）。registerBelowAll → z = 0 < 1.0，所有 AUI 文档
          // 一口气全压在名牌上面，不用逐个面板打补丁。
          event.registerBelowAll(LAYER_ID, new NameplateOverlay());
      }
  ```

  `RegisterGuiLayersEvent.registerBelowAll` = `register(Ordering.BEFORE, null, ...)`，other==null 时 `insertPosition = 0` → z = 0 < 1.0，名牌一定在 AUI 之下。
- `src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java`（**只为取证的服务端诊断，不改绘制**）：
  - 诊断行补「偏航」与「牌面 #i 城|军 左/上 宽x高」（GUI 像素）。上限 `MAX_RECT_SUMMARY = NameplateLayout.MAX_PLATES = 120`：本帧画几块就列几块，别列不全 —— 门禁靠这些矩形「开洞」，漏列的牌会被当成面板内噪声；
  - 相机姿态改由 `capturePose(...)` 在 `draw()` 入口（早于一切提前 return）更新 —— 原来姿态在 labels off 的提前 return 之后才写，名牌一关诊断里的姿态就冻住，调机位脚本拿它核对相机等于拿旧读数；
  - 姿态包含偏航 `Math.toDegrees(Math.atan2(-look.x(), look.z()))`，与俯仰同帧输出，调机位脚本因此能确认「命令的 yaw/pitch 真的生效了」。
- 未改：`AuiHud`、`EventLogPanel`、`hud.css`、任何锚点/尺寸/预算代码（事件日志与城市信息面板的位置对换由另一工人负责，本分支不碰）。

## 与 master 合并（Item 184 重写绘制之后）

`git merge origin/master` 只在这两处冲突：`NameplateRenderer` 的常量区与 `eventlog-i18n.sh` 的头部注释。解冲突口径：

- **保留 master 的 Item 184 全套新绘制**（单行「城名 + 人口」、王国色点阵字、飘带、纹章、`NameplateTextLayout.Entry` 12 参构造、`plateWidthPixels`），本分支只在其上补诊断与层级；`NameplateOverlay` 自动合并成功，只有 `registerBelowAll` 这一处与本分支目标一致。
- `eventlog-i18n.sh` 以 master 为准（Item 160 换位后的锚点/尺寸断言），只叠加本分支的七张图取证段（`layer_shots g1`），`g1 rail-narrow 140×44 / 顶边 74`、`g2 rail-compact 176×73 / 顶边 103` 未回退。
- `tools/overlay_audit/item175_gate.py` 的面板宽高改为按当轮窗口尺寸反查 `eventlog_gate.TIERS`（master 的 `eventlog_gate` 已删掉固定的 `LOG_WIDTH/LOG_HEIGHT`），不再写死 176×106。
- 取证通过后 master 又落了 PR #65（参谋上下文补世界合计）与 Item 104（G168–G172 火焰判据），与名牌层文件无重叠；再并一次（head `bd648cf`）后本机重跑 621 用例、云端重跑 run 48333679575，读数与上一轮一致。

## 副作用（可接受）

名牌同时落到 `SandboxHud`（`registerAboveAll`）与 `PlacementOverlay`（`registerAboveAll`）之下；沙盘里原版 25 层被 `SandboxHud.wrapLayer` 隐藏，不写深度，视觉无差。

## 门禁（为什么断言「≤ 透光上限」而不是「= 0」）

事件日志面板背景 `src/main/resources/worldbox/pages/hud/hud.css:199` = `rgba(9, 12, 20, 0.74)`。名牌挪到面板下后，白字只剩 26% 透出（255 × 0.26 ≈ 66 灰阶）；bug 态（名牌在面板上）差 ≈ 200+。所以判据断言牌面矩形内最大通道差 ≤ 110（110 卡在 66 与 200 中间，给反锯齿留余量）。

取证口径（2026-12-09 定型）：

- **牌面矩形取「面板关、名牌开」那一帧的当场诊断**（场景落盘的 `item175-*-nopanel-diag.txt`），所有差分只在这个矩形里量。旧口径按面板矩形整体差分，调机位失败、矩形里没牌时会量到地块噪声，数值看着「有差」其实与名牌无关。
- **面板矩形内其余强差要按「所有牌面矩形都开洞」后限额**：Item 184 之后同屏能画 30+ 块牌，面板矩形里常有好几块；只挖挑中那一块，别的牌会被当噪声。限额 = `max(RING_FLOOR=800, 10% × 面板内牌面总面积)` —— 牌面最小只有 40×7 GUI（1120 设备 px），10% 才 260 px，比同机位两帧的地形/水面噪声（实测 ~500–1100 px）还低，不加地板必假红；bug 态上万 px 仍照红。
- **「亮像素」判据已删**：它假设名牌是白字 + 金边、比地形亮。Item 184 后牌面是深色飘带 + 王国色点阵字，牌反而把地形压暗（实测牌面里亮像素 3.8%，裸地形 14.7%），启发性失效。牌在不在改由 C/D 最大通道差 ≥ 200 且强差覆盖 ≥ 50% 认定。
- 调机位用 `item175_aim.py`，要求诊断里的相机**位置 + 偏航 + 俯仰**都和命令一致；原机位已经有整块牌落在面板内就直接收工、相机一寸不动。
- 面板开/关时牌面区域平均亮度那条判据删掉：面板正文正好压在牌面矩形上，面板开反而把该区域照亮，与该缺陷无关且方向相反。层级对不对由 A/B 透光上限承担。

七张图（同机位、冻结时间天气、只切 `/worldbox ui labels|hud`）：
A `item175-on.png` 牌压面板 + 名牌开、A2 `item175-on-dup.png` 同状态连拍（量噪声）、B `item175-on-off.png` 牌压面板 + 名牌关、C `item175-nopanel.png` 面板关 + 名牌关、D `item175-nopanel-off.png` 面板关 + 名牌开；另一对原机位全景 E `item175-wide.png` / F `item175-wide-off.png`，只用于「面板外的牌仍可见」。

## 云端实跑（head bd648cf）

- run [48333679575](https://github.com/YuMo-233/worldbox/actions/runs/48333679575)，`completed success`，artifact `visual-worldbox-179`（含 7 张 PNG + `client.log` + `png-stats.txt` + `timing.*`，已解到 `docs/debug_shots/item175-48333679575/`，gitignored）。
- 命令：`gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/nameplate-layer -f scene=worldbox/eventlog-i18n -f gate_script=ci/visual/scenario/worldbox/item175-gate.sh`
  （**必须带 `-f gate_script=...item175-gate.sh`**，否则跑的是场景默认的 `g167-gate.sh`，本单判据根本不会执行。）
- 调机位：原机位 yaw=100 / pitch=8 上 `#23城 33/86 83x14` 已整块落在面板内（最近边距 12 GUI 像素）→ **不动相机**（`动相机=False`，机位 749/100/697，面板开/关同机位核对通过）。
- 场景：`RECT window=854x480 gui=427x240 guiScale=2  #eventlog x=6.0 y=74.0 w=140.0 h=44.0`（g1 rail-narrow）；本帧画 32 块牌，诊断列出全部 32 块（`#0…#31`）。
- 层级判据（`item175_gate.py`）：
  - 面板设备矩形 (12,148,292,236)；牌面设备矩形 (66,172,232,200)（牌面 4648 px）；面板矩形内一共 7 块牌、牌面总面积 16620 px。
  - 同状态噪声：面板内最大差 1（强差 0 像素）→ 透光上限 110。
  - C/D（面板关·名牌开 vs 名牌关）牌面矩形内：最大通道差 **243**、强差 **4535/4648 = 98%**。
  - C/D 面板矩形内·所有牌面之外：最大通道差 255、强差 **1133 px**（上限 max(800, 10%×16620) = 1662）—— 差分确实落在牌上。
  - A/B（牌压面板·开 vs 关）牌面矩形内：最大通道差 **63**（≤110，bug 态 237）。
  - E/F 全景：面板外最大差 **255**、强差 **51036**；整块在面板外的连通块 11 个，最大 (292,179,300,90,12236)。
  - `verdict=True`。
- 原有事件日志判据同轮 `verdict=True`：g1 `x=6.0 y=74.0 w=140.0 h=44.0`（rail-narrow 140×44、顶边 74）、行数 3 最高行 23.4、金色 931；g2 `x=6.0 y=103.0 w=176.0 h=73.0`（rail-compact 176×73、顶边 103）、行数 3、金色 3381。
- 作废轮次（判据自身毛病，不是层级回退）：run 48319261900 红在 `AttributeError: module 'eventlog_gate' has no attribute 'LOG_WIDTH'`；run 48325001637 红在面板内 10309 强差（诊断只列前 16 块牌）与亮像素 3.8% < 8%（Item 184 深色飘带）——两条都已在 head 04574c3 修掉；head 04574c3 的 run 48330030816 本身全绿，随后 master 又落了 PR #65 / Item 104，再并一次后以 run 48333679575 为准。

## 本机实跑

- `./gradlew build test --no-build-cache --rerun-tasks`：`BUILD SUCCESSFUL in 34s`；解析 `build/test-results/test/*.xml` → 90 份、tests=621、failures=0、errors=0、skipped=0（master 再并入 #65 / Item 104 后从 613 涨到 621）。
- 判据合成自测（`.tmp-item175/selftest.py`，临时脚本不入库）：854×480 合成图造三种形态 —— fixed 绿（C/D 牌面内 224 / 99%、牌面外 0、A/B 59）、bug 红在「透光上限」（A/B 237 > 110）、sky 红在「没有一块牌整块落在面板矩形内」。面板矩形里固定放**两块牌**，专门盯「只挖一块 → 另一块被当噪声」这条回归。
- 调机位自测（`.tmp-item175/aim_test.py`）：14 条全过 —— 偏航解析、老格式（无偏航）明确报错、−83° 朝天被拒、命令 yaw 差 20° 被拒、yaw 跨 ±180 归一、位置差 20 格被拒、`fits/inset/best_inside/nearest` 几何。

## 产物

- `tools/overlay_audit/item175_aim.py`（调机位：原机位已满足就不动相机；否则按诊断实测增益只转 yaw/pitch，每步核对位置+偏航+俯仰，丢牌即停并回退到已量到的最好机位）
- `tools/overlay_audit/item175_gate.py`（判据：牌面矩形取面板关那一帧的当场诊断，差分只认牌面矩形，其余区域开洞后限额）
- `ci/visual/scenario/worldbox/item175-gate.sh`（判据入口，`visual.yml` 的 `gate_script`）
- `ci/visual/scenario/worldbox/eventlog-i18n.sh`（`layer_shots`：七张图 + 两份诊断落盘）
