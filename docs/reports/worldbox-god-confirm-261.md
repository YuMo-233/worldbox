# Item 261 上帝能力四修（破坏类确认 / 落点指示 / 撤销间距 / 热键固定）

PR #169，分支 `item261-god-undo-crosshair`。

## 结论

| 判据 | 结果 | 云端实测读数 |
|---|---|---|
| V1 第一次点世界不动世界、点确认才执行 | PASS（6 条） | `确认 请求 能力=disaster.quake 落点=(512,548)`；`条rect=(94,52,240,30)`；首次区间「已发」=0、回执 0→0；确认后「已发」、回执 0→1 |
| V2 点取消不动世界 | PASS（3 条） | `确认 取消 能力=disaster.plague`；取消区间「已发」=0、回执 1→1 |
| V3 指示对准 pick() 目标格 | PASS（3 条） | 指示格=(512,562) 屏幕=(214,120) 方块宽=2.1px；`picktest` 射线格=(512,562) |
| V4 连用三个能力后 9 格位置不变 | PASS（3 条） | `1=disaster.quake,…,9=view.god_on` 用前用后逐位相同 |
| V5 撤销与铲平净距 ≥40px | PASS（2 条） | RECT 探针实测 57px |

云端运行：

- build+game-test（手动触发）`49904054257`：`build` / `game-test (sandbox=512)` / `game-test (sandbox=1024)` 全绿，两档各 `145 GAME TESTS COMPLETE`、`All 145 required tests passed`。
- visual `49910136768`：`verdict=PASS`，`汇总：PASS=17 FAIL=0 SKIP=0`；场景 `worldbox/item261-god-undo`，scaffold `visual-v4`，prep 用默认 `prep-yumoai.sh`。

## 实现要点（代码读不到的那部分）

- **确认条几何**：条压在视口上方空白带（y=52，高 30），因为上帝面板贴左下、状态条贴顶，中间那条带没有 HUD —— 压在左下会跟面板按钮抢点击。`GodConfirm.layout` 与 `hit` 同一份矩形，所以画在哪就能点在哪。
- **点条外**：同效「作废」并把这一击交回平常流程，不吞玩家点击。
- **确认条指纹**：同一能力打同一格时日志行不变，确认 / 取消后清一次指纹，云端才拿得到第二行（否则 V2 等不到 `确认 待确认`）。
- **落点指示**：`GuiMixin` 在原来取消准星那条路径调 `GodLanding.render`，用 `GodActionService.pickResult`（与服务端 `target()` 同一方法）算目标格；读数每秒心跳一次，因为原来只在变化时打，脚本等不到当前帧。
- **picktest 坐标口径**：`/worldbox view picktest` 与 `GodAim` / `GodLanding` 同一个 `ScreenRay` 口径，参数是 **GUI 坐标**，不是设备像素；传设备像素会让射线整条偏到画面右下（实测差 (102,57) 格）。
- **撤销间距**：`god.html` 里撤销挪进独立 `.wb-god-sep`（44px 外边距 + 8px 内边距 + 一道竖线）；基类 `.wb-god-grid` 是不换行 flex，所以两键仍在同一行，净距 57px。详情面板那档是 4 列换行网格，缩进清零（否则撤销被顶到下一行还缩一截）。
- **热键固定**：`GodRecents.touch` 已在这一排里就原地不动、有空档补末尾、满 9 格不变；`GodRecents.slots()` 给出一行「1=…」供门禁逐位比对。

## 与工单描述不符之处（按现状调整）

1. 工单说「外交宣战 / 背叛已有二次确认，复用那一套」——`god/` 包里没有 confirm 代码。全仓的确认条基础设施是 `client/setup/PlacementConfirm` + `PlacementConfirmHud`，新增的 `GodConfirm` 照那套状态机做（挂起 + 8s TTL + 版面点中同源）。
2. `GodRecentsTest` 三条用例与 `GodDisasterGameTest` ⑥b 原本写死「挪到最前 / 挤掉最旧」的旧契约，随 D 改成固定槽位。都是开发期单测，不是 V1~V5 判据，阈值一条没放宽。

## 踩过的坑（两轮云端才绿）

- 第一轮 visual 红：把场景脚本同时当 `prep_script` 传了，脚本在客户端起来之前就跑，`/api/game/create` 直接 connection refused。`prep_script` 要保持默认 `prep-yumoai.sh`，场景走 `scene` 参数。
- 第二轮 visual 红：V3c 对账把 GUI 坐标乘了 SCALE 当设备像素，射线偏掉。

## 门禁脚本

- 场景：`ci/visual/scenario/worldbox/item261-god-undo.sh`
- 判据：`ci/visual/scenario/worldbox/item261-god-undo-gate.sh`（V1~V5 共 17 条断言）