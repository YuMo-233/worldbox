# 升 yumoai 1.1.12（4 处引用改走 AuiPaths 公开出口）交付报告

## 顶部

> 范围：worldbox 依赖 `1.1.11` → `1.1.12`；CI 检出的 `YUMOAI_REF` 钉到 yumoai main head
> `0849239965a04660f55814a21ff84f3e8a8b72c3`；worldbox 对 yumoai 内部类 `ui.YumoAiUi` 的 4 处引用
> 改走公开出口 `com.yumo233.yumoai.api.AuiPaths`。
> 验收：`./gradlew build` + 两档 GameTest（512 / 1024），全部 GitHub Actions，本机没起任何 JVM。
> 分支 `yumoai-1.1.12-aui-paths`，HEAD `1c40b363`（前一版 `506afe20`，见「为什么 ref 不是 f2d5c95e」）。

## 结论

- 依赖坐标与 CI ref 都到位：坐标为 `com.yumo233:yumoai:1.1.12`，CI 检出的是 yumoai main head
  `08492399…`（PR #41 合并点），它含 api 包（PR #40）**和** HUD 空态修复（`6dc7fbb6`）。
- 4 处内部类引用已全部走 `AuiPaths.HUD_PATH`，源码里再无 `com.yumo233.yumoai.ui.YumoAiUi`。
  只换了路径常量的来源，`Document.get` 等周围代码一行没动。
- 运行时行为零变化：`1.1.12` 的 `YumoAiUi.HUD_PATH` 就是 `AuiPaths.HUD_PATH`（前者委派后者），
  本次是「改走公开出口」的清理，不是行为改动。
- 新增 `AuiArtifactPinTest` 两条断言，把「版本号对、制品内容不对」这种钉错 ref 的错挡在构建期。

## 改动清单

| 文件 | 改动 |
|---|---|
| `build.gradle:258` | `com.yumo233:yumoai:1.1.11` → `1.1.12` |
| `.github/workflows/build.yml:34` | `YUMOAI_REF: ba30f307…`（= 1.1.11）→ `0849239965a04660f55814a21ff84f3e8a8b72c3`；env 块注释重写，写清「1.1.12 这个坐标下先后有两个提交，ref 必须钉含 HUD 修复的那条」 |
| `client/ui/AuiHud.java` | `PROBE_ONLY_PATHS`（L409 附近）与 `rootIds()` 的 `case` 分支（L678 附近）：`com.yumo233.yumoai.ui.YumoAiUi.HUD_PATH` → `AuiPaths.HUD_PATH`，加 `import com.yumo233.yumoai.api.AuiPaths;` |
| `client/ui/EngineHintGuard.java` | 硬 import `ui.YumoAiUi` → `api.AuiPaths`；`Document.get(YumoAiUi.HUD_PATH)` → `Document.get(AuiPaths.HUD_PATH)` |
| `client/ui/GodPanel.java` | 同上（`llmPanelBox()` 里读聊天面板文档） |
| `src/test/java/…/client/ui/AuiArtifactPinTest.java`（新增） | ① `AuiPaths.HUD_PATH` == `yumoai/ai/chat-hud.html`；② 读 yumoai jar 里 `yumoai-ai/pages/chat.css`，断言存在 `body.hud-empty.form-persistent-micro .ya-hud-panel` 空态规则 |
| `docs/reports/yumoai-1112.md` | 本报告 |

`visual.yml` / `ci/visual/prep-yumoai.sh` 未改：ref 由脚本从 `build.yml` 读、版本由脚本从 `build.gradle` 抠，
两边不一致脚本自己会失败；命中测试路径的两个文件外不再有版本号。

## 为什么 YUMOAI_REF 不是 f2d5c95e

`1.1.12` 这个坐标下先后有两个提交，两者 `gradle.properties` 的 `mod_version` **都是 1.1.12**：

| commit | 时间（UTC） | 内容 | 含 HUD 空态修复 |
|---|---|---|---|
| `f2d5c95e` | 2026-12-11T23:16Z | Merge PR #40「加 api 包」 | 否 |
| `6dc7fbb6` | 2026-12-12T14:12Z | HUD 空态整块隐藏（`YumoAiUi#hudEmpty` + `chat.css` 9 行） | **是** |
| `08492399` | 2026-12-12T14:19Z | Merge PR #41（main head） | **是** |

只钉 `f2d5c95e` 的话坐标照样是 `1.1.12`、CI 照样绿，但打出去的整合包不含空态修复，
micro 形态下 176×22 的空黑框照旧——**版本号对、内容不对**，光看 `mod_version` 分不出来。
所以 ref 钉 main head `08492399`（main 的第一个提交，相对 `f2d5c95e` 领先两个提交），
并且用 `AuiArtifactPinTest` 把 `chat.css` 里那条规则钉进构建期：ref 再钉错到不含修复的提交，本仓立刻红。

判据选 CSS 而不是 Java：那条规则是「空态整块隐藏」唯一的行为特征
（`body.hud-empty.form-persistent-micro .ya-hud-panel { display: none; }`），
类名由 Java 侧按 `hudLines` 是否为空切换；读 jar 里的 CSS 比反编译/反射 Java 侧稳。

## 读数（原文）

run [49026658086](https://github.com/YuMo-233/worldbox/actions/runs/49026658086)，head `1c40b363`，Bash on ubuntu-latest，JDK 21。

### build（50s ~ 27s 级，全绿）

```
   YUMOAI_REF: 0849239965a04660f55814a21ff84f3e8a8b72c3
 build.gradle 要的 yumoai 版本：1.1.12
 > Task :testClasses
 > Task :test
 yumoai 制品：HUD 路径字面与空态 CSS > jar 里的 chat.css 带 HUD 空态规则（YUMOAI_REF 必须含 6dc7fbb6） PASSED
 yumoai 制品：HUD 路径字面与空态 CSS > AuiPaths.HUD_PATH 就是 yumoai/ai/chat-hud.html PASSED
 BUILD SUCCESSFUL in 27s
```

单元测试合计 `PASSED` 792 行、`FAILED` 0 行。

### game-test sandbox.size=512

```
 ===== sandbox.size=512 =====
 PASS 行数：78
 [Server thread/INFO] [minecraft/GameTestServer]: ========= 121 GAME TESTS COMPLETE IN 3.072 min ======================
 [Server thread/INFO] [minecraft/GameTestServer]: All 121 required tests passed :)
```

### game-test sandbox.size=1024

```
 ===== sandbox.size=1024 =====
 PASS 行数：78
 [Server thread/INFO] [minecraft/GameTestServer]: ========= 121 GAME TESTS COMPLETE IN 7.852 min ======================
 [Server thread/INFO] [minecraft/GameTestServer]: All 121 required tests passed :)
```

两档都是 121（master 现值），没有 FAIL 行。

## 未动

- `PhotoAim` 引用：`WorldInfo.java:6`、`WorldInfoSource.java:19`、`WorldInfoTest`、`WorldInfoTextTest`。
- core API 引用：`AdvisorClient` / `AdvisorTools` / `AdvisorToolSync` / `PlanConfirm`。
- `client/ui/Nameplate*`、`creatures-bodies.sh`、yumoai 仓库（含它的 `mod_version`）。
- 没开 PR（`workflow_dispatch` 直接跑本分支）。

## 指针

- 终版 run：<https://github.com/YuMo-233/worldbox/actions/runs/49026658086>；前一版（ref 钉错但构建绿）<https://github.com/YuMo-233/worldbox/actions/runs/49023894566>。
- yumoai 侧：PR #40 = api 包（`AuiPaths`），PR #41 = HUD 空态修复；`AuiPaths` 的三个常量在 `com.yumo233.yumoai.api.AuiPaths`。
- 钉法：`src/test/java/com/yumo233/worldbox/client/ui/AuiArtifactPinTest.java`（路径字面 + 空态 CSS）。
- `GATES.md` 已移出 git（commit `79a23018`「GATES.md 移出 git」），本仓不再有门禁清单，本条不追加门禁条目。
