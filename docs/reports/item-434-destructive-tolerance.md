# Item 434 交付报告：TNT 破坏性操作容错（镶边护栏 / 外泄清扫 / 爆炸入账）

工单：Item 434。分支 `fix/item434-destructive-tolerance`，PR [#269](https://github.com/YuMo-233/worldbox/pull/269)，提交 `e30cf392`（含合并 origin/master）。
云端实测 run **50449904978**：build、game-test 512、game-test 1024 三个 job 全 `success`。

## 一句话结论

TNT 在棋盘边界任意乱炸不再炸穿镶边、不再把岩浆/水漏出棋盘；爆炸改的方块全部走 CityBuilder 账本对账；巨量爆破有每 tick 上限保护，不拖垮服务器 tick；以上均由云端 GameTest（512/1024 双板）断言覆盖。

## 改了什么

- `sandbox/SandboxChunkManager.java`（+176）：棋盘镶边列拦截与恢复——`onServerTick` 周期走 `repairBorderStep` / `repairBorderColumn`（每 tick 16 列），被爆炸掀开的镶边列补回；方块破坏/装载路径同样挂钩，漏网即修。
- `sandbox/SandboxHygiene.java`（+118）：棋盘外流体泄漏周期清扫——每 tick 最多 256 次、每 tick 64 列，只扫棋盘外，不动棋盘内。
- `build/CityBuilder.java`（+68）与 `WorldBoxMod.java`：爆炸改方块入账——爆炸产生的方块变更经账本（ledger）对账，棋盘状态与 CityBuilder 存活集保持一致，不再出现状态与实盘脱节。
- `gametest/Item434DestructiveGameTest.java`（新，581 行）：云端 GameTest 断言——镶边护栏、外泄清扫、爆炸入账、过载保护，另含岩浆 TNT、棋盘外爆破等场景；仅用公开 API，512/1024 参数化。

## 云端实测读数（run 50449904978，head `e30cf392`）

- `build:success`
- `game-test (sandbox=512):success`——含全部 Item 434 用例，512 回归已消（此前一次 cleanup 提交误清静态态导致 2 个用例红，已 revert，见下）
- `game-test (sandbox=1024):success`——Item 434 用例全绿；既有 `cityplateentersheightmapasgroundnotroof` 红随合并 master（#278，修跨用例雕塑覆盖污染）一并转绿

## 过程记录

- 早期一版 cleanup 在用例 teardown 里清 `CityPlateOverlay`/`SandboxHeightmapSender` 静态态，带入 512 两处新红（`m5_sculpt_raise_and_undo`、`city_build_total_matches_status_ledger`），已整体 revert（`5943cd67`），Item 434 用例自身不依赖该清理。
- 合并 origin/master（含 #278）后双板全绿，1024 既有红不再复现。
- PR #269 保持 OPEN，未合并——按约定由主会话合并。

## 范围边界

Item 434 产品改动（`SandboxChunkManager` / `SandboxHygiene` / `CityBuilder` 账本）与测试均只服务本单；未触碰 435 模拟语义、432/433 崩溃恢复等相邻缺陷（其盘点见 `item430-robustness-audit.md`）。