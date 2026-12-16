# 报告：上帝能力选中即进入瞄准态（Item 299）

## 结论

- 点选能力只进瞄准态，左键落点执行、右键取消；真人手势与注入点击汇到 `GodAim.tap` 一个入口。
- 老场景 `god-panel.sh` 断言未放宽一字，只加 `aim_land_if_armed`（选中后补一步「瞄准 → 左键落点」）。
- 新增场景 `god-aim.sh` 与门禁 `god-aim-gate.sh`（G540–G544）已云端实跑通过：**视觉运行 655，12 条断言全 PASS**；build+game-test 运行 1107 见下。

## 根因（云端首次实跑暴露，均已在场景脚本侧修复）

1. **手动选点态拦截点击**：`god-aim.sh` 以 `VB_SCENE_LIB_ONLY=1` 导入 `three-cities.sh` 只借工具函数，库体里的 `setup three`/`setup go` 不执行。新世界落在手动选点态，`PlacementInput.handleClick` 先吃掉所有 `/api/input/tap`，`GodPanel.tap` 轮不到。修复：开局显式 `setup three`（关选点）+ `setup go`（开跑），并用 `/worldbox view place info` 读 `放置 选点=否` 复核。
2. **世界点压在 HUD 控制条上**：世界点原写死 `GUIH/6`，落在状态控制条 `#ctl`（y 24~44）上，左键点被「+1 年」芯片吞掉，客户端日志出现 `跳过 360 天 → 第20天`（time jump），`GodAim` 始终无 `已发`。修复：新增 `pick_clear_world_point`，从客户端 `RECT-BEGIN` 转储解析全部 `el=` 矩形，在候选格中取与所有矩形（margin=6）都不相交的点；本轮取 `GUI=(213,52)`（距 `#ctl` 下沿余量 8px）。
3. **门禁取数错位**：`cli_last '瞄准 光标='` 取的是整份切片最后一条光标读数，而步骤 4 重选能力时也会打一条（光标还停在能力格），导致 G542b/c、G543 与步骤 3 的 `已发` 落点对不上。修复：以 `已发` 行号为准，取该行之前最后一条 `瞄准 光标=`；无 `已发` 时回退原口径。判据意图与门禁声明一致，未放宽。

## 关键取舍

- **落点来源是光标（mouseHandler 坐标），不是 tap 传进来的 guiX/guiY**：注入点击先移逻辑光标再触发，两者一致；云端无真鼠标，故场景先 `/api/input/move`（设备像素）再 `/api/input/tap`（GUI 像素）。
- **右键取消必须进 OVERVIEW 段**：`gestureAllowed` 只认 OVERVIEW；沙盘默认在 tp 后落进死区（nearBelow/overviewAbove 之间），故场景显式 `/worldbox view force overview` 并用 `/worldbox view info` 的 `操控 视角段=` 行确认。
- **落点可能为空**（`ScreenRay` 超过 1500 格或 `surface<0`）：场景按视角段选点——OVERVIEW 取 `GUIH/6`（俯瞰正交，任意点都打到地），NEAR 取中心（约 186 格落地）。本轮最终世界点改为 HUD 避让后的 `(213,52)`，落点 `(512,530)` 仍在 256 格阈值内，来源判为「光标」而非「视线」。
- **服务端按落点复核**：超距回退视线口径并打日志，动作仍执行，老断言 `ok=` 不受影响。

## 验证（实跑命令与结果）

**本机**

- `./gradlew compileJava --offline -q` → 退出码 0（只有 deprecation 提示）。
- `./gradlew test --offline` → 1014 条用例，1 条失败：`WarBaselineUnchangedTest.noWarWorldMatchesBaseline`，失败原因是行尾符——本机检出为 CRLF，基线文本块为 `\n`（`git` 报告该源文件 116 CR / 116 LF）。纯本机检出假红，与本次改动无关（本项只改 `ci/visual/scenario/worldbox/*.sh`）；Linux CI 无此差异。
- `bash -n` 通过：`god-aim.sh`、`god-aim-gate.sh`、`god-panel.sh`。
- `god-aim-gate.sh` 合成用例两向验证：构造齐全证据 → 5 个门禁共 12 条断言全 PASS、退出 0；把左键落点改成别的格 → 2 条断言 FAIL、退出 1（服务端回执口径用真实日志里的「→ ok=true」。

**云端**

- 视觉 `visual.yml` run **655**（head `a5fd8491`）→ `conclusion=success`。产物 `client.log` 实测：`选点开关：放置 选点=否 … 城数=3 部落数=3`；`世界点 GUI=(213,52) 设备=(426,104)`；步骤 1 `瞄准 进入 能力=sculpt.raise`，选中前后回执条数均为 0；步骤 3 `瞄准 落点=(512,530) 已发 能力=sculpt.raise 光标=(213.0,52.0)`；步骤 4 `瞄准 取消 能力=sculpt.raise`，取消前后回执条数均为 1。跳年日志 0 条，点击命中空白带 `hit=-`。门禁 `god-aim-gate-assertions.txt`：**12 条断言全 PASS、FAIL 0**（G540；G541a/b；G542a/b/c；G543a/b/c/d；G544a/b，共 12 条）。
- build+game-test `build.yml` run **1107**（`workflow_dispatch`，head `a5fd8491`）→ `conclusion=success`。`build` job success（Linux 侧单测通过，无 CRLF 假红）；`game-test` job 两档全绿：`sandbox.size=512` → `139 GAME TESTS COMPLETE IN 8.592 min` / `All 139 required tests passed`；`sandbox.size=1024` → `139 GAME TESTS COMPLETE IN 33.80 min` / `All 139 required tests passed`，`BUILD SUCCESSFUL in 34m 8s`。

## 未验证 / 边界

- 仓库根目录无 `GATES.md`（`glob` 复核无），`CLAUDE.md` 提到的门禁清单文件缺失，故新增门禁 G540–G544 无法登记；本项如实记录、未新建、未虚构。
- `CLAUDE.md` 里「当前已到 G178」的口径与仓内脚本实际编号（已用 G539 之后）不一致，未改规则文件，只报告。
- 本机未跑 `runGameTestServer`（本会话环境无 `mcgate` 槽位工具），game-test 以 CI 运行 1107 为准。