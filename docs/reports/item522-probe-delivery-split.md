# Item 522 返工：探针只留在门禁图，成品交付图摘掉

## 结论

- 成品交付图（4 张）不含洋红探针块：`magenta_frac = 0.0000`（判据 < 0.01）。
- 门禁图仍带探针：`iris-overview 0.2498 / iris-near 0.2340 / iris-sea 0.2506 / iris-far 0.2500`（判据 0.15~0.40 未改）。
- 云端视觉门禁 `visual-shot.yml@visual-v5` 运行 50968607987：`verdict=PASS`（两段门禁全绿）。

## 改法（不动水体渲染）

1. `client/postfx/PostFxLayer.java`：探针标志 `run/worldbox-postfx-probe.flag` 改为每帧重读（原来只在后处理链载入时读一次并缓存，放上就关不掉）；`ViewFx.probe()` 通道保留。周期日志多打实时 `probe=` 状态。
2. `ci/visual/scenario/worldbox/prep-iris-probe.sh`：仍负责放上 flag（门禁图阶段探针开）。
3. `tools/iris_scene.py`：同一机位先拍门禁图 `shots/iris-<kind>.png`（flag 在），随后删掉 flag 等 2 秒再拍成品图 `shots/deliver/iris-<kind>.png`，拍完把 flag 放回。机位、等待时长、顺序不变。
4. `ci/visual/scenario/worldbox/iris_water_gate.py`：原有 0.15~0.40 探针判据一字未动；新增 4 张 deliver 图的存在性与 `magenta_frac < 0.01` 判据，写进 gate 输出。
5. `.github/workflows/visual.yml`：脚手架引用 `@visual-v4` → `@visual-v5`。

## 运行记录（本机不起 JVM，全部云端）

| 运行 | 结果 | 备注 |
|---|---|---|
| 50962099595 | 失败 | 场景脚本缩进错误（已修） |
| 50962982804 | 失败 | 探针走客户端指令未生效（后改成每帧读 flag） |
| 50964556276 | 失败 | 探针指令路径写错，已改 |
| 50966337312 | 失败 | 水门禁 PASS；旧国界门禁 kingdom_frac 0.01407 差一点（见下） |
| 50968607987 | **成功** | `verdict=PASS`，kingdom_frac 0.02002 |

## 已知风险：旧国界门禁余量很薄

- 旧门禁 `iris_gate.py` 的 `kingdom_frac >= 0.0150` 在 main 上就是擦线：main 基线运行 50967805626 为 0.01517。
- 同一场景不同运行的值在 0.0141~0.0200 之间波动（领土/填色像素是模拟世界状态，本身每次略有不同），本轮前两次尝试 0.01425、0.01407 被判红，第三次 0.02002 通过。与探针改动无关。
- 阈值未动；若后续再踩到，建议另开条目评估该阈值或采样区。

## 取证

- 运行：https://github.com/YuMo-233/worldbox/actions/runs/50968607987
- 成品图目录（artifact 内）：`worldbox/iris/shots/deliver/iris-{overview,near,sea,far}.png`
- 门禁图（带探针）：`worldbox/iris/shots/iris-{overview,near,sea,far}.png`
- 本仓库预览：`docs/reports/assets/item522-probe-delivery-split/iris-*.png`
