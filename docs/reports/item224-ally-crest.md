# Item 224 结盟纹章——画面验收

## 要证明的三件事

1. 玩家政体首都名牌的**盟友格**里，画的是 AI 政体的**王国色**，不是随手一个色。
2. 这条联盟是**世界模型自己结出来的**（日志里有 `[alliance] formed`），不是场景脚本硬写死一个 `AllyCell`。
3. 没结盟时同一机位同一时刻**没有**盟友格——说明第 1 条不是「一直在画」造成的巧合。

## 三张图各证明什么

| 图 | 内容 | 证明什么 |
|---|---|---|
| `01-overview.png` | 玩家政体首都的全景，名牌可读 | 牌在位、相机在现场 |
| `02-closeup.png` | 从 `01` 同一帧按 `closeup.rect` 裁出的名牌特写，4 倍放大 | 盟友格的**形状与颜色**能看清 |
| `03-noalliance.png` | 同机位、同一世界时间，联盟还没形成 | 盟友格是联盟带来的，不是常驻装饰 |

图只存盘，不进仓库（`docs/debug_shots/` 已 gitignore）。

## 判据

判据脚本 `tools/item224_crest.py`，场景 `ci/visual/scenario/worldbox/item224-ally-crest.sh`。

| # | 判据 | 失败意味着 |
|---|---|---|
| 1 | 日志里有 `[nameplate] ally-cell` 行，且政体名可读 | 盟友格根本没画 |
| 2 | 每行 `crest == kingdom`、`match=true` | 格子里颜色不是该政体的王国色 |
| 3 | `crest` 色在诊断的**王国色并集**里（颜色对得上号） | 颜色抄对了但根本不属于任何在场政体 |
| 4 | `crest != 玩家自己的王国色` | 把自己当盟友（冒名） |
| 5 | 有 `[alliance] formed` 且 `via=respond`/`via=ai`，与画面同一帧 | 画面里的联盟找不到出处，等于脚本画的 |
| 6 | 日志里没有 `sim stance` | 关系是被指令硬改的，不是模型算的 |
| 7 | **能力验证**：同一份日志截到第一行 `formed` 之前，判据 1~5 必须全红 | 判据本身没能力，绿了也不算 |
| 8 | `02-closeup.png` 非空**且**有真实像素（尺寸 > 0、颜色种类 ≥2、非黑比例 > 0.05），并留下 `closeup.rect` 产地 | 特写是空文件/纯色图，或不是从全景裁的 |
| 9 | `camera.held` ≥ 3 次且没有任何 `camera.fell` | 机位在场景里掉了，图上的牌不是那个机位拍的 |

判据 7 是「门禁能不能红」的自证：把日志切成结盟之前，前五条必须全部失败。
判据 8、9 是交付物的自证：图有内容、机位没掉。

## 对照基线

基线取 `f8964353`（不含结盟信号写入）。同一场景、同一种子跑出来：

- `[nameplate] ally-cell` 命中 **0** 处
- `[alliance] formed` 命中 **0** 处
- `diplo respond … accept <polityId>` 在基线上不可用（该参数是后加的）

所以绿灯只可能来自本次改动，不会因为门禁太松而假绿。

## 云端复跑

```
gh workflow run visual.yml -f scene=worldbox/item224-ally-crest -f seed=20261206
```

产物：`gh run download <run-id>` → `…/item224-ally-crest/{client.log, shots/}`。
判据回读：`python3 tools/item224_crest.py --log <client.log> --shots <shots 目录>`。

## 机位为什么要旁观者

高空悬停机位在**创造模式**下会自由落体：`tp` 之后十几秒就掉到地面，牌被距离剔除，
拍出来的画面里没有牌。`/worldbox god on` 走控制台执行时会因为 `source.getPlayer()` 为
`null` 静默返回 0（拒绝信息不进客户端日志），所以机位其实从来没钉住过。

场景脚本现在用两条互补指令：`execute as <玩家> run worldbox god on` 补上执行源，
再无条件补一条原生的 `/gamemode spectator <玩家>`。之后 `move_camera` 会在 `tp` 完
停 12 秒复核一次 y 坐标，掉下去就当场写 `camera.fell` 并判红，不会等到拍完图才发现。
