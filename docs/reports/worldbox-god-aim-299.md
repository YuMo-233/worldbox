# 报告：上帝能力选中即进入瞄准态（Item 299）

## 结论

- 点选能力只进瞄准态，左键落点执行、右键取消；真人手势与注入点击汇到 `GodAim.tap` 一个入口。
- 老场景 `god-panel.sh` 断言未放宽一字，只加 `aim_land_if_armed`（选中后补一步「瞄准 → 左键落点」）。
- 新增场景 `god-aim.sh` 与门禁 `god-aim-gate.sh`（G540–G544），验证瞄准态全链路。

## 关键取舍

- **落点来源是光标（mouseHandler 坐标），不是 tap 传进来的 guiX/guiY**：注入点击先移逻辑光标再触发，两者一致；云端无真鼠标，故场景先 `/api/input/move`（设备像素）再 `/api/input/tap`（GUI 像素）。
- **右键取消必须进 OVERVIEW 段**：`gestureAllowed` 只认 OVERVIEW；沙盘默认在 tp 后落进死区（nearBelow/overviewAbove 之间），故场景显式 `/worldbox view force overview` 并用 `/worldbox view info` 的 `操控 视角段=` 行确认。
- **落点可能为空**（`ScreenRay` 超过 1500 格或 `surface<0`）：场景按视角段选点——OVERVIEW 取 `GUIH/6`（俯瞰正交，任意点都打到地），NEAR 取中心（约 186 格落地）。
- **服务端按落点复核**：超距回退视线口径并打日志，动作仍执行，老断言 `ok=` 不受影响。

## 验证（实跑命令与结果）

- `./gradlew compileJava --offline -q` → 退出码 0（只有 deprecation 提示）。
- `bash -n` 通过：`god-aim.sh`、`god-aim-gate.sh`、`god-panel.sh`。
- `god-aim-gate.sh` 合成用例两向验证：构造齐全证据 → 5 个门禁共 12 条断言全 PASS、退出 0；把左键落点改成别的格 → 2 条断言 FAIL、退出 1（服务端回执口径用真实日志里的「→ ok=true」。

## 未验证 / 待办

- 云端实跑尚未跑：`gh workflow run visual.yml -f scene=worldbox/god-aim -f gate_script=ci/visual/scenario/worldbox/god-aim-gate.sh`（历史命令默认 `zh_cn`）。实跑读数待补。
- 门禁号：仓库无 `GATES.md`，故取仓内脚本已用最大号 G539 之后编号（G540–G544）；`CLAUDE.md` 里「当前已到 G178」口径与仓内脚本实际编号不一致，未改规则文件。
- `god-panel.sh` 的 `aim_land_if_armed` 只有在实跑里才能确认 `瞄准 落点=… 已发` 出现；失败时会打 `【失败】` note 并让老断言判红，不会静默通过。
