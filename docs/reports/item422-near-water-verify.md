# Item 422：near 档水带被悬空树精灵盖住

## 症状

云端 visual.yml 的 worldbox/pixel-bands 场景在 near 档红，判据 `left≤-22, right≥+22, midcov≥0.85`、`WATER_LEVEL=25` 未改动。
失败 run 50868490259 的 `near 直边剖面` 里 x=+28 中段覆盖 0.44、x=-28 仅 0.20，四条直边被切成 2~3 段；
mid/far 档同样四条边全是 `段数=1 中段覆盖=1.00`，只有 near 档坏。

## 定位过程（先排除，再收束）

先把世界侧与几何侧逐位比对，全部排除：

- 世界侧：两 run `pixel-probes.txt` 逐字节相同且全过，`/fill` 注水都返回 result=0，384 枚下挖 setBlock 全部落地。
- 几何侧：两 run 的 V=1 细网格构建日志逐字相同（`四边形 417430 / 平顶 274432 / 侧壁 137578 / 水面 3855`，
  之后 `435223 / 水面 18594` 也相同），`water-pad` uniform 43 条同值（`padX=0.003271028 padY=0.0058333334`）。
- 颜色侧：白区是纯 `(255,255,255)`，与中心雪台顶面同色，不是浪花（浪花为 `(0.86,0.93,1.0)`）、
  也不是水半透明被冲淡；精灵贴图 `tree.png` 无纯白像素、无群系染色，均值 `(88,132,51)`。

真正的差异在精灵层：绿基线 run 50611305608 是 `真实树点 206/194 棵 → 按远景顶面抬平 44 棵（最多 2 格）`，
失败 run 是 `真实树点 2906 棵 → 抬平 675 棵（最多 32 格）`，且水带剖面里直接采到树精灵的绿 `(93,146,50)`。
32 格 = 95 − 63，正是环带被挖到水下后的落差：树点贴的是相邻台面的远景顶面，于是整棵悬在 8 格水带上方，
在 near 档（唯一不锁世界、画布跟相机走的档）后画压住水面，把连续水带切成 2~3 段。

## 修复

`src/main/java/com/yumo233/worldbox/client/render/FarSpriteRenderer.java`：树点重建循环里，
当 `renderedTop - map.surfaceY(x,z) > VoxelSurface.COARSE`（一整个粗格 = 8 格）时整棵不画，并计数 `hoistedSkip` 进日志。
实机正常埋深只有 0~2 格，超过一整个粗格就说明这列已被挖成水柱/深沟，把水带让出来。
顺带把 `kept[keptN++] = site` 移到判定之后，被跳过的树点不再进已建树点表。

门禁、阈值、判据脚本 `ci/visual/scenario/worldbox/pixel-bands-gate.py` 均未改动。

## 云端验证

| 场景 | run id | verdict 原文 |
| --- | --- | --- |
| worldbox/pixel-bands | [50913790955](https://github.com/YuMo-233/worldbox/actions/runs/50913790955) | `== 判据汇总：通过 18 项，未过 0 项 ==` |
| worldbox/post-fx | [50917092151](https://github.com/YuMo-233/worldbox/actions/runs/50917092151) | `post-fx verdict=PASS` |

两个 run 的 headSha 都是修复提交 `a3faebb4`。

修后 near 直边剖面（对照修前）：

```
修前：z=+28 段数=2 中段覆盖=0.93；z=-28 段数=1 中段覆盖=1.00；x=+28 段数=3 中段覆盖=0.44 X；x=-28 段数=2 中段覆盖=0.20 X
修后：z=+28 段数=2 中段覆盖=0.93；z=-28 段数=1 中段覆盖=1.00；x=+28 段数=3 中段覆盖=0.85；x=-28 段数=1 中段覆盖=1.00
```

四条边中段覆盖全部达到 0.85 门槛，`通过 18 项，未过 0 项`。

## 截图

云端产物已存盘在 `.artifacts422/`（仓库内、已加 exclude，不入库）：

- 修后 near/mid/far 六张图：`.artifacts422/pb-fix/visual-worldbox-1082/worldbox/pixel-bands/shots/`
- 修后门禁原文：`.artifacts422/pb-fix/visual-worldbox-1082/worldbox/pixel-bands/pixel-bands-gate.txt`
- 修前红图对照：`.artifacts422/pb-failed/worldbox/pixel-bands/shots/`
- 修后 post-fx 判据原文：`.artifacts422/post-fx-fix/visual-worldbox-1084/worldbox/post-fx/gate-run.txt`

near-huizi 图纯白像素占比：修前 0.0734 → 修后 0.0385（绿基线 0.0430）。