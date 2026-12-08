# 三条门禁上云：Item 104 / 146 / 138

本机只剩 1.6–2.0 GB 可用内存、起一个客户端窗口要 2.6 GB，这三条门禁剩下的活全是「要开真客户端才读得出数」，
所以整体搬到 GitHub Actions 的 `visual.yml` 上跑。**本轮全程没有起本机客户端**，没用 mcgate 槽位，没跑本机 gradle。

- 分支：`YuMo-233/cloud-gates-3`（base = master；含 PR #25 的 Item 104 资产，云端跑 104 必须要有）
- 工具层：mc-ai-scaffold `@visual-v3`（比任务书写的 v2 多 retention/CJK；v2 的 `fonts-noto-cjk` 在 v3 里也继承着）
- 新增文件 10 个（见 PR），**判据常量一个没动**，`prep-yumoai.sh` 与 master 一字不差。

## 为什么要新写场景脚本

三条门禁原来都依赖本机 `mcadb launch` 起的客户端 + 手工点。云端客户端由 reusable workflow 的
`gradlew runClient` 起，HTTP 口一样（`/api/game/create`、`/api/screen/shot`、`/api/clientcommand`、`/api/call`），
所以只要把「摆世界 → 摆机位 → 读数 → 判红绿」写成脚本，读数就与真机等价。

判红绿这件事单独一层：`visual-shot.yml` 只认 `gate_script` 的退出码，而 `tools/g104_war_gates.py` 的
`main()` 永远 `return 0`（判定写在 `readings.json` 里），所以补 `tools/g104_cloud_gate.py` 做「读数 → 退出码」。

`tools/g104_war_gates.py` 只加了两个落盘位置的 env 覆盖（`G104_SHOT_DIR`、`G104_LOG`），
让图与 `readings.json` 落到 `ci-visual-out/` 里进 artifact；判据常量（`SEA_LEVEL`、机位、`FRONTLINE_RGB`、
噪声基线等）一行都没动。

## 运行命令

```
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/cloud-gates-3 \
  -f scene=worldbox/war-visuals       -f gate_script=ci/visual/scenario/worldbox/war-gate.sh -f timeout_minutes=70
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/cloud-gates-3 \
  -f scene=worldbox/sandbox-mouse     -f gate_script=ci/visual/scenario/worldbox/sandbox-mouse-gate.sh
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/cloud-gates-3 \
  -f scene=worldbox/sandbox-drag      -f gate_script=ci/visual/scenario/worldbox/sandbox-drag-gate.sh
```

`timeout_minutes` 是本次给 `visual.yml` 加的可选输入（默认 45，转给 reusable workflow）；战争视觉全流程
比拍图长，需要时在命令行调，不写死在工作流里。

---

## A. Item 104：G168–G172 五组 + 遮挡组

**跑的命令**：上表第一条。场景 `war-visuals.sh` → `tools/g104_war_gates.py all --port $VB_PORT`；
判据 `war-gate.sh` → `tools/g104_cloud_gate.py` 读 `readings.json`。

**期望**：五组 + 遮挡组全绿（G168 宣战前后纯红 0→>0；G169 2s 有血、13s 在噪声基线内且 `stains==0`；
G170 `captured` 且火焰色带∩差分∩bbox 三条件同时成立；G171 线缩短 >0.5 格、军队端位移 >0.5 格、
终点两帧一致、线长与几何预期差 <3 格；G172 近景纯红差分 0 且 footprint 内血迹 >0；occl footprint 内血迹 0
且 footprint 变化 ≥0.3）。

| 项 | 读数 | 判定 |
|---|---|---|
| run id | @@RUN_WAR@@ | |
| artifact | @@ART_WAR@@ | |
| G168 | @@A_G168@@ | @@A_G168_V@@ |
| G171 | @@A_G171@@ | @@A_G171_V@@ |
| G169 | @@A_G169@@ | @@A_G169_V@@ |
| G170 | @@A_G170@@ | @@A_G170_V@@ |
| G172 | @@A_G172@@ | @@A_G172_V@@ |
| occl（遮挡组） | @@A_OCCL@@ | @@A_OCCL_V@@ |
| overlay / zfight | @@A_EXTRA@@ | @@A_EXTRA_V@@ |

@@A_NARRATIVE@@

---

## B. Item 146：俯瞰 → 近景切换后的鼠标交接（只验结构）

**跑的命令**：上表第二条。场景 `sandbox-mouse.sh`（公共层 `sandbox-probe.sh`），判据 `sandbox-mouse-gate.sh`
→ `tsv-gate.sh` 读 `mouse-assertions.tsv`。

**期望**：四条结构断言全绿 ——
①俯瞰段 `mouseGrabbed=false`；②切到近景 `mouseGrabbed=true`；③反向再切回 `false`；
④开界面再关不被沙盘抢回光标。另加两条「不轮询」：每次切换交接日志恰好一条，等 6 秒不增。

切段不用 `/worldbox view force`（调试强制档，渐变走完会清掉再按高度重算，可能来回翻一轮），
而是服务端 `tp` 改相机高度，让状态机自己切 —— 这才是人类滚一下轮的真实路径。

| 项 | 读数 | 判定 |
|---|---|---|
| run id | @@RUN_MOUSE@@ | |
| artifact | @@ART_MOUSE@@ | |
| 窗口 active | @@B_ACTIVE@@ | 环境读数 |
| 俯瞰段 grabbed | @@B_GRAB_OV@@ | @@B_GRAB_OV_V@@ |
| 近景段 grabbed | @@B_GRAB_NEAR@@ | @@B_GRAB_NEAR_V@@ |
| 反向切回 | @@B_REVERSE@@ | @@B_REVERSE_V@@ |
| 开界面再关 | @@B_SCREEN@@ | @@B_SCREEN_V@@ |
| 不轮询（6s 不增） | @@B_NOPOLL@@ | @@B_NOPOLL_V@@ |

**读数取法**：`/api/state` 的 `screen.mouseGrabbed`（脚手架自带，`client/ClientState.java`）与模组
`/worldbox view info` 的「操控 … 鼠标grab=」两边对读，模组侧**没有加任何调试字段**。

@@B_NARRATIVE@@

---

## C. Item 138：右键拖 200 物理像素 → 相机 XZ 位移

**跑的命令**：上表第三条。场景 `sandbox-drag.sh`，判据 `sandbox-drag-gate.sh`。

**期望**：`相机XZ 位移 ≈ 200 × 1.5931 = 318.62`（±2%）。

318.6 只在「正交半高 ≈ 382.35 格」时成立：`worldPerPixel = 2×halfHeight/屏幕高度像素(480)`，
而 `halfHeight = (相机高度 − 海平面) × tan(fov/2)`。真机旁观者飞行态 fov 是 77°，云端 options `fov:0.0`
走的是 70°，直接拖 200px 会得到 363 格左右而不是 318.6。所以场景先读云端活 fov 反解相机高度，
把半高迭代到 382.344±0.5，再执行拖拽 —— 只改**机位**，没有改判据。

拖拽走模组自己的取证口 `/worldbox view drag gesture right 200 0`（客户端指令，`Side=right`）：
它调 `SandboxInputHandler.debugGesture`，与真鼠标按键进 GLFW 后走的是同一条状态机（按下 → dragTo → 松开），
所以云端不需要真鼠标。左键做对照组：`被接管=false`、相机 XZ 不动。

| 项 | 读数 | 判定 |
|---|---|---|
| run id | @@RUN_DRAG@@ | |
| artifact | @@ART_DRAG@@ | |
| 机位半高 | @@C_HALF@@ | @@C_HALF_V@@ |
| worldPerPixel | @@C_WPP@@ | @@C_WPP_V@@ |
| 右键拖 200px 位移 | @@C_MOVE@@ | @@C_MOVE_V@@ |
| 左键对照组 | @@C_LEFT@@ | @@C_LEFT_V@@ |

@@C_NARRATIVE@@

---

## 失败项与环境差异（如实记）

@@ENV_NOTES@@

## GATES.md（本机，不入 git）

本轮补的门禁段在 `GATES.md` 末尾（编号取现有最大号 +1），只写期望值与取证入口；
本报告里的 run id / artifact 就是该段的实测出处。
