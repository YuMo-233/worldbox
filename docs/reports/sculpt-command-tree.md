# Item 179：sculpt 命令树 lower / flatten 解析不到

- 分支：`YuMo/sculpt-command-tree`（base `master`）
- 范围：只修命令树解析；`SculptService` 的列处理逻辑、`RADIUS_MAX` / `AMOUNT_MAX` 均未动。

## 一、现象

`/worldbox sculpt lower ...`、`/worldbox sculpt flatten ...`、`/worldbox sculpt at <x> <z> lower|flatten ...`
一律报 `Incorrect argument for command`，只有 `raise` 能解析。

## 二、根因

`SandboxGodCommands.modeBranches(boolean at)` 返回 `raise` 字面量，再把 lower / flatten `then` 到它下面：

```java
LiteralArgumentBuilder root = modeBranch(at, SculptPlan.Mode.RAISE);
root.then(modeBranch(at, SculptPlan.Mode.LOWER));
root.then(modeBranch(at, SculptPlan.Mode.FLATTEN));
return root;
```

`node()` 又把这个返回值挂到 `sculpt` 与 `at <x> <z>` 的 z 参数节点下，于是 lower / flatten 实际成了
raise 的子命令。Brigadier 的 `then` 是往 receiver 上挂子节点，返回的也是 receiver，不是新根。

## 三、改法

- `SandboxGodCommands` 内新增包私有嵌套类 `Tree`，**纯 Brigadier、零 `net.minecraft` 引用**：
  `Tree.build(undo, plain, at)` 用 `parent.then(modeBranch(...))` 把三个模式**并列**挂到 `sculpt`
  与 `at <x> <z>` 的 z 节点上。
- `node()` 只把三个真实执行器（undo / 无坐标 / at 坐标）传进去，线上与单测走的是同一段构建代码，
  不存在“测试一套、线上另一套”。
- 执行器参数化为 `Command<S>`：生产侧 `S = CommandSourceStack`，单测 `S = Object`。
- 类注释里的两条语法本来就是并列式，修复后与实现一致，未改。

## 四、旧语法去留

`sculpt at <x> <z> raise lower ...` **废弃**：新树里 raise 后必须跟整数 radius，lower / flatten 不再是
raise 的子节点，链式写法会报语法错。仓库无依赖：

```text
$ git grep -nE "raise lower|raise flatten|lower raise|flatten raise" -- ci tools src docs ':!docs/reports/sculpt-command-tree.md'
(0 命中)
$ git grep -nE "sculpt at .*(raise|lower|flatten) (lower|flatten)" -- ci tools src docs ':!docs/reports/sculpt-command-tree.md'
(0 命中)
```

结论：只保留并列语法。

## 五、单测

`src/test/java/com/yumo233/worldbox/god/SandboxGodCommandsTreeTest.java`，共 6 条：

1. `parsesAllSixEntrances`：`sculpt raise|lower|flatten 4 8` 与 `sculpt at 10 10 raise|lower|flatten 4 8`
   六个入口 `execute` 均不抛异常。
2. `rejectsUnknownMode`：`sculpt bogus 4 8`、`sculpt at 1 2 bogus 4 8` 抛 `CommandSyntaxException`。
3. `modesAreSiblingsUnderSculpt`：`sculpt` 的 children 含 `undo / at / raise / lower / flatten`，
   且 lower / flatten 是**直接**子节点。
4. `modesAreSiblingsUnderAt`：`at <x> <z>` 之后节点的 children 含 `raise / lower / flatten`。
5. `raiseHasNoModeChildren`：`raise` 的 children 不含 lower / flatten（本次 bug 的直接钉点）。
6. `atRaiseHasNoModeChildren`：`at` 下的 `raise` 同样不含 lower / flatten。

注意：`CommandDispatcher.parse` 永远不抛（Brigadier 源码注释写明 “Parsing a command can never fail”），
负例必须走 `execute` 或自己检查 `ParseResults`；单测统一用 `execute`，六个正例的执行器返回 0。

## 六、测试依赖

单测源集的 classpath 里既没有 Brigadier 也没有 Minecraft（主代码里的 Brigadier 由 Minecraft 提供）。
按 `build.gradle` 既有的“只给测试加一份”惯例加了一行：

```groovy
testImplementation 'com.mojang:brigadier:1.3.10'
```

未加仓库、未动其他配置；版本与 Minecraft 1.21.1 自带的 Brigadier 对齐。`Tree` 不引用 net.minecraft，
所以单测不需要 Minecraft 类。协调者批准的 G4 白名单已包含 `build.gradle`。

## 七、门禁

- **G1** `./gradlew build --console=plain` → `EXIT=0`，`BUILD SUCCESSFUL in 22s`。
- **G2** `./gradlew test --rerun-tasks` → `EXIT=0`，`BUILD SUCCESSFUL in 30s`；
  结果 **82 个 XML / 556 tests / 0 failures / 0 errors / 0 skipped**。
  动手前基线：81 个 XML / 550 tests / 0 failures / 0 errors / 0 skipped（新增 1 个测试类、6 条用例）。
- **G3** `./gradlew test --tests 'com.yumo233.worldbox.god.SandboxGodCommandsTreeTest'`：6 条全部 PASSED。
- **G4** `git diff --stat origin/master...HEAD`：

```text
 build.gradle                                       |   1 +
 docs/reports/sculpt-command-tree.md                | 100 ++++++++++++++++++++
 .../yumo233/worldbox/god/SandboxGodCommands.java   |  76 +++++++++++----
 .../worldbox/god/SandboxGodCommandsTreeTest.java   | 104 +++++++++++++++++++++
 4 files changed, 263 insertions(+), 18 deletions(-)
```

白名单四项：`build.gradle`、`SandboxGodCommands.java`、`SandboxGodCommandsTreeTest.java`、
`docs/reports/sculpt-command-tree.md`。

## 八、未做

- 未起 MC 客户端，未做真机运行时验证；命令树的解析与结构由单测覆盖，真实执行器只做了接线。
- 未改 `gui/`、`ci/`、`tools/` 下任何文件，未碰 item 167 的 `YuMo/sandbox-pixel-bands` 分支与 Pixel-bands 工作区。
