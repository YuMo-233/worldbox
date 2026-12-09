# 外交面板默认键 L → B（item 174）

- 日期：2026-12-09
- 分支：`YuMo-233/diplomacy-key-b`（起点 `origin/master` = `9b25738`）
- 工单：`specs/worldbox-diplomacy-key-b.md`
- 范围：只改默认键 + 一条单测。**不做老存档迁移**（主人 2026-12-09 明确否掉）：不读/改 `options.txt`、不加标记文件、不动 `Config.java`。

## 1. 结论

原版进度界面占着 L（键名 `key.key.advancements`），我们的外交面板原先也把 L 当默认键，
两处撞键时按 L 开出来的是成就界面，外交面板根本不开。默认键改成 **B** 即可，无需其它配套改动：

- 键位名走语言键 `worldbox.key.diplomacy`，语言文件里提示文案是 `按 %s 打开外交面板 · Esc 关闭`，
  `%s` 由 `DiplomacyKeys.openDiplomacy.getTranslatedKeyMessage()` 填，本来就不写死键名，一处不用改；
- 面板内提示同样走 `getTranslatedKeyMessage()`（`client/ui/DiplomacyScreen.java:488-495`）。

## 2. 改了什么

`src/main/java/com/yumo233/worldbox/client/DiplomacyKeys.java`：

- 默认键 `GLFW.GLFW_KEY_L` → `GLFW.GLFW_KEY_B`，并提成常量 `public static final int DEFAULT_KEY`，
  由 `onRegisterKeyMappings` 用这个常量构造 `KeyMapping`；
- javadoc 补一句为什么不能取 L。

新增 `src/test/java/com/yumo233/worldbox/client/DiplomacyKeyTest.java`：单测源集看不到 lwjgl /
`net.minecraft`，所以用 GLFW 键码数值钉住默认键（B = 66、L = 76），并扫一遍生产源码确认
`KeyMapping` 真的用 `GLFW.GLFW_KEY_B` 构造，而不是一个碰巧相等的字面量。

**不做的事**：不读 `options.txt`、不写标记、不改 `Config.java`。已有存档里存着旧键的，
那是玩家自己那份键位配置，玩家在「选项 → 控制 → 按键绑定」里改一下（或点重置键位）即可，不归模组替玩家改。

## 3. 门禁读数（原文）

### G365 `./gradlew build --console=plain` exit 0

最终提交上跑（最终提交 = `5c47113`）：

```
EXIT=0
BUILD SUCCESSFUL in 4s
```

上面这一轮是增量构建（上一轮已全量跑过同一份代码，只多了 javadoc 改动），故补一轮全量：

```
$ ./gradlew build --rerun-tasks --console=plain
EXIT=0
BUILD SUCCESSFUL in 30s
```

### G366 `./gradlew test --rerun-tasks --console=plain` exit 0

```
EXIT=0
BUILD SUCCESSFUL in 31s
6 actionable tasks: 6 executed
```

聚合 `build/test-results/test/*.xml`：

```
files=79 tests=534 failures=0 errors=0 skipped=0
```

### G367 新增单测 `DiplomacyKeyTest`

```
DiplomacyKeyTest > keyMappingIsBuiltFromGlfwKeyB() PASSED
DiplomacyKeyTest > defaultKeyIsNotL() PASSED
DiplomacyKeyTest > defaultKeyIsB() PASSED
```

三条断言：① `DEFAULT_KEY` 等于 `GLFW_KEY_B`（66）；② `DEFAULT_KEY` 不等于 `GLFW_KEY_L`（76）；
③ 生产源码里 KeyMapping 用 `GLFW.GLFW_KEY_B` 构造且不再出现 `GLFW_KEY_L`。

### G368 grep 证据

```
$ git grep -n "GLFW_KEY_L" src/main
exit=1        # 无输出，零命中
```

```
$ git diff --stat origin/master...HEAD
 .../com/yumo233/worldbox/client/DiplomacyKeys.java | 14 +++++-
 .../yumo233/worldbox/client/DiplomacyKeyTest.java  | 56 ++++++++++++++++++++++
 2 files changed, 68 insertions(+), 2 deletions(-)
```

```
$ git grep -rn "按 L\|L 键" src docs
src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java:46: *   <li>按 LOD 决定细层格宽，格宽或细层窗口大改时整盘重建；</li>
src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java:186:    /** 每帧渲染前调：收新图、上传待上传的几何、按 LOD 决定要不要重建、按区块更新剔除。 */
src/main/java/com/yumo233/worldbox/far/FarTerrainMap.java:195:     * 按 LOD 与相机位置建整张网格。
src/main/java/com/yumo233/worldbox/far/VoxelSurface.java:6: * 体素远景的采样面：把 {@link SandboxHeightmap} 按 LOD 折成格，回答「这块地多高、什么基色」。
src/main/java/com/yumo233/worldbox/far/VoxelSurface.java:48:     * 按 LOD 与相机位置建采样面。细层窗口对齐到 {@link VoxelLod#WINDOW_ALIGN} 的倍数（是粗层 8 的整数倍，
src/main/java/com/yumo233/worldbox/far/VoxelTerrainMap.java:103:     /** 按 LOD 和相机位置建整盘几何。 */
exit=0
```

这 6 条**全是「按 LOD」**（体素远景的细节层级，LOD = level of detail），跟键位无关；没有一条在教人按 L。
为排除字面匹配的歧义，补两条精确模式，都是零命中：

```
$ git grep -rn "按 L[^O]" src docs      # 「按 L」但排除「按 LOD」
exit=1        # 无输出

$ git grep -rn "L 键\|L键" src docs
exit=1        # 无输出
```

顺带核对过：语言文件 `en_us.json:112` / `zh_cn.json:112` 的提示都是 `%s`，不写死键名；
全仓搜「外交面板 + L」只剩无关命中（`renown` 排序、`LOGGER` 变量名）。

## 4. 已知残留（不属本次范围，未改）

`docs/reports/item123-diplomacy-panel.md:26` 有一句历史记录「（默认 **L**，键名走 `worldbox.key.diplomacy`）」，
那是当时那条 PR 的记载，不是当前教学文案；本条不命中 G368 的 grep 模式，故不动历史报告。
