# 快速进出城（`/worldbox travel`）

M3b 合并时留下的坑：棋盘边长最大 1024，玩家城到外缘动辄几百格，走过去太费劲，又没有跳城手段。
这一单只做「瞬移」：城与城之间、城与棋盘中心之间。城外传送门、载具不在范围内。

- 分支：`YuMo/travel-commands`（从 `master` 切出，`git merge master` = Already up to date）
- 提交：`9f322bd` 城间瞬移指令（代码与报告主体都在这个提交里；这一行提交号是随后补的）
- 本仓库无 remote，没有 push
- 新增文件
  - `src/main/java/com/yumo233/worldbox/sandbox/TravelTargets.java` — 纯逻辑（不 import 任何 Minecraft 类）
  - `src/main/java/com/yumo233/worldbox/command/SandboxTravelCommands.java` — 指令树
  - `src/main/java/com/yumo233/worldbox/gametest/TravelGameTest.java` — 5 个 GameTest
  - `src/test/java/com/yumo233/worldbox/sandbox/TravelTargetsTest.java` — 17 个单测
- 改一个文件：`src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java` 只加一行
  `.then(SandboxTravelCommands.node())`，挂在 `.then(SandboxUiCommands.node())` 后面；enter/leave/god/sim/pixel/build/god-tools/settle/order 那些段一个字没动。

## 指令面

| 指令 | 干什么 |
| --- | --- |
| `/worldbox travel city <id\|名字前缀>` | 传到该城正上方一列 |
| `/worldbox travel nearest` | 传到离玩家最近的城（排除脚下这座） |
| `/worldbox travel next` / `prev` | 按 id 顺序环状切下一座 / 上一座 |
| `/worldbox travel selected` | 传到 HUD 选中的那座 |
| `/worldbox travel board` | 回棋盘中心上空（和 `/worldbox enter` 落点一致，不重新进沙盘） |
| `/worldbox travel`（无参） | 列出全部城：`id 名字 等级 人口 距离` |

落点：列永远取 `(City.x, City.z)`；旁观者传 `列顶 + 30`（俯瞰），其余 `列顶 + 1`（站地），
再把 Y 夹进 `maxBuildHeight - 2`。传完 `setDeltaMovement(Vec3.ZERO)`、`fallDistance = 0`，
不切游戏模式、不动 `setNoGravity`、不存回程点（`leave` 已经存了）。不在沙盘维度时一律礼貌失败，
人不移动。

## 踩到的两个真问题

### 1. 没加载的区块会把人埋进地底

第一版直接用 `sandbox.getHeight(MOTION_BLOCKING_NO_LEAVES, x, z)` 算落点。512 档跑出来的样本是
`#9 → 312.5, 0.0, 8.5`：**Y = 0**。原因是这个维度 `min_y = 0`（`data/worldbox/dimension_type/sandbox.json`），
而 `getHeight` 只读「已经加载」的区块 —— 区块不在内存里时它直接返回本维度最低点，减一得 `-1`，+1 正好落在 `y=0`。
于是传到远处没加载的城 = 一头扎进地底。修法是在读高度图之前先把城那一列所在的区块同步要出来：

```java
sandbox.getChunk(city.x() >> 4, city.z() >> 4);
int topY = sandbox.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, city.x(), city.z()) - 1;
```

`board()` 也补了同样一行（中心区块一般已经在，纯属兜底）。修完同样的样本变成
`#9 → 312.5, 66.0, 8.5`。GameTest 现在除了比对 Y，还断言「落点下面不是空气」和
「城那列高度高于最低点 +32」，这类回归过不去了。

### 2. 用 `makeMockServerPlayerInLevel()` 造测试玩家会炸在别的模组手上

`GameTestHelper.makeMockServerPlayerInLevel()` 内部走 `PlayerList.placeNewPlayer`，会触发
`PlayerLoggedInEvent`；dev 环境里的 yumoai 借这个事件给玩家推自定义 payload，而伪造连接从没做过协议协商，
NeoForge 直接抛：

```
java.lang.UnsupportedOperationException: Payload yumoai:node_query may not be sent to the client!
    at net.neoforged.neoforge.network.registration.NetworkRegistry.checkPacket(NetworkRegistry.java:451)
    at com.yumo233.yumoai.server.YumoAiServerEvents.onPlayerLoggedIn(YumoAiServerEvents.java:69)
    at net.minecraft.server.players.PlayerList.placeNewPlayer(PlayerList.java:275)
    at net.minecraft.gametest.framework.GameTestHelper.makeMockServerPlayerInLevel(GameTestHelper.java:308)
```

测试还没开跑就挂了。改成自己造「脱离玩家列表」的 `ServerPlayer`：只挂一个内存连接、不进 `PlayerList`、
不发登录事件。travel 指令要的只是一个 `level` 对、拿得到 `connection` 的 `ServerPlayer`。

```java
ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
Connection connection = new Connection(PacketFlow.SERVERBOUND);
new EmbeddedChannel(connection);
new ServerGamePacketListenerImpl(server, connection, player, cookie);
```

顺带一个坑：Brigadier 的 `CommandDispatcher.execute(String, source)` **不剥开头的斜杠**
（`Commands.performPrefixedCommand` 是自己剥的），传 `"/worldbox travel city 1"` 会报
`Unknown or incomplete command ... at position 0`。

## 门禁

### `./gradlew test --rerun-tasks`

```
BUILD SUCCESSFUL
```

`build/test-results/test/TEST-com.yumo233.worldbox.sandbox.TravelTargetsTest.xml`：

```
tests="17" skipped="0" failures="0" errors="0"
```

### `./gradlew build`

```
> Task :jarJar NO-SOURCE
BUILD SUCCESSFUL
```

jarjar 0 条（`jarJar` 任务 NO-SOURCE，本模组没有 jar-in-jar 依赖）。

### `./gradlew runData` 两档

```
./gradlew runData -Dsandbox.size=512   → BUILD SUCCESSFUL in 14s
./gradlew runData -Dsandbox.size=1024  → BUILD SUCCESSFUL in 14s
```

两档都是 `All providers took: 0 ms`、`HashCache: ... written: 0`（数据生成没有新增/变更文件）。

### `./gradlew runGameTestServer` 512

```
[0512月2026 05:40:13.750] [Server thread/INFO] [worldbox-gametest/]: [worldbox-gametest] PASS travel_outside_sandbox_refused（主世界 -3.5,-60.0,5.5 没动）
[0512月2026 05:40:14.873] [Server thread/INFO] [worldbox-gametest/]: [worldbox-gametest] PASS travel_no_fall_damage（#2 悬空 y=105.0，速度 0，fallDistance 0）
[0512月2026 05:40:18.321] [Server thread/INFO] [worldbox-gametest/]: [worldbox-gametest] PASS travel_nearest_picks_closest（从 #1 到 #2）
[0512月2026 05:40:20.877] [Server thread/INFO] [worldbox-gametest/]: [worldbox-gametest] PASS travel_city_lands_in_city（#9 M5攻击城 → 312.5,66.0,8.5）
[0512月2026 05:40:22.462] [Server thread/INFO] [worldbox-gametest/]: [worldbox-gametest] PASS travel_next_cycles（9 座城，9 → 1 → 2）
[0512月2026 05:40:22.657] [Server thread/INFO] [minecraft/GameTestServer/]: All 26 required tests passed :)
```

### `./gradlew runGameTestServer` 1024

```
[0512月2026 05:41:03.251] [Server thread/INFO] [worldbox-gametest/]: [worldbox-gametest] PASS travel_outside_sandbox_refused（主世界 9.5,-60.0,-1.5 没动）
[0512月2026 05:41:04.924] [Server thread/INFO] [worldbox-gametest/]: [worldbox-gametest] PASS travel_nearest_picks_closest（从 #1 到 #2）
[0512月2026 05:41:05.416] [Server thread/INFO] [worldbox-gametest/]: [worldbox-gametest] PASS travel_no_fall_damage（#2 悬空 y=104.0，速度 0，fallDistance 0）
[0512月2026 05:41:14.000] [Server thread/INFO] [worldbox-gametest/]: [worldbox-gametest] PASS travel_city_lands_in_city（#9 M5攻击城 → 1008.5,72.0,1008.5）
[0512月2026 05:41:24.762] [Server thread/INFO] [worldbox-gametest/]: [worldbox-gametest] PASS travel_next_cycles（9 座城，9 → 1 → 2）
[0512月2026 05:41:25.278] [Server thread/INFO] [minecraft/GameTestServer/]: All 26 required tests passed :)
```

两档都是 26 个测试全绿（既有 21 个 + travel 5 个）。

### 五个 travel GameTest 各自验了什么

| 测试 | 断言 |
| --- | --- |
| `travel_city_lands_in_city` | 传到最后一座城：X/Z 正好是 `城.x()+0.5 / 城.z()+0.5`，Y = 列顶 +1；落点在 `CityPlots.platformRadius(tier)` 内；落点下面不是空气；高度不像「区块没加载」 |
| `travel_next_cycles` | 先传到最后一座（#9），`next` 回第一座（#1），再 `next` 到第二座（#2），每次都比对完整坐标 |
| `travel_nearest_picks_closest` | 站在 #1 中心执行 `nearest`，期望值由 `TravelTargets.nearest` 直接算（排除 #1），实际落到 #2 |
| `travel_outside_sandbox_refused` | 主世界玩家执行 `travel city`：返回 0、维度不变、坐标一毫米没动 |
| `travel_no_fall_damage` | 旁观者传 #2：Y = 列顶 +30（确实悬空），`deltaMovement` 长度 < 1e-9，`fallDistance == 0` |

## 落点坐标样本（日志原文）

512（棋盘 512×512，中心 256,256；城 #1 云起城 @256,256，城 #2 黄沙堡2 @356,256，城 #9 M5攻击城 @312,8）：

```
[worldbox] travel city 1 → #1 云起城 (256.5, 73.0, 256.5)
[worldbox] travel nearest → #2 黄沙堡2 (356.5, 76.0, 256.5)
[worldbox] travel city 2 → #2 黄沙堡2 (356.5, 105.0, 256.5)     ← 旁观者，列顶 75 再 +30
[worldbox] travel city 9 → #9 M5攻击城 (312.5, 66.0, 8.5)
[worldbox] travel next → #1 云起城 (256.5, 73.0, 256.5)
[worldbox] travel next → #2 黄沙堡2 (356.5, 76.0, 256.5)
```

1024（棋盘 1024×1024，中心 512,512；城 #2 黄沙堡2 @612,512，城 #9 M5攻击城 @1008,1008）：

```
[worldbox] travel city 1 → #1 云起城 (512.5, 75.0, 512.5)
[worldbox] travel nearest → #2 黄沙堡2 (612.5, 75.0, 512.5)
[worldbox] travel city 2 → #2 黄沙堡2 (612.5, 104.0, 512.5)     ← 旁观者
[worldbox] travel city 9 → #9 M5攻击城 (1008.5, 72.0, 1008.5)
[worldbox] travel next → #1 云起城 (512.5, 75.0, 512.5)
[worldbox] travel next → #2 黄沙堡2 (612.5, 75.0, 512.5)
```

X/Z 一律是 `城.x()+0.5 / 城.z()+0.5`（方块中心），Y 是那一列最高实体阻挡方块顶 +1（旁观者 +30）。
棋盘中心那一列在 512 档地形顶是 72（落 73），1024 档是 74（落 75），符合「站地」口径。

## 实机截图

**实机截图未做：visual 槽被占。** 这一轮只拿了 headless 槽跑 GameTest，没有开客户端窗口；
按工单要求也没有去读任何 png/jpg 回看。上面两档日志里的落点坐标样本代替截图佐证。