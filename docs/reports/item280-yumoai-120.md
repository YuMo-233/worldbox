# Item 280 · worldbox 迁到 yumoai 1.2.0 新契约

## 结论

worldbox 侧完成 yumoai 1.2.0 的破坏性改名适配：依赖坐标升到 1.2.0、CI 检出的 yumoai 源码 ref 钉到
PR #43 合并点 `31a09dc`、11 个源文件里的 5 类旧类型全部换成 `com.yumo233.yumoai.api` 下的新名。
**逻辑一行未改**，只换 import 与类型名。

- PR：https://github.com/YuMo-233/worldbox/pull/133
- 分支：`YuMo-233/item280-yumoai-120`
- 提交：`a20e6fd6`（升级 yumoai）

## A. 依赖坐标（build.gradle）

```diff
@@ -255,7 +255,7 @@ def perfModsEnabled = !project.hasProperty('noPerfMods')
 dependencies {
     // yumoai：AI 对话核心模组（本地 Maven 坐标）。
     // 聊天面板 / HUD / llama-server 引擎管理 / 流式对话全部由它提供，worldbox 这边只做接入。
-    implementation "com.yumo233:yumoai:1.1.12"
+    implementation "com.yumo233:yumoai:1.2.0"
```

## B. CI 的 yumoai 源码 ref（.github/workflows/build.yml）

```diff
@@ -22,17 +22,17 @@ concurrency:
 env:
-  # worldbox 的 build.gradle 有 implementation "com.yumo233:yumoai:1.1.12"，靠 mavenLocal() 解析，
+  # worldbox 的 build.gradle 有 implementation "com.yumo233:yumoai:1.2.0"，靠 mavenLocal() 解析，
   # 仓库里没有这个制品、也没有公开 Maven 源，所以 CI 上必须先检出 yumoai 源码 publishToMavenLocal。
-  # ref 钉死 commit：钉的是 yumoai main 的 head 0849239965a04660f55814a21ff84f3e8a8b72c3
-  #   （PR #41 合并点，已含 6dc7fbb6「HUD 空态整块隐藏」），gradle.properties mod_version=1.1.12。
-  #   注意 1.1.12 这个坐标下先后有两个提交：更早的 f2d5c95e（PR #40 只加 api 包）没有 HUD 修复，
-  #   光看版本号分不出来，所以 ref 必须钉含 HUD 修复的这个。
+  # ref 钉死 commit：钉的是 yumoai main 的 head 31a09dc7340834706679cc9b142212dcae5782ab
+  #   （PR #43 合并点，对外契约改名到 api 包），gradle.properties mod_version=1.2.0。
+  #   升版时 ref 必须钉「发布该 mod_version 的那个提交」：release.yml 会断言源码 mod_version
+  #   等于 build.gradle 坐标，对不上直接红。
@@
-  YUMOAI_REF: 0849239965a04660f55814a21ff84f3e8a8b72c3
+  YUMOAI_REF: 31a09dc7340834706679cc9b142212dcae5782ab
```

`release.yml` 与 `ci/visual/scenario/worldbox/prep-yumoai.sh` 都从 `build.yml` 的 `YUMOAI_REF` 和
`build.gradle` 的坐标动态读，**不需要额外改**（单一事实源）。

## C. 类型改名

映射（包一律 `com.yumo233.yumoai.api`）：

| 旧 | 新 |
|---|---|
| `com.yumo233.yumoai.tool.AiTool` | `com.yumo233.yumoai.api.ApiTool` |
| `com.yumo233.yumoai.tool.ToolReply` | `com.yumo233.yumoai.api.ApiToolReply` |
| `com.yumo233.yumoai.tool.ToolObserver` | `com.yumo233.yumoai.api.ApiToolObserver` |
| `com.yumo233.yumoai.plan.AiPlan` | `com.yumo233.yumoai.api.ApiPlan` |
| `com.yumo233.yumoai.plan.PlanListener` | `com.yumo233.yumoai.api.ApiPlanListener` |

两条**故意不动**：

- `com.yumo233.yumoai.plan.PlanText` 1.2.0 里仍在原包，import 保持原样（改到 api 会编译失败）。
- `YumoAi.setPlanListener` / `setPlanConfirmHandler` / `setToolObserver` / `registerTool` / `unregisterTool(String)`
  的方法名与签名在 1.2.0 未变（`ApiPlanListener` 的 javadoc 里写 `setApiPlanListener` 是上游文档笔误）。

### 改动前的全量命中（11 个文件）

```
$ git grep -n 'com.yumo233.yumoai.tool\|com.yumo233.yumoai.plan' origin/master -- src/main/java src/test/java
origin/master:src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java:36:import com.yumo233.yumoai.tool.ToolObserver;
origin/master:src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java:267:    static void onPlanConfirmed(com.yumo233.yumoai.plan.AiPlan plan) {
origin/master:src/main/java/com/yumo233/worldbox/advisor/AdvisorToolSync.java:8:import com.yumo233.yumoai.tool.AiTool;
origin/master:src/main/java/com/yumo233/worldbox/advisor/AdvisorTools.java:8:import com.yumo233.yumoai.tool.AiTool;
origin/master:src/main/java/com/yumo233/worldbox/advisor/AdvisorTools.java:9:import com.yumo233.yumoai.tool.ToolReply;
origin/master:src/main/java/com/yumo233/worldbox/advisor/PlanConfirm.java:5:import com.yumo233.yumoai.plan.AiPlan;
origin/master:src/test/java/com/yumo233/worldbox/advisor/AdvisorToolSyncTest.java:23:import com.yumo233.yumoai.tool.AiTool;
origin/master:src/test/java/com/yumo233/worldbox/advisor/AdvisorToolsTest.java:14:import com.yumo233.yumoai.tool.AiTool;
origin/master:src/test/java/com/yumo233/worldbox/advisor/AdvisorToolsTest.java:15:import com.yumo233.yumoai.tool.ToolReply;
origin/master:src/test/java/com/yumo233/worldbox/advisor/PlanConfirmTest.java:10:import com.yumo233.yumoai.plan.AiPlan;
origin/master:src/test/java/com/yumo233/worldbox/advisor/PlanHumanTextTest.java:7:import com.yumo233.yumoai.plan.AiPlan;
origin/master:src/test/java/com/yumo233/worldbox/advisor/PlanHumanTextTest.java:8:import com.yumo233.yumoai.plan.PlanText;
origin/master:src/test/java/com/yumo233/worldbox/advisor/ToolRegistryTest.java:18:import com.yumo233.yumoai.tool.AiTool;
origin/master:src/test/java/com/yumo233/yumoai/ui/PlanCardBodyTest.java:6:import com.yumo233.yumoai.plan.AiPlan;
origin/master:src/test/java/com/yumo233/yumoai/ui/PlanCardChainTest.java:7:import com.yumo233.yumoai.plan.AiPlan;
```

去掉唯一的 `PlanText` 命中，剩 14 行、分布在 **4 个生产文件 + 7 个测试文件**：

```
src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java
src/main/java/com/yumo233/worldbox/advisor/AdvisorToolSync.java
src/main/java/com/yumo233/worldbox/advisor/AdvisorTools.java
src/main/java/com/yumo233/worldbox/advisor/PlanConfirm.java
src/test/java/com/yumo233/worldbox/advisor/AdvisorToolSyncTest.java
src/test/java/com/yumo233/worldbox/advisor/AdvisorToolsTest.java
src/test/java/com/yumo233/worldbox/advisor/PlanConfirmTest.java
src/test/java/com/yumo233/worldbox/advisor/PlanHumanTextTest.java
src/test/java/com/yumo233/worldbox/advisor/ToolRegistryTest.java
src/test/java/com/yumo233/yumoai/ui/PlanCardBodyTest.java
src/test/java/com/yumo233/yumoai/ui/PlanCardChainTest.java
```

另有 2 个文件只在 javadoc 里提到旧类型名（`AiActionService` 的 `{@code AiPlan}`、
`AiActionResultPayload` 的 `{@code ToolReply}`），一起改成新名，共 13 个 Java 文件。

（任务单里「5 生产 + 6 测试」是按 yumoai master 的调用面估的，实际以本仓库 grep 为准。）

### 改动后的复核

```
$ git grep -n 'com.yumo233.yumoai.api\|com.yumo233.yumoai.plan' HEAD -- src/main/java src/test/java | grep import
HEAD:src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java:36:import com.yumo233.yumoai.api.ApiToolObserver;
HEAD:src/main/java/com/yumo233/worldbox/advisor/AdvisorToolSync.java:8:import com.yumo233.yumoai.api.ApiTool;
HEAD:src/main/java/com/yumo233/worldbox/advisor/AdvisorTools.java:8:import com.yumo233.yumoai.api.ApiTool;
HEAD:src/main/java/com/yumo233/worldbox/advisor/AdvisorTools.java:9:import com.yumo233.yumoai.api.ApiToolReply;
HEAD:src/main/java/com/yumo233/worldbox/advisor/PlanConfirm.java:5:import com.yumo233.yumoai.api.ApiPlan;
HEAD:src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java:32:import com.yumo233.yumoai.api.AuiPaths;
HEAD:src/main/java/com/yumo233/worldbox/client/ui/EngineHintGuard.java:10:import com.yumo233.yumoai.api.AuiPaths;
HEAD:src/main/java/com/yumo233/worldbox/client/ui/GodPanel.java:30:import com.yumo233.yumoai.api.AuiPaths;
HEAD:src/test/java/com/yumo233/worldbox/advisor/AdvisorToolSyncTest.java:23:import com.yumo233.yumoai.api.ApiTool;
HEAD:src/test/java/com/yumo233/worldbox/advisor/AdvisorToolsTest.java:14:import com.yumo233.yumoai.api.ApiTool;
HEAD:src/test/java/com/yumo233/worldbox/advisor/AdvisorToolsTest.java:15:import com.yumo233.yumoai.api.ApiToolReply;
HEAD:src/test/java/com/yumo233/worldbox/advisor/PlanConfirmTest.java:10:import com.yumo233.yumoai.api.ApiPlan;
HEAD:src/test/java/com/yumo233/worldbox/advisor/PlanHumanTextTest.java:7:import com.yumo233.yumoai.api.ApiPlan;
HEAD:src/test/java/com/yumo233/worldbox/advisor/PlanHumanTextTest.java:8:import com.yumo233.yumoai.plan.PlanText;
HEAD:src/test/java/com/yumo233/worldbox/advisor/ToolRegistryTest.java:18:import com.yumo233.yumoai.api.ApiTool;
HEAD:src/test/java/com/yumo233/worldbox/client/ui/AuiArtifactPinTest.java:14:import com.yumo233.yumoai.api.AuiPaths;
HEAD:src/test/java/com/yumo233/yumoai/ui/PlanCardBodyTest.java:6:import com.yumo233.yumoai.api.ApiPlan;
HEAD:src/test/java/com/yumo233/yumoai/ui/PlanCardChainTest.java:7:import com.yumo233.yumoai.api.ApiPlan;
```

旧包名 / 旧类型名的残留查询（应为空）：

```
$ git grep -n 'com.yumo233.yumoai.tool\|com.yumo233.yumoai.plan.AiPlan\|AiTool\b\|AiPlan\b\|ToolReply\b\|ToolObserver\b' HEAD -- src/main/java src/test/java
(无输出，exit 1)
```

`PlanText` 与 `AuiPaths` 保持原位（1.2.0 未动），属预期命中。

## 验收（云端）

本机不起任何 JVM，全部走 GitHub Actions（run `49292285089`，head `a20e6fd`）。

### `gh pr checks 133`

```
build	pass	59s	https://github.com/YuMo-233/worldbox/actions/runs/49292285089/job/151662541345	
game-test	pass	15m8s	https://github.com/YuMo-233/worldbox/actions/runs/49292285089/job/151663196755	
```

### `gh run view 49292285089`

```
✓ YuMo-233/item280-yumoai-120 Build & GameTest YuMo-233/worldbox#133 · 49292285089
Triggered via pull_request about 20 minutes ago

JOBS
✓ build in 59s (ID 151662541345)
✓ game-test in 15m8s (ID 151663196755)
```

### 两个 job 的逐步结论（`gh api repos/YuMo-233/worldbox/actions/jobs/<id>`）

```
build success 2026-12-14T13:01:57Z -> 2026-12-14T13:02:56Z
  - 检出 yumoai 源码: success
  - 构建 yumoai 并发布到本地 Maven 仓库: success
  - 确认 yumoai 制品就位: success
  - Build with Gradle: success

game-test success 2026-12-14T13:02:58Z -> 2026-12-14T13:18:06Z
  - 检出 yumoai 源码: success
  - 构建 yumoai 并发布到本地 Maven 仓库: success
  - 确认 yumoai 制品就位: success
  - GameTest sandbox.size=512: success
  - GameTest 结果 512: success
  - GameTest sandbox.size=1024: success
  - GameTest 结果 1024: success
```

两条验收命令都由 `build.yml` 写死：`Build with Gradle` 跑 `./gradlew build --console=plain`，
`GameTest sandbox.size=512` 跑 `./gradlew runGameTestServer -Dsandbox.size=512 --console=plain`
（同一 job 随后还跑了 1024 的一轮，两条都 success）。

## 未做的事

- 没有跑 `visual.yml`：本次只换类型名与依赖坐标，不涉及画面。
- 没有动 `release.yml` / `prep-yumoai.sh`：它们动态读取版本与 ref。
