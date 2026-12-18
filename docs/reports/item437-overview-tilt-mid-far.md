# Item 437 俯瞰倾角扩展到 MID/FAR：交付报告

## 结论

- 实现：MID / FAR 像素档的世界锁死画布现在按相机 yaw + pitch 反算屏幕像素，倾角生效时不再错位；`overviewTilt` 默认倾角（pitch 15 / yaw -10）在三档都会把相机 trap 到正俯 90°，MID/FAR 画布随之反向映射。
- 名牌：MID/FAR 倾角生效时仍走正交布局（`NameplateLayout.nextMode` 认倾角档），不会在倾角态里退回透视布局。
- 视觉门禁：新增 MID / FAR 两个对照场景，判据与 Item 423 同值、未放宽，当前云端 `verdict=PASS`。
- 负向对照：同一门禁在初始场景参数下（变化幅度不足）判 `verdict=FAIL`，说明门禁不是恒真。
- 未合并 PR：按任务要求只推分支、开 PR，不做合并。

## 分支与 PR

- 分支：`YuMo-233/item437-tilt-mid-far`（基线 `origin/master` `6e1d2541`）
- PR：[#276](https://github.com/YuMo-233/worldbox/pull/276)
- 最新 HEAD：`a4059e52`

## 提交

| 提交 | 内容 |
| --- | --- |
| `f2642ea7` | item437：把倾角相机接入 MID/FAR 世界锁死画布并保持正交名牌布局（9 个源码文件） |
| `3573ca5e` | test：覆盖世界锁死倾角映射与正交名牌布局（`OverviewTiltTest.java`） |
| `fcde73f6` | test：新增 MID/FAR 俯瞰倾角云端场景与门禁（6 个新文件 + `overview-tilt.sh` 头注释） |
| `82a360b2` | docs：描述三档倾角与正交名牌布局（ADR 0011 / 0014 / 0022、spec、debug 地图） |
| `3983b9fc` | test：把 MID/FAR 对照机位放进能占满画布的档位，抬高变化幅度 |
| `a4059e52` | test：FAR 用 854x720 窗口，让 1024 棋盘在 FAR 档几乎占满，均值更稳 |

## 改动文件

源码：`Config.java`、`OverviewTilt.java`、`SandboxCameraController.java`、`sandbox_post.fsh`、`sandbox_post.json`、`SandboxPixelRenderer.java`、`NameplateLayout.java`、`NameplateRenderer.java`。

测试：`OverviewTiltTest.java`、`NameplateLayoutTest.java`。

视觉场景/门禁：`ci/visual/scenario/worldbox/overview-tilt-mid.sh`、`overview-tilt-far.sh`、`overview-tilt-mid-gate.py`、`overview-tilt-far-gate.py`、`overview-tilt-mid-gate.sh`、`overview-tilt-far-gate.sh`。

文档：`docs/adr/0011-orthographic-sandbox-camera.md`、`docs/adr/0014-sprites-always-upright.md`、`docs/adr/0022-sandbox-pixel-bands.md`、`specs/worldbox-ortho-camera.md`、`docs/debug_md/sandbox_debug.md`。

## 判据（写死，与 Item 423 同值）

```python
MIN_MEAN_ABS = 25.0       # 全图平均绝对差（0-255）
MIN_CHANGED_FRAC = 0.35   # 变化像素占比（任一通道 |diff| > 12）
```

门禁检查项：

- 两图尺寸一致
- 画面非黑（`nonblack >= 0.9`）
- 默认配置 15 / -10 落盘：`overviewTiltPitch = 15.0` 与 `overviewTiltYaw = -10.0`
- 热重载写入 0 / 0：`overviewTiltPitch = 0.0` 与 `overviewTiltYaw = 0.0`
- 像素档位在 MID/FAR（`中远段(MID)` / `最远段(FAR)`）且 `世界锁死=是`
- 默认倾角生效：机位读数含 `俯仰75° 偏航170°`
- 热重载生效：机位读数含 `俯仰90°` 与 `偏航180°`（或 `-180°`）
- 相机 trap 日志包含 `pitch 75.0→90.0`
- 默认倾角 vs 倾角 0 明显不同：`mean_abs >= 25.0` 且 `changed_frac >= 0.35`

## 云端运行

| 场景 | Run | 结论 | 实测 |
| --- | --- | --- | --- |
| MID | [50408500331](https://github.com/YuMo-233/worldbox/actions/runs/50408500331) | success | `mean_abs=28.20` `changed_frac=0.621` |
| FAR | [50411399444](https://github.com/YuMo-233/worldbox/actions/runs/50411399444) | success | `mean_abs=31.69` `changed_frac=0.668` |

Build & GameTest（最新 HEAD `a4059e52`）：[50411382943](https://github.com/YuMo-233/worldbox/actions/runs/50411382943)，三个档位（build、512、1024）以 PR 运行为准。

## 负向对照（门禁变红证据）

| 场景 | Run | 实测 | 结论 |
| --- | --- | --- | --- |
| MID（初始场景参数，变化幅度不足） | [50406865297](https://github.com/YuMo-233/worldbox/actions/runs/50406865297) | `mean_abs=24.77` `changed_frac=0.580` | `overview_tilt_mid_gate verdict=FAIL` |
| FAR（854x480 窗口，变化幅度不足） | [50408505109](https://github.com/YuMo-233/worldbox/actions/runs/50408505109) | `mean_abs=24.38` `changed_frac=0.465` | `overview_tilt_far_gate verdict=FAIL` |

两次失败都是同一判据、未放宽阈值；说明门禁不是恒真。

## 产物路径

- MID 截图与读数：`build/mid-run2/worldbox/overview-tilt-mid/shots/overview-tilt-mid-default.png`、`overview-tilt-mid-zero.png`、`tilt-readings.txt`
- MID 门禁输出：`build/mid-run2/worldbox/overview-tilt-mid/overview-tilt-mid-gate.txt`
- FAR 截图与读数：`build/far-run3/worldbox/overview-tilt-far/shots/overview-tilt-far-default.png`、`overview-tilt-far-zero.png`、`tilt-readings.txt`
- FAR 门禁输出：`build/far-run3/worldbox/overview-tilt-far/overview-tilt-far-gate.txt`

云端 artifact 目录：`ci-visual-out/worldbox/overview-tilt-mid/`、`ci-visual-out/worldbox/overview-tilt-far/`（含 `shots/` 与门禁输出）。

## 说明

- FAR 场景为了把 1024 棋盘尽量占满画布，把窗口抬到 854x720；门禁只比较两张图尺寸一致，未改判据。
- 热重载等待在部分云端运行时会超过设定等待秒数并打印警告，但后续读数仍能读到 `pitch 75.0→90.0`，门禁照常 `PASS`。