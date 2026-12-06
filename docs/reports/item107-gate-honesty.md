# Item 107：512 档选点门禁与 CI 失败码诚实性

- 日期：2026-12-06
- 分支：`YuMo/gate-honesty`
- 基线：本地 `master` = `1d0a977`（含 `fc5a8b4 合并对局框架第二批`）
- 范围：只改 GameTest 取点逻辑与 CI workflow，不动地形、生成器、可建规则，不动 `SimSnapshot.VERSION`

## 1. 512 档三条红的根因

失败用例：`game_place_rejects_bad_spot`、`game_place_two_players_starts_running`、
`game_place_command_and_click_payload`。报错是「玩家 A 落子应成功，实际：不可建立：水里」
或「指令落子后应算一个人选过，实际：0」。

测试 helper `settleableSpot` 原来用 `SandboxSim.isSettleable(x, z)` 判点。它按**精确格子**看
地形（`HeightmapTerrain`），跟真实维度地形同源，所以 512 档它认为 `(128,132)` 这种格子能建城。

但生产侧 `SetupService.placeTribe` 不是这么判的：

- `SetupService.placeTribe`（`src/main/java/com/yumo233/worldbox/sandbox/SetupService.java:198`）
  先取 `SetupService.gridOf(server, sim)`；
- `gridOf`（同文件 `:264`）从 `SandboxHeightmapSender.map(sandbox)` 拿**真实沙盘维度**的高度图
  （底层 `SandboxHeightmapFactory.build`），按 `SetupSites.SAMPLE_STEP = 8` 建一张合法性栅格；
- `SetupSites.classify` 只按采样格**格点**（`gx * 8, gz * 8`）那一列判水/陡坡；
- `Grid.reasonAt(x, z)` 把请求坐标折算到格点，所以格内任何一点都继承格点的结论。

512 档四分之一点 (128,128) 恰好落在一个「格点是水、格内 `(128,132)` 是陆地」的采样格里：
helper 按精确格子选中 `(128,132)`，`placeTribe` 按格点 `(128,128)` 判成 `WATER`，回
「不可建立：水里」。1024 档四分之一点 (256,256) 本身是陆地，所以一直绿。

一句话：**不是地形数据不对，是测试取点和生产落点用了两套粒度。**

## 2. 修法

`src/main/java/com/yumo233/worldbox/gametest/GameFramework2GameTest.java`：

- 新增 `terrainGrid(server, sim)`：直接调 `SetupService.gridOf(server, sim)`，拿生产侧同一份栅格；
  高度图不可用时抛 `AssertionError`，不再静默退回。
- `settleableSpot(server, sim, cx, cz, avoid)`：螺旋候选点必须同时满足
  1. `grid.reasonAt(x, z) == SetupSites.Reason.OK`（`placeTribe` 的第一道闸）；
  2. `sim.isSettleable(x, z)`（随后 `foundCity` 按精确地形的第二道闸）。
  两道的距离口径都用 `sim.settleMinDistance()`，`avoid` 参数保持原语义。
- `unbuildableSpot(server, sim)`：同样用真实栅格，先找 `WATER` / `TOO_STEEP`，找不到再退而求其次
  找任意非 `OK`（例如 `TOO_NEAR`）。原来按 `sim.isSettleable` 找的点在 512 档可能被真实维度
  认成陆地，会让「水面落子应被拒」这条断言失去意义。

没有改 `SandboxHeightmapFactory`、`SetupSites`、`SandboxSim`、地形生成或可建规则。

## 3. CI 吞掉失败码

`.github/workflows/build.yml` 的两个 GameTest 步骤原来是单行：

```yaml
run: ./gradlew runGameTestServer -Dsandbox.size=512 --console=plain 2>&1 | tee "$GITHUB_WORKSPACE/gametest-512.log"
```

GitHub Actions 的 bash 默认只开 `-e`，没开 `pipefail`；管道退出码取最后一个命令，`tee` 成功就是 0，
gradle 非零退出码被吞掉，run 仍可能显示 success（实证 run 47626508452）。

改成等价的块写法，只加 `set -o pipefail`，其余命令逐字保留：

```yaml
run: |
  set -o pipefail
  ./gradlew runGameTestServer -Dsandbox.size=512 --console=plain 2>&1 | tee "$GITHUB_WORKSPACE/gametest-512.log"
```

1024 步骤同样处理。没有改 job 依赖、超时、结果汇总步骤或其它 job。

## 4. 验收读数

本机（Windows，worktree `C:/Users/Administrator/orca/workspaces/小游戏mod/taniwha`）：

1. `./gradlew build --console=plain` → `BUILD SUCCESSFUL in 11s`
2. `./gradlew test --no-build-cache --rerun-tasks --console=plain` → `BUILD SUCCESSFUL in 11s`，
   `6 actionable tasks: 6 executed`
3. GameTest 两档（改 `run/config/worldbox-common.toml` 第 19 行 `size`）：
   - `size = 512` → `70 GAME TESTS COMPLETE IN 25.71 s`，`All 70 required tests passed :)`
     - `PASS game_place_rejects_bad_spot`
     - `PASS game_place_two_players_starts_running`
     - `PASS game_place_command_and_click_payload`
     - 落点读数：g123/g128 的 A `@128,136`、B `@384,384`；g124 被拒点 `@4,4`
       （「不可建立：水里」），在城头上重落回「不可建立：离城 100 格太近」
   - `size = 1024` → `70 GAME TESTS COMPLETE IN 47.75 s`，`All 70 required tests passed :)`
     - 同样三条 PASS；落点 `@256,256`、`@768,768`
   - 跑完已把配置还原成 `size = 1024`
4. MC 进程门禁：`mcgate acquire --holder gate-honesty --kind headless --hold 30` 后在
   `slot=headless-1` 上跑，跑完 `RELEASED slot=headless-1 holder=gate-honesty`。

## 5. 改动清单

- `src/main/java/com/yumo233/worldbox/gametest/GameFramework2GameTest.java`
- `.github/workflows/build.yml`
- `GATES.md`（新增 G107-1 / G107-2）
- `docs/reports/item107-gate-honesty.md`（本文件）

未动 `docs/adr/`、`CONTEXT.md`、`specs/`、`SimSnapshot.VERSION`。

## 6. 基线的实际情况（需要协调者知道）

`origin/master` 当前 `b0fe9ee 合并对局框架第一批`，**没有** `GameFramework2GameTest.java`
（对局框架第二批还只在本地 `master` / `YuMo-233/gametest-isolation` 等分支上）。
本单要修的测试文件只存在于本地 `master = 1d0a977`，所以分支从本地 `master` 开出；
`origin/master` 与本地 `master` 之间相差 20 个未推送提交（含 `fc5a8b4 合并对局框架第二批`）。
## 7. CI 实跑观察（既有问题，未在本单修）

- 推送后手动触发 `build.yml`（workflow 只监听 master push / PR，故用 `workflow_dispatch`）：
  run [47632012687](https://github.com/YuMo-233/worldbox/actions/runs/47632012687)。
- 512 步骤两次都卡在 `SandboxLevels.rebuild`：日志停在
  `[worldbox] 拆沙盘：N 个区块按丢弃处理（不落盘）`，随后只有
  `C2ME Storage #NN ... stopped`，没有 `沙盘本局存档目录` / `沙盘已重建`；
  `old.close()` 一直不返回，21 分钟无新日志后手动取消。第一次卡在 `g88`，
  rerun 卡在 `g125:0 game_next_rebuilds_and_back_to_placing`。
- 对照：从 `YuMo-233/gametest-isolation`（eaef687）触发 run 47635635158，其 512 档 72 s
  通过，1024 档在同一个 g125 重建处同样卡死。两边 `sandbox` / `far` / `sim` 的代码
  `git diff` 为空，差异只有词表文档提交和本单改动，故该卡死是第二批
  `SandboxLevels.rebuild` 在 Linux CI 上的既有 C2ME 关层死锁，与本单取点/ workflow
  改动无关；本机 Windows 两档均不复现。
- 结论：`set -o pipefail` 只影响退出码传递，需等上述死锁单独处理后才能拿到全绿的
  CI run。管道语义本地以 `bash -c 'set -o pipefail; false | tee /dev/null'` 验证：
  退出码 1（改前为 0）。
