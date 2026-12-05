# GameTest 上 GitHub Actions（REPORT-ci-game）

> 分支：直接在 `YuMo-233/ci-worldbox` 改，push 到 `master`（远程 `https://github.com/YuMo-233/worldbox.git`）
> 日期：2026-12-05
> 环境：GitHub Actions `ubuntu-latest` + Temurin JDK 21 + Gradle 9.2.1
> Minecraft 1.21.1 / NeoForge 21.1.268 / ModDevGradle 2.0.149
> 改动文件：`.github/workflows/build.yml`（唯一一个）；`run/config/worldbox-common.toml` **没动**
> （那个目录整个在 `.gitignore` 里，runner 上根本不存在），`build.gradle` / `src/main/java` / `GATES.md` 一行没碰。

## 一句话

`./gradlew build` 之外，云端现在按 **512 与 1024 两种沙盘尺寸各跑一遍 27 条 GameTest**，两种尺寸都是
**27/27 全过**；整个 workflow 首次 6 分钟、第二次 4 分钟（setup-gradle 缓存生效，省 2 分钟）。
本机从此不用再为一次 `runGameTestServer` 掏 1.5 GB 内存。

## 跑出来什么

| 运行 | 触发 | 结论 | 总时长 | build job | game-test job |
|---|---|---|---|---|---|
| [47455518406](https://github.com/YuMo-233/worldbox/actions/runs/47455518406) | 改 CI 之前的 master | ❌ | 20s | ❌ 第一步就死 | 跳过 |
| [47457352076](https://github.com/YuMo-233/worldbox/actions/runs/47457352076) | 改 CI 之前的 master | ❌ | 22s | ❌ 第一步就死 | 跳过 |
| [47457955348](https://github.com/YuMo-233/worldbox/actions/runs/47457955348) | 本单第 1 版 | ❌ | 35s | ❌ yumoai 目录名踩坑 | 跳过 |
| [47458192036](https://github.com/YuMo-233/worldbox/actions/runs/47458192036) | 本单第 2 版（**首次绿**，冷缓存） | ✅ | **6 分钟**（362s） | 170s | 187s |
| [47459047024](https://github.com/YuMo-233/worldbox/actions/runs/47459047024) | 手动 dispatch（**第二次**，热缓存） | ✅ | **4 分钟**（235s） | 57s | 172s |
| [47459816154](https://github.com/YuMo-233/worldbox/actions/runs/47459816154) | 本单第 3 版（加报告，第三次） | ✅ | **4 分钟**（225s，3m45s） | 70s | 149s |

workflow 自第 3 版起没再改动，之后每次 push 的复跑都是同一份 YAML，均绿。

顺手修掉一个早就有的事：**改之前 master 那两条 run 是红的**，不是绿的。
`git ls-files -s gradlew` = `100644`（Windows 上提交的，没有执行位），Linux runner 上直接
`/home/runner/work/_temp/...sh: line 1: ./gradlew: Permission denied`，exit 126。

## 每个 step 的耗时（秒）

首次绿（47458192036，冷缓存）：

| job | step | 耗时 |
|---|---|---|
| build | Set up job | 2 |
| build | Checkout worldbox | 1 |
| build | Setup JDK 21 / Setup Gradle | 0 / 6 |
| build | 修 gradlew 执行位 + 删 `org.gradle.java.home` | 0 / 0 |
| build | 检出 yumoai 源码 | 0 |
| build | **构建 yumoai 并发布到 mavenLocal** | **110** |
| build | 确认 yumoai 制品就位 | 0 |
| build | **`./gradlew build`** | **24** |
| build | Post Setup Gradle（存缓存） | 23 |
| build | **job 合计** | **170** |
| game-test | Set up job + Checkout + JDK + Gradle | 2 / 1 / 1 / 5 |
| game-test | 修执行位 + 删 java.home + 检出 yumoai | 0 / 0 / 1 |
| game-test | 构建 yumoai 并发布到 mavenLocal | 15 |
| game-test | **GameTest sandbox.size=512** | **60** |
| game-test | GameTest 结果 512（grep 摘要） | 0 |
| game-test | **GameTest sandbox.size=1024** | **79** |
| game-test | GameTest 结果 1024 | 0 |
| game-test | Post Setup Gradle（存缓存） | 19 |
| game-test | **job 合计** | **187** |

第二次（47459047024，热缓存）：

| job | step | 耗时 |
|---|---|---|
| build | Setup Gradle（读缓存） | 7 |
| build | **构建 yumoai 并发布到 mavenLocal** | **20**（110 → 20） |
| build | **`./gradlew build`** | **6**（24 → 6） |
| build | Post Setup Gradle | 13 |
| build | **job 合计** | **57**（170 → 57） |
| game-test | Setup Gradle | 7 |
| game-test | **GameTest sandbox.size=512** | **48**（60 → 48） |
| game-test | **GameTest sandbox.size=1024** | **80** |
| game-test | Post Setup Gradle | 18 |
| game-test | **job 合计** | **172**（187 → 172） |

**缓存效果**：总时长 362s → 235s，省 **127 秒（约 35%，2 分钟）**。
省的地方全在「编译类」step：yumoai 发布 110s→20s、worldbox `build` 24s→6s（`org.gradle.caching=true`，
Gradle 构建缓存把 compile/processResources/jar 直接 FROM-CACHE）。
GameTest 本身省不了：它就是真的要跑 27×2 遍用例，占了 game-test job 的 3/4（127s / 172s）。

## 两种沙盘尺寸的 GameTest 结果

`runGameTestServer` 的退出码本身就是判据（有 fail 就非 0，step 直接红），日志里的权威收尾行是
`========= N GAME TESTS COMPLETE IN ... =========` + `All N required tests passed :)`。

| 沙盘尺寸 | 用例数 | 通过 | 游戏内耗时 | 首次绿·step 耗时 | 第二次·step 耗时 |
|---|---|---|---|---|---|
| `-Dsandbox.size=512` | 27 | **27** | 25.86 s（第二次 26.61 s） | 60s | 48s |
| `-Dsandbox.size=1024` | 27 | **27** | 1.006 min（第二次 1.039 min） | 79s | 80s |

27 条的分布（`@GameTest` 注解计数）：CityBuild 7、FarMesh 4、M5 5、Sandbox 4、SimSync 1、Travel 5、VoxelBaseColor 1。
其中 `VoxelBaseColorGameTest` 不打 `[worldbox-gametest] PASS` 那行日志，所以 grep `] PASS ` 只能数到 26 条
（7+4+5+4+1+5+0），**不代表有一条没过**——框架收尾行始终是 `All 27 required tests passed :)`。
判据按框架收尾行走，不按 mod 自己的 PASS 行数走。

1024 的用例耗时是 512 的 2.4 倍（60s vs 26s）：1024×1024 = 4096 区块，地形生成 + 体素采样量是 512 的 4 倍。

## Linux 无窗口跑 GameTestServer，实际踩到的和怎么解的

1. **`./gradlew: Permission denied`（exit 126）** —— 仓库里 `gradlew` 是 `100644`（Windows 提交，无执行位）。
   加一步 `chmod +x gradlew`，不动仓库里的文件模式。这就是改之前 master 两条 run 红色的原因。
2. **`Java home supplied is invalid`** —— `gradle.properties` 里写死了 `org.gradle.java.home=C:/Program Files/Java/jdk-21.0.11`。
   加一步 `sed -i '/^org\.gradle\.java\.home=/d' gradle.properties`，用 setup-java 给的 JDK 21。
3. **依赖 `com.yumo233:yumoai:1.0.2` 在公开源里根本没有** —— `build.gradle` 靠 `mavenLocal()` 解析它，
   仓库里没有 jar、没有 `repo/` 目录、不上 GitHub Packages。做法：`actions/checkout` 检出 yumoai 源码到
   `yumoai-src/`，`./gradlew publishToMavenLocal` 现造一个 1.0.2 到 runner 的 `~/.m2`。
   `ref` **钉死** `311d074d7c5aa3d4c4dc7985089f592fd448081f`（该 commit 的 `mod_version` 就是 1.0.2）；
   yumoai 将来升版本时，`build.gradle` 的依赖坐标和 workflow 里的 `YUMOAI_REF` 要一起改。
   两个 job 各自现造一份（不传 artifact、不加 m2 缓存），第二次 job 靠 setup-gradle 的缓存只要 15s。
4. **检出目录名不能以 `.` 开头** —— 第一版用 `.yumoai`，Gradle 拿目录名当 `rootProject.name`，直接拒：
   `The project name '.yumoai' must not start or end with a '.'.` 改成 `yumoai-src/`。
5. **沙盘尺寸不用改配置文件** —— `build.gradle` 的 `runs.configureEach` 早就留了钩子：
   `providers.systemProperty('sandbox.size')` 接到值就 `systemProperty 'sandbox.size', ...`，
   MDG 把它写进 `build/moddev/gameTestServerRunVmArgs.txt`（实测里面有 `-Dsandbox.size=512`），
   游戏侧 `SandboxChunkManager.readConfiguredSize()` 优先读这个系统属性、否则读 `Config.SANDBOX_SIZE`（默认 1024）。
   所以 `./gradlew runGameTestServer -Dsandbox.size=N` 就够了，`run/config/worldbox-common.toml` 全程没动。
   也验证过 configuration cache 不会串味：连着跑 512 再跑 1024，argfile 里的值每次都跟着变。
6. **堆**：`runs` 块只转发 `sandbox.size` 这一条系统属性，没有留给 `-Xmx` 的口子，而 `build.gradle` 不许改。
   解法是在 GameTest 那两个 step 上给 `_JAVA_OPTIONS=-Xmx4g` —— Gradle 的 `JavaExec` 是 fork 新 JVM 跑游戏，
   新 JVM 自己认这个环境变量，跟 Gradle 怎么拼命令行无关。1024 沙盘实测 4 GB 富余（本机默认堆也就 3.9 GB 跑得动）。
7. **不需要 xvfb、不需要 `--nogui`、不用关 watchdog**：`gameTestServer` 这个 run type 本来就是无头服务端，
   没有 AWT/GL 依赖（本仓库的 GameTest 全跑服务端逻辑，客户端 UI 由 `src/test` 的 JUnit 覆盖）。
   `--no-daemon` 也**没开**：两个 GameTest step 连着跑，daemon 复用比每次重启快；setup-gradle 会在 job 结束时收拾掉。
8. **`run/` 目录**（含 `run/config/worldbox-common.toml`、`run/logs/latest.log`）整个在 `.gitignore` 里，
   runner 上不存在，首次跑时自动生成。所以「跑完把 `sandbox.size` 改回 1024」这条自然满足：
   **没有任何配置文件改动需要改回**。

## workflow 结构

`.github/workflows/build.yml`（文件名沿用，内容扩成两个 job）：

- 触发：`push` 到 `master`、`pull_request`、`workflow_dispatch`；`concurrency` 同分支新 push 取消旧 run。
- `build` job：checkout → JDK 21 → setup-gradle@v4 → `chmod +x gradlew` → 删 `java.home` →
  检出 yumoai@钉死的 commit → `publishToMavenLocal` → `./gradlew build`。
- `game-test` job（`needs: build`）：同样的前置 → `-Dsandbox.size=512` 跑一次 →
  `-Dsandbox.size=1024` 跑一次 → 每步之后 grep 出 `N GAME TESTS COMPLETE` / `All N required tests passed`。
  任一条红，job 红、整个 workflow 红。

## 没做的 / 可选的下一步

- **没有给 `~/.gradle/caches/neoformruntime` 单独加 cache**（本地这份 1.2 GB）。冷启动那 110s 主要花在 MDG
  现造 MC 工件上，加这个 cache 能再省 1 分钟左右，但 1.2 GB 的缓存会挤占仓库 10 GB 的缓存额度，先不加。
- **actions 版本还是 v4**：`actions/checkout`、`actions/setup-java`、`gradle/actions/setup-gradle` 都有更新的大版本
  （v7 / v6 / v6），现在 v4 只是 Node 20 弃用警告，不影响结果。要升另开单子，一次升齐。
- yumoai 制品在两个 job 里各造一份。要再省，可以加一个 `deps` job 造好传 artifact，但那要多一个 job，
  且第二次 job 现在靠缓存只要 15s，收益不大。