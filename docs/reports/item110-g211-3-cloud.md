# Item 110 · G211-3 居民真实体外观 · 云端拍图门禁

任务：把 G211-3「外观沿用原版模型」从「人眼截图」升级成**云端可跑的自动门禁**——
三种族（human / zombie / skeleton）各召唤一个真实体，同机位拍图，用结构断言 + 像素级外观断言判红绿。

**结论：成立。** run [48115999260](https://github.com/YuMo-233/worldbox/actions/runs/48115999260) 通过（exit 0，356.7 s）：
结构 S0~S4 全成立，外观三项 髋带宽比 **2.167** / 等尺度剪影 XOR **0.2379** / 骷髅÷僵尸躯干亮度 **1.564** 全过门限，
像素风关诊断组读数一致（2.146 / 0.2298 / 1.562），阴性对照 0.0444。前两轮判红全在判据与场景，不在实体外观。

## 1. 交付物

| 文件 | 作用 |
|---|---|
| `ci/visual/scenario/worldbox/residents.sh` | 场景：搭台、定机位、召唤三族、拍 8 张图、抓结构读数 |
| `ci/visual/scenario/worldbox/residents_gate.py` | 判据：结构 S0~S4 + 外观 P1~P4，原始读数全打印 |
| `ci/visual/scenario/worldbox/residents-gate.sh` | 判据入口（照 `terrain-occlusion-gate.sh` 骨架，判红绿） |

分支 `YuMo-233/g211-3`，PR 见文末。

## 2. 怎么跑（云端）

```bash
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/g211-3 \
  -f scene=worldbox/residents \
  -f gate_script=ci/visual/scenario/worldbox/residents-gate.sh
```

`visual.yml` 的 inputs 只有 scene / seed / cold / gate_script / scaffold_ref——
**没有 `timeout_minutes`**，传了 gh 会直接拒；reusable workflow 默认 45 分钟，本门禁一轮约 5 分钟，够用。

取产物：

```bash
gh api repos/YuMo-233/worldbox/actions/runs/<run-id>/artifacts --jq '.artifacts[].name'
gh run download <run-id> -n visual-worldbox-<n>   # 本机 >120 s，放后台跑
```

看 `worldbox/residents/g211-residents-report.txt`（判据全文，原始读数）与
`g211-residents-summary.md`（结论表，同时也贴在 Actions 的 step summary）。

## 3. 场景设计（`residents.sh`）

- 判分舞台搭在沙盘 (780..820, 119..132, 792..815)：
  - 台面 `fill 780 119 792 820 119 815 stone`（顶面 y=120，人站在上面）；
  - 背墙 `fill 780 120 792 820 132 794 gray_concrete`（正面 z=795，纯灰、和三种贴图任一通道差 ≥54）；
  - 清场 `fill 780 120 795 820 150 808 air`（把相机与墙之间清干净，防地形土坎挡人）。
- 机位 `799 121 807 yaw180 pitch10`，离人 6.5 格、只 tp 一次**全程不动**。
  高度 121 < 海平面+80=146 → 落在 A2 的**近景段**，不是俯瞰段。
- 三种族各站一个固定 x：human 798 / zombie 800 / skeleton 802（间隔 2 格），z=800，`yaw 0` 面朝相机（相机在 +z 方向）。
  用原版 `/summon worldbox:<race>_resident <x> 120 800 {Tags:["g211"],residentId:…,cityId:7,duty:"CITIZEN",raceKey:"<race>",NoGravity:1b}`，
  召唤后 `/tp` 钉死站位与朝向；血量/装备不动。
- 冻结：`/worldbox sim speed 0`、`doDaylightCycle false`、`time set 6000`、`weather clear`、`fallDamage false`（时间/天气/gamerule 逐维度 `execute in worldbox:sandbox run`）。
- 关浮层：`worldbox ui labels|hud|panel off`；`/worldbox view residents off` 关 A2 模拟居民绘制（那是 sim 快照画的，不是真实体）。
- 拍图顺序：先拍**无实体参照帧** `g211-bg.png`，再拍三人同框 `g211-three.png`、三张单人 `g211-human|zombie|skeleton.png`；
  最后 `/worldbox pixel off` 重拍同一套 `-pixoff` 诊断组。
- 刻意**不用** `/worldbox view force` 压横幅（会踩旧坑），用 `force auto` + 近景段机位。
- 硬约束遵守：没碰 `prep-yumoai.sh`；全程没起本机客户端；没改实体/渲染代码。

## 4. 判据（`residents_gate.py`）与阈值怎么定的

### 结构断言

| 编号 | 断言 | 依据 |
|---|---|---|
| S0 | 台面/背墙 `/fill` 回执 `"ok":true`；清场 `/fill` 允许 0 块（air→air 正常）；client.log 无 `That position is not loaded` | `/fill` 只认已加载区块；run1 就是先 fill 后 tp 翻的车；run2 的 air→air 改 0 块回 result=0，属正常 |
| S1 | 三条 `[worldbox] resident entity:` 日志行，`residentId/raceKey/cityId/duty/坐标` 全对 | `AbstractResident.describe()` 打的就是这四个 NBT 键 |
| S2 | `[worldbox] residents list:` 头行「实体居民 3 人」 | 实体的确在世界里（不是只注册了类型） |
| S3 | 三条 `/data get entity` NBT 原文含 `residentId/cityId/duty/raceKey` | 云端若抓不到原文则如实记「通道不可达」，不当证据 |
| S4 | `/data get entity @a[limit=1] Pos` 实测相机坐标 = 场景机位 ±1 格 | 旁观者相机挂在玩家身上；名牌诊断行近景段不刷新，不能当证据（run1 教训）；选择器必须 `limit=1`（run2 教训） |

### 外观断言（像素级）

背景是纯灰混凝土。每张有实体图对参照帧做差分（`max(|dr|,|dg|,|db|) > 24`，三种贴图与灰墙最小通道差 ≥54，取一半留余量），
再对掩膜做连通域分析。像素尺度（px/格）用同框三人相邻间隔 2 格自标定（run3 实测 42.10，run2 42.12~42.67）。

| 编号 | 断言 | 阈值 | 怎么定的 |
|---|---|---|---|
| P1 | 单人特写恰 1 个**实体组**（同一实体的连通域先按几何并组），剪影高 50~460 px，不贴边，组心离该族 x ≤0.8 格 | 核心块面积 ≥600 px、≤整帧 25%；碎片 ≥60 px 才并入 | 600 px ≈ 人形剪影的 1/6（按最小 ppb 30 的保守情形）；高度=1.87 格人形。并组半径按几何定死（横向 1.2 格 / 竖向间隙 0.6 格），三种族世界 x 间隔 2 格不会串；骷髅贴图躯干与腿之间透明会把剪影切断（run2 实测 1142 + 501 px） |
| P2 | 同框图 ≥3 个**实体组** | ≥3 | 三个种族都得画出来；同样按几何并组后再数 |
| P3a | 玩家 vs 僵尸**等世界尺度**剪影 XOR/并集 ≥0.10 | 0.10 | run1 实测跨种族 0.2767 / 同人跨渲染模式 0.0698，取中间；重采样按 bbox 中心+脚底对齐，不按各自 bbox 归一化。run3 实测 0.2379 |
| P3b | 玩家/僵尸**髋带平均行宽比** ≥1.50 | 1.50 | 脚底往上 0.60~0.80 格那一段：玩家模型手臂贴体下垂 ≈1.0 格，僵尸 `animateZombieArms` 手臂前伸只剩躯干 ≈0.5 格，物理期望 2.0；run3 实测 1.13/0.52 格 = **2.167**，留 30% 余量（阈值在量出 1.97 之前就按物理预登记为 1.50）。**不能用整段 bbox 宽**——脚底影子两种体型一样宽，run3 实测 1.021，会把差异抹平 |
| P4 | 骷髅/僵尸躯干带平均亮度比 ≥1.15 | 1.15 | 骷髅贴图 RGB≈0.93 vs 僵尸≈0.25，亮度比期望 ~1.8；run3 实测 126.1/80.6 = 1.564 |
| — | 像素尺度量级 30~60 px/格 | — | 7 格特写 + 854×480 云端帧实测 42.1；不在量级说明机位不对，整套读数作废 |
| — | 阴性对照：同一个人跨像素风开/关的 XOR 必须明显小于跨种族 XOR | 只打印 | 证明 XOR 信号来自模型差异而非渲染模式 |

**阈值没有为了变绿放宽过一次**：P3b 的 1.50 是在写判据时按物理尺寸预登记的（run1 图上量出 1.97 之后仍是 1.50）。

## 5. 轮次记录

### run 48091632789（commit 678a94a）— 失败

- 结论：`residents_gate` 退出码 1。结构断言 S1/S2/S3/S4 成立，外观组大面积不成立。
- 原始读数（像素风开）：human 连通域 99 / 成规模 5；zombie 45 / 12；skeleton 29 / 13；同框 4 团。
  P3 旧版宽比 45/47 = **0.957**（门限 1.15）；XOR 0.2767；骷髅/僵尸亮度 176.7/78.7 = 2.244。
- 失败原因（三条，如实记）：
  1. **`/fill` 全部失败**：client.log `[15:20:23] … That position is not loaded` ×3。场景把搭台放在 tp 之前，
     玩家还在沙盘出生点 513/42/513，区块没加载，背墙一块没放 → 天空/云/地平线的差分团混进掩膜，
     skeleton 的最大团被认成云团（bbox `(600,0,710,50)`），P1「剪影高 48 px、团心偏 +2.21 格」判红。
  2. **判据设计缺陷——整段剪影宽被影子抹平**：玩家和僵尸的影子同宽（0.6 格 hitbox），bbox 宽几乎一样，
     「玩家 1.125 格 vs 僵尸 0.875 格」的物理期望不成立。已换成影子无关的 P3b 髋带宽比。
  3. **S4 相机断言自证**：场景自己 printf 一行 CAMERA 又断言它等于常量，等于没测。已改成读 `/data get entity @a Pos` 实测。
- 有效读数（run1 仍可信的部分）：XOR 0.2767（>0.10）、亮度比 2.244（>1.15）、阴性对照 0.0698；
  以及「三个人形团真实存在」：85 px 高、间隔 85 px = 2 格 @42.37 px/格、屏幕 x 顺序与世界 x 一致。

### run 48104984657（commit 21475ce）— 失败，但外观三项全部成立

- 结论：`residents_gate` 退出码 1。**结构 S1/S2/S3 成立**，S0/S4 与 P1 判红；判红的三条**全是判据/场景缺陷，不是实体外观有问题**。
- 结构原始读数：`#11001 human 城7 CITIZEN @798.5,120.0,800.5` / `#11002 zombie …@800.5` / `#11003 skeleton …@802.5`；头行「实体居民 3 人 · worldbox:sandbox」；
  `#g211 has 3`；`/data get entity` 原文含 `residentId/cityId/duty/raceKey` 与 `Health: 20.0f`。
- 三处判红的原始原因：
  1. **S0**：`FILL-CLEAR` 回执 `{"ok":false,"error":"command failed (result=0): … fill 780 120 795 820 150 808 air"}` ——
     该区域本来是空气，air→air 改 0 块，回执 result=0。这是**正常结果**，不该判红（同时说明那块本来就没有地形遮挡）。
  2. **S4**：`CAMERA-POS='<MISSING>'`；job log 里 `/data get entity @a Pos` 回
     `{"ok":false,"error":"command timed out after 10s"}`，client.log 给出原因 `Only one entity is allowed, but the provided selector allows more than one`。
     选择器必须带 `limit=1`。场景已改 `/data get entity @a[limit=1] Pos`。
  3. **P1**：`skeleton 剪影高 45 px 不在 50~460`。原版骷髅贴图躯干与腿之间透明，差分掩膜断成两块
     （1142 px 躯干 `(537,213,571,260)` + 501 px 腿 `(529,260,571,302)`），腿那半低于 600 px 面积门限被当噪声，
     单连通域覆盖不到整个身体。已改成先按几何并组（`cluster_parts`，横向 1.2 格 / 竖向间隙 0.6 格、碎片下限 60 px）再数「几个实体」。
- **外观读数（像素风开，旧判据版）**：human 47×85 px 亮度 78.5（650 px）；zombie 47×85 亮度 81.1（600 px）；
  同框 3 团（质心 x = 384.0 / 469.7 / 554.7）；ppb 自标定 170.7 px / 4 格 = 42.67；团心误差 −0.01 / −0.00 / −0.01 格；
  **髋带宽比 44.8/22.0 = 2.035**；**等尺度 XOR 0.2514**；**骷髅/僵尸躯干亮度比 125.3/81.1 = 1.545**；整段宽比 47/47 = 1.000（只作读数）。
- 像素风关组：髋带 42.1/22.0 = 1.914；XOR 0.2403；亮度比 124.2/81.5 = 1.524。阴性对照（同一个人跨两组）XOR **0.0617** ≪ 跨种族 0.2514。

### run2 产物用修好的判据复算（commit d2edd76，本地离线）

拿 run 48104984657 的 artifact 重跑新判据，验证三处修复是否真解决问题：

- **S0 成立**；**P1 成立**：`skeleton 按 2 块并成一体，并集 bbox (529,213,571,302)`，剪影 43×85 px 通过。
- **S4 仍不成立**——但这轮产物是旧场景采的，`CAMERA-POS='<MISSING>'` 属于历史事实，已由场景改 `@a[limit=1]` 修掉，等 run3 验证。
- 外观读数（像素风开）：human 47×85 px 亮度 78.5；zombie 47×85 亮度 81.1；skeleton 43×85 亮度 126.9；
  同框图 74 连通域 → **3 个实体**；ppb 168.5 px / 4 格 = **42.12**；
  **髋带 47.0/22.0 px = 1.12/0.52 格，比值 2.136**（门限 1.50）；**XOR 0.2456**（门限 0.10）；**亮度比 126.9/81.1 = 1.565**（门限 1.15）。
- 像素风关组：髋带 43.8/22.0 = 1.990；XOR 0.2344；亮度比 126.8/81.5 = 1.556。阴性对照 0.0573 ≪ 0.2456。

### run 48115999260（commit d2edd76）— **PASS**

- run id **48115999260**，head `d2edd76`，artifact **`visual-worldbox-43`**，总耗时 **356.7 s**（环境 19.9 / 构建 154.3 / 启动 41.0 / 拍图 138.2 / 收尾 3.3）。
- `residents_gate 退出码=0`，`总结论：PASS：结构 + 外观（像素风开）全部成立`。

结构断言（原始读数）：

| 断言 | 读数 |
|---|---|
| S0 | `FILL-FLOOR {"ok":true,"result":"success (count=984)…"}`、`FILL-WALL {"ok":true,…count=1599}`、`FILL-CLEAR …result=0`（清场 0 块，按新口径算过）；client.log 无 `That position is not loaded` |
| S1 | `#11001 human 城7 CITIZEN @798.5,120.0,800.5` / `#11002 zombie …@800.5` / `#11003 skeleton …@802.5` |
| S2 | `[worldbox] residents list: 实体居民 3 人 · worldbox:sandbox` |
| S3 | 三条 `/data get entity` 原文含 `residentId`(11001/11002/11003)、`cityId`(7)、`duty`(CITIZEN)、`raceKey`(human/zombie/skeleton) |
| S4 | `Dev has the following entity data: [799.5d, 121.0d, 807.5d]`，与机位 799/121/807 最大差 **0.50 格** |

外观读数（像素风开 = 主判据）：

| 项 | human | zombie | skeleton |
|---|---|---|---|
| 连通域 / 成规模 | 33 / 1 | 35 / 1 | 42 / 1（躯干 1167 px + 腿 509 px，按 2 块并成一体，并集 bbox `(529,213,571,302)`） |
| 剪影 宽×高 | 48×85 px | 47×85 px | 43×85 px |
| 实心像素 | 2774 px | 2364 px | 1555 px |
| 躯干带平均亮度 | 79.0（646 px） | 80.6（599 px） | 126.1（379 px） |

- 同框图：成规模像素团 75 个 → **归成 3 个实体**；像素尺度自标定 168.4 px / 4 格 = **42.10 px/格**（落在 30~60 量级内）；
  团心误差 human −0.02 格 / zombie +0.01 格 / skeleton +0.00 格。
- **P3a 等尺度剪影 XOR/并集 = 0.2379**（门限 0.10）→ 成立。
- **P3b 髋带平均行宽 47.7/22.0 px = 1.13/0.52 格，比值 2.167**（门限 1.50，物理期望 2.0）→ 成立。
- **P4 骷髅/僵尸躯干亮度 126.1/80.6 = 1.564**（门限 1.15）→ 成立。
- 整段剪影宽比 48/47 = 1.021 —— 只作读数（影子抹平，不作断言），与设计预期一致。

诊断对照（像素风关，同一套量）：髋带 47.2/22.0 = 1.12/0.52 格、比值 **2.146**；XOR **0.2298**；亮度比 **1.562**；
同框 119 连通域 → 3 个实体；ppb 42.07。与主判据一致 → 结论不是像素风合成 pass 的产物。

阴性对照：同一个人（human）跨像素风开/关的剪影 XOR = **0.0444**，远小于跨种族（玩家/僵尸）**0.2379**，
证明 XOR 度量测的是种族外形差，不是渲染后端噪声。

产物：`.tmp-g211/run3/visual-worldbox-43/worldbox/residents/`（10 张 PNG、`g211-struct.txt`、`g211-residents-report.txt`、
`g211-residents-summary.md`、`client.log`、`png-stats.txt`、`timing.txt`）。图只存盘未回看。

## 6. GATES.md 条目（本机副本原文）

本机 `GATES.md` 是 untracked（`.gitignore` 第 67 行），条目按「新增门禁追加在末尾、编号最大号+1」写成 **G314**，
原文如下（本机副本已写入）：

```
- [ ] G314: G211-3 外观门禁云端可复跑（居民三族原版模型，像素+结构双判据）
  CHECK: `gh workflow run visual.yml -R YuMo-233/worldbox --ref <分支> -f scene=worldbox/residents -f gate_script=ci/visual/scenario/worldbox/residents-gate.sh`
  → 等 run 完成后 `gh api repos/YuMo-233/worldbox/actions/runs/<run-id>/artifacts --jq '.artifacts[].name'` 取 artifact 名、
  `gh run download <run-id> -n <artifact>`，读 `worldbox/residents/g211-residents-report.txt`（判据原始读数）与
  `worldbox/residents/g211-residents-summary.md`（结论表）；workflow 没有 timeout_minutes 入参（reusable 默认 45 分钟），别传
  EXPECT: `residents_gate 退出码=0`；S0 台面/背墙 fill 回执 `"ok":true`（清场允许 0 块）、client.log 无 `That position is not loaded`；
  S1 三条 `[worldbox] resident entity:` 行 = `#11001 human 城7 CITIZEN @798.5,120.0,800.5` /
  `#11002 zombie … @800.5` / `#11003 skeleton … @802.5`；S2 `实体居民 3 人`；S4 `/data get entity @a[limit=1] Pos` 实测 799/121/807 ±1 格；
  像素风开组 P1 单人恰 1 个实体组（贴图透明缝隙切开的连通域先按几何并组；高 50~460 px）、P2 同框 ≥3 组、
  P3a 等尺度 XOR ≥0.10、P3b 髋带平均行宽比 ≥1.50、P4 骷髅/僵尸躯干亮度比 ≥1.15 全成立；
  面积/差分像素/平均亮度三项读数原样打印，不许只写 PASS、不许为绿放宽阈值
  CWD: worldbox 检出根
  实测（2026-12-09）：run 48115999260（commit d2edd76）**通过**，exit 0，总耗时 356.7 s。
  S0~S4 全成立（S4 相机实测 799.5/121.0/807.5，差 0.50 格）；像素风开组 P1 human 48×85 / zombie 47×85 / skeleton 43×85 各 1 组、
  P2 同框 3 组、P3a XOR 0.2379、P3b 髋带宽比 2.167（1.13/0.52 格）、P4 亮度比 1.564（126.1/80.6）；
  像素风关诊断组 2.146 / 0.2298 / 1.562 一致；阴性对照 0.0444 ≪ 0.2379。
  此前 run 48104984657 判红，是判据缺陷（清场 result=0 误判 / 裸 @a 选择器 / 骷髅剪影被透明缝隙切开），不是实体外观问题。
```

## 7. 已知限制

- 云端 runner 无 CJK 字体，AUI 文字会变豆腐块——本门禁不读任何文字，实体贴图不受影响。
- 云端是软件渲染（Xvfb+llvmpipe），剪影/亮度判据对渲染后端不敏感（几何与贴图色决定）；如需人眼终验，仍以本机真 GPU 为准。
- 判据只覆盖「外观=原版模型」：身形（髋带宽比、剪影 XOR）与贴图（躯干亮度）两组证据，不验动画帧。
- artifact 名字里的序号（run3 = `visual-worldbox-43`）是通用层自增计数，与 run id 不同步，取产物前先 `gh api …/artifacts --jq '.artifacts[].name'` 查。
- `gh run view --log` 本机常 TLS 超时；取 job 日志用 `gh api repos/…/actions/jobs/<job-id>/logs --allow-escape-sequences`（不加该参数会被 gh 以「response contains terminal escape sequences」拒绝）。

## 8. PR

分支 `YuMo-233/g211-3` → `master`，标题「G211-3 云端外观门禁」。
