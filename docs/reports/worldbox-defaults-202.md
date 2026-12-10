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
- 云端 build + 512/1024 两档 game-test 见 PR 链接与 run。
