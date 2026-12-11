# 默认档「一上手就有戏」（工单 worldbox-defaults-202）

## 结论

一局默认档从「静」改成「有戏」：野外部落 0→3、上帝工具 false→true、全局速度 1×→4×。
只动默认值常量与钉住默认值的断言，没动规则范围、界面结构、协议 key、预设卡面。

## 改了什么

| 文件 | 改动 |
| --- | --- |
| `game/GameRules.java` | 三个默认值常量 + 类注释里的默认值口径 |
| `game/GameRulesTest.java` | 默认值断言：3 / true / 4；越界被拒后旧值不变（3 / 4） |
| `game/GameRulesUiFieldsTest.java` | 同上两条 |
| `gametest/GameFrameworkGameTest.java` | G86 改成先 set 5 再发越界；G90 显式 `wildAiPolities=0`，速度断 `== rules.globalSpeed()` |
| `gametest/GameFramework2GameTest.java` | G123 显式 `wildAiPolities=0`；新增 batch `g512` 默认档用例 |
| `gametest/GameSetupUiGameTest.java` | G292 显式 `wildAiPolities=0` |

## 测试钉子怎么改的

默认值一改，凡是「开局后数王国 / 数存活 / 读速度」的既有用例都会红。原则：

- **用例本来就要数固定局面**的，显式 `set` 出规则（G123 的 `wildAiPolities=0`、G90 的 `wildAiPolities=0`、G292 的 `wildAiPolities=0`），把「默认档」这个变量从测试里拿掉。
- **只断「没被暂停」**的（G90 速度），改成断 `== rules.globalSpeed()`，不断具体档位——档位本来就是这次要变的。
- **只断「被拒后不变」**的（G86），先 `set` 一个已知非默认值（5）再发越界值，不断默认 0。
- **新增 g512**（batch `g512`）：一条规则不改直接开一局，断言三个默认值都落到模拟层——开跑速度 4×、空局撒出 3 个野生王国，范围仍是 0~8。这是「默认档真的影响新开局」的云端证据。

## 没改的

`SetupService.go()` 的 `1×` 是 M 级「手动开局」命令自己的速度，不是 `GameRules` 默认档；
`Config.SIM_AI_POLITIES` 是沙盘开局配置，另一条线。都不在本次范围内。

## 证据

- `grep WILD_AI_POLITIES_DEFAULT|GOD_TOOLS_ENABLED_DEFAULT|GLOBAL_SPEED_DEFAULT src/main/java/com/yumo233/worldbox/game/GameRules.java` → `= 3;` `= true;` `= 4;`。
- 旧口径断言 / 文字零残留：全 `src` 与 `docs` 里搜不到任何把默认值钉在 0 / false / 1× 的断言或说明（`ProjectionMorph` 的「默认关」是正交开关，`PopulationCapTest` 的「speed 默认 0」是沙盘暂停档，都跟 `GameRules` 无关）。
- **PR [#87](https://github.com/YuMo-233/worldbox/pull/87)**，run [48614934482](https://github.com/YuMo-233/worldbox/actions/runs/48614934482)：
  - `build`（编译 + `:test` 单测）✅ 通过。
  - `game-test` sandbox.size=512：**106/106 通过**，0 FAIL。
  - `game-test` sandbox.size=1024：**106/106 通过**，0 FAIL。
  - 新用例 batch `g512`（`defaults_are_three_true_four`）两档都 `PASS`。

## 一个发现（未改，超出本工单范围）

`GameRules.godToolsEnabled()` 这个访问器在 `src/main` 里**没有任何调用点**，只有测试在读。
实际的上帝工具权限判走 `GodTools.allowed(op 等级)`。也就是说这个规则目前是「显示 / 存档项」，
不拦功能；改成默认 `true` 只影响界面与存档，不会放开任何功能。要它真的生效得让
`GodTools` / 指令层去读这条规则——那是另一件事，工单明确不许动玩法实现。
