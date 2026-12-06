# 云端拍图 spike：GitHub Actions + Xvfb + Mesa llvmpipe

**性质**：可行性 spike（工单：视觉槽扩容）。不是最终实现。
**分支/入口**：`YuMo-233/visual-spike`，PR #9，workflow `.github/workflows/visual-spike.yml`（手动触发）。
**日期**：2026-12-07。

## 一句话结论

**一级过，二级不过。** 云端（ubuntu-latest + Xvfb + llvmpipe）能把开发客户端拉起来、能拍出 854×480 的非全黑图、
耗时可控（热轮 ~4 分钟、冷轮 ~6 分钟），**「拍图」这件事可以搬上云**；
但同一套 G167 像素门禁在云端红绿与本机不一致——透视机位（G168 原机位，约 278 格）在 llvmpipe 下
名牌**一个像素都不画**（本机画 2 块、判 PASS），正交机位能画出 5 块但少一块、其中一块文字区为 0（本机 6 块、判 PASS）。
所以：**云端适合做「拍图 + 粗粒度非黑/尺寸校验 + 人眼观感」，暂时不能替代本机跑像素级门禁。**

## 怎么跑

```bash
gh workflow run visual-spike.yml --ref <分支>            # 拍图 + 一级统计（二级默认开）
gh workflow run visual-spike.yml --ref <分支> -f pixel_gate=false   # 只跑一级
```

> 注意：`workflow_dispatch` 要求工作流文件已经存在于**默认分支**（master）上，否则
> `gh workflow run` 直接 404「not found on the default branch」。spike 开发期为了能跑，
> workflow 里临时挂过一条 `push: branches: ['YuMo-233/visual-spike']`（只挂本分支），
> 进 PR 前已删掉——所以**下面所有实测数据来自 push 触发的 run**，
> 触发方式不影响 job 内容（`push` 与 `workflow_dispatch` 跑的是同一个 job）。

产物：artifact `visual-spike-run<N>`，含 PNG、客户端日志、PNG 统计、G167 结果、计时表。

## 分层：哪些文件将来整块搬去 mc-ai-scaffold

| 文件 | 归属 | 搬？ | 里面是什么 |
|---|---|---|---|
| `ci/visual/headless.sh` | 通用 | **搬** | Xvfb :99 常驻 + llvmpipe 环境变量 + OpenAL null 驱动 + `glxinfo -B` 自证 |
| `ci/visual/lib.sh` | 通用 | **搬** | scaffold HTTP 客户端（`/api/health`、`/api/call`、`/api/clientcommand`、`/api/screen/shot`）+ 跨 step 分段计时 |
| `ci/visual/client.sh` | 通用 | **搬** | 起/停开发态客户端，等 `/api/health` 报 `client:true` |
| `ci/visual/png_stats.py` | 通用 | **搬** | 纯标准库解 PNG，出唯一颜色数 / 非黑比例 / 平均亮度 |
| `ci/visual/scenario/worldbox/three-cities.sh` | worldbox 专属 | 留 | 种子、三城 setup、sim 到第 60 天、机位坐标、四张图的拍照序列 |
| `ci/visual/scenario/worldbox/options.txt` | worldbox 专属 | 留 | 与本机基线逐行一致的渲染选项 |
| `.github/workflows/visual-spike.yml` | 薄调用方 | 拆 | 前半段（检出/Java/Gradle/起客户端/统计/artifact）→ reusable workflow；后半段（yumoai 依赖、场景脚本、G167）→ 调用方 |

搬的时候通用 workflow 需要的入参（也就是现在写死在 workflow 里的那几个）：
`scenario_script`（场景脚本路径）、`shot_dir`、`world_name`、`world_seed`、`client_args`、
`java_version`、`gradle_task`、`extra_maven_repos`、超时。

### workflow 内按 step 再切一刀

`.github/workflows/visual-spike.yml` 现在 20 个 step，按「通用 / 专属」分是这样：

| step | 归属 | 说明 |
|---|---|---|
| Checkout worldbox / setup-java / setup-gradle / setup-python | 通用（搬） | 版本号做成入参 |
| 计时起点、`chmod +x gradlew`、删 `org.gradle.java.home` | 通用（搬） | 任何 MDG 工程都一样 |
| headless.sh（Xvfb + llvmpipe + OpenAL null） | 通用（搬） | 一行调用，逻辑全在脚本里 |
| Checkout yumoai + `publishToMavenLocal` | **专属（留）** | worldbox/yumoai 的依赖关系，别的项目没有 |
| Checkout mc-ai-scaffold + `./gradlew jar` | 通用（搬） | 拍照通道就是 scaffold 自己，搬过去正好 |
| `./gradlew build` | 通用（搬） | |
| 准备运行目录（options.txt、mods、计时点） | **半专属** | 机制通用，文件内容专属；入参传 `options_file` |
| 起客户端 + 跑场景 | 通用（搬） | `client.sh start` → `bash <scenario_script>` → `client.sh stop` |
| 画面统计（png_stats + 854×480/非黑断言） | 通用（搬） | |
| 二级判据（G167） | **专属（留）** | 断言脚本和依赖都由调用方给 |
| 分段耗时汇总 / upload-artifact / 失败 tail 日志 | 通用（搬） | |

一句话：**通用层是 `ci/visual/{headless,lib,client}.sh` + `png_stats.py` + workflow 里除 yumoai/门禁以外的全部 step；
worldbox 专属只有 `ci/visual/scenario/worldbox/` 两个文件和「yumoai 依赖 + G167 门禁」两段 step。**

## 关键决定与理由

1. **不用 `xvfb-run`，改常驻 `Xvfb :99` + `$GITHUB_ENV` 里写 `DISPLAY`。**
   工单字面写的是 `xvfb-run`，但 Gradle 守护进程是在**它自己启动时**的环境里 fork 游戏 JVM 的，
   不继承调用方的环境变量；`xvfb-run` 开的临时 DISPLAY 到不了游戏进程。这是踩过的坑，
   所以改成 job 级 `DISPLAY=:99`。
2. **不传 `--args`，靠 MC 默认窗口 854×480**。`--args` 是 Gradle JavaExec 的标准口子，但 MDG 的
   run 任务入口是 `net.neoforged.devlaunch.Main`，**第一个程序参数被当成主类名**；`--args` 又是
   **覆盖**任务已声明的 args 而不是追加，一传就把入口参数吃没了，直接
   `java.lang.ClassNotFoundException: --width`。实测 CLI 客户端默认窗口就是 854×480
   （`options.txt` 里 `overrideWidth/Height` 为 0），本机基线也没传，所以什么都不传；
   统计步骤再硬断言 854×480 兜底。
3. **PNG 统计只用标准库**（`zlib` + 手写 unfilter）。云端不多装一个包，读数口径却和本机
   `numpy` 版一致（见下面对照）。只支持 8 bit 非隔行 RGB/RGBA —— MC 的 `NativeImage` 写出来就是这种。
4. **mc-ai-scaffold 不进 `build.gradle` 依赖**，跟本机一样：构建出 jar 丢进 `run/mods/`。
5. **`options.txt` 逐行抄本机 `run/options.txt`**。云端 MC 缺键会用内置默认值回填，
   而内置默认值和本机基线未必一致（`particles` 就差着一档），一差像素门禁就假红。
6. **两层判据分两档**：一级（起得来 + 854×480 非黑 + 三个数字）写在 workflow 里做硬断言；
   二级（G167 红绿）只打印结果 + 退出码，不拿它决定 job 成败——spike 阶段要的是"能不能对上"，
   不是"必须对上"。

## 本机基线（对照用）

本机基线来自主控在 `kokanee` 主检出拍的 G168 四张图（`docs/debug_shots/nameplate-shape/`），
用同一份 `ci/visual/png_stats.py` 与 `tools/g167_plate_shape.py` 复算：

| 图 | 尺寸 | 唯一颜色 | 非黑比例 | 平均亮度 | meanRGB |
|---|---|---|---|---|---|
| 01 透视（城+军） | 854×480 | 8947 | 1.0000 | 122.67 | (104.25, 127.52, 128.91) |
| 01 透视 labels-off | 854×480 | 8830 | 1.0000 | 123.58 | (102.8, 129.19, 129.26) |

G167 本机（红绿基线，`exit=0`）：

- 01：PASS，2 块牌（CAPSULE 247×43 / RECTANGLE 226×46），`diff_pixels=26544`
- 02：PASS，6 块牌（CAPSULE 202×55 + 5× RECTANGLE 185×50），`diff_pixels=56492`

## 云端实测

### 1. 耗时（ubuntu-latest，4 核，Gradle 缓存冷/热各一轮）

| 轮次 | 触发 | 环境准备 | 构建 | 客户端启动 | 拍图 | 收尾 | **一轮总耗时** |
|---|---|---|---|---|---|---|---|
| run3（缓存全冷，但构建过） | push | 23.3s | 57.5s | 26.7s | 92.6s | 4.3s | **204.4s** |
| run7（热缓存，含 05 重拍） | push | 24.5s | 50.2s | 25.6s | 141.5s | 3.1s | **244.4s** |
| run8（**冷缓存**，空 `GRADLE_USER_HOME`） | `[cold]` | 30.8s | **145.6s** | 33.6s | 159.6s | 2.1s | **371.6s** |
| run9（热缓存，含 06 关像素风） | push | 22.0s | 31.6s | 18.5s | 179.2s | 2.1s | **253.4s** |
| run10（热缓存，含 07/08 距离判别） | push | 22.1s | 35.8s | 19.5s | 231.3s | 1.6s | **310.3s** |

- **冷轮比热轮贵 ~6 分钟**，几乎全部花在建构件（145.6s vs 31.6s），环境准备只差 8s。
- 冷轮仍 `GRADLE_BUILD_ACTION_CACHE_RESTORED: true`：setup-gradle 把共享的 Gradle 缓存恢复了，
  但我们把 `GRADLE_USER_HOME` 指到空目录，等于白恢复——冷启动数字因此偏「纯下依赖」口径，符合目的。
- 拍图段随场景里的 `sleep`/`wait_plates_stable` 轮数线性增长（92s → 231s），是场景脚本的锅，不是渲染的锅。
- 一轮总耗时 5 分钟量级（热）到 6 分钟（冷），符合工单「目标半天内出结果」的排期。

### 2. 客户端能不能起：能

`ci/visual/client.sh` 起 `./gradlew runClient`，等 scaffold 的 `GET /api/health` 报 `"client":true`：

- run3：8 秒内 `BUILD FAILED`（`--args` 把主类名吃掉），改法见坑 3——已修。
- run7 起：**26.7s 就见到 `客户端就绪`**，不是崩在半路。
- 日志自证（run10，`.tmp-dist/build/visual-client.log`）：
  - `[19:17:18] [pool-2-thread-1] GL info: llvmpipe (LLVM 22.1.2, 256 bits) GL version 4.6 (Core Profile) Mesa 26.2.4`
  - `[19:17:26] Setting user: Dev`、`[19:17:29] MINECRAFT NAME >> Dev`
  - `[19:17:30] OpenAL initialized on device No Output` + `Sound engine started`
  - `[19:17:30] Created: 1024x512x4 minecraft:textures/atlas/blocks.png-atlas`
- `GET /api/screen/state` 回 `{"name":"...TitleScreen","width":427,"height":240,"scale":2.0}`：
  **GUI scale 2、427×2=854、240×2=480**，窗口确实是 854×480，与统计口径一致。

### 3. 一级判据：三个统计数字（`png_stats.py`，纯标准库口径）

run10 热缓存，全部 854×480、nonblack≈1.0000、非黑：

| 画面 | unique | nonblack | brightness | meanRGB |
|---|---|---|---|---|
| 01 透视（G168 原机位） | 8833 | 1.0000 | 114.96 | (96.28, 120.10, 118.97) |
| 01 透视 labels-off | 8842 | 1.0000 | 114.96 | (96.30, 120.10, 118.95) |
| 02 正交 | 3128 | 0.9998 | 95.58 | (74.58, 105.41, 59.99) |
| 02 正交 labels-off | 2316 | 1.0000 | 99.72 | (75.85, 110.68, 61.45) |
| 03 军队选中 | 9457 | 1.0000 | 114.39 | (97.11, 119.11, 118.48) |
| 04 城市选中 | 9465 | 1.0000 | 114.38 | (97.10, 119.10, 118.49) |
| 05 透视重拍 | 8866 | 1.0000 | 114.97 | (96.38, 120.11, 118.78) |
| 06 透视关像素风 | 8857 | 1.0000 | 115.00 | (96.49, 120.13, 118.63) |
| 07 透视中距（约 139 格） | **14831** | 1.0000 | 116.46 | (104.25, 119.02, 127.01) |
| 08 透视近距（约 41 格） | **19063** | 1.0000 | 112.77 | (103.83, 115.22, 114.82) |

对照本机基线（`kokanee/docs/debug_shots/nameplate-shape/`）：

| 图 | 尺寸 | unique | nonblack | brightness |
|---|---|---|---|---|
| 01 透视（本机） | 854×480 | 8947 | 1.0000 | 122.67 |
| 01 透视 labels-off（本机） | 854×480 | 8830 | 1.0000 | 123.58 |

同一张「透视 + labels-off」的 01：亮度 114.96 vs 123.58（差 8.6，约 7%），unique 8842 vs 8830（几乎相等），
**画面骨架一致**——不是「拍成了另一张图」，是「同视角下细节差」。

### 4. 二级判据：G167 红绿不一致（**核心结论**）

G167 本机（红绿基线）：01 = PASS（2 块牌：`RECTANGLE 226×46 bbox[102,203,327,248] text=324`、`CAPSULE 247×43 bbox[514,206,760,248] text=287`，`diff_pixels=26544`）；
02 = PASS（6 块牌：`CAPSULE 202×55` + 5× `RECTANGLE 185×50`，`diff_pixels=56492`）。

云端 run10（`tools/g167_plate_shape.py`，退出码 0=PASS）：

| 断言 | 云端结果 | 本机 | 差异 |
|---|---|---|---|
| **01-透视** | **exit=3**（没找到牌）`diff_pixels=2473` | exit=0，2 块牌，diff=26544 | 差 24071 |
| **02-正交** | **exit=4** `diff_pixels=45908`，5 块牌 | exit=0，6 块牌，diff=56492 | 少一块 |
| 05-透视重拍 | **exit=3** `diff_pixels=2229` | — | 与 01 同病 |
| 06-透视关像素风 | **exit=3** `diff_pixels=2287` | — | 与 01 同病 |
| 07-透视中距（139 格） | **exit=4**，3 块牌（全 RECTANGLE 213×58 / 221×60 / 185×43，`text=98/297/215`，diff=31752） | — | 牌**画出来了**，但形状/文字区对不上 |
| 08-透视近距（41 格） | **exit=4**，1 块牌 AMBIGUOUS 187×52 `text=211`，diff=8872 | — | 同上 |

02-正交云端 5 块牌的原文（与本机 6 块逐项比对）：

| # | 云端 | 本机 | 差 |
|---|---|---|---|
| 1 | `CAPSULE 203×55 bbox[311,212,513,266] area=10488 text=127` | `CAPSULE 202×55` | 高 1px、宽 1px（可忽略） |
| 2 | `RECTANGLE 185×50 bbox[161,287,345,336] area=9237 text=159` | `RECTANGLE 185×50` | 一致 |
| 3 | `RECTANGLE 185×52 bbox[89,213,273,264] area=8154 text=15` | `RECTANGLE 185×50` | 高 2px、`text` 15 vs 本机几十到几百 |
| 4 | `RECTANGLE 158×50 bbox[260,359,417,408] area=7900 text=143` | `RECTANGLE 185×50` | **少 27px 宽** |
| 5 | `RECTANGLE 185×39 bbox[17,352,201,390] area=7213 text=**0**` | — | **文字区为 0 → 判 FAIL** |
| 6 | — | 第 6 块 | **云端整块缺** |

退出码语义（`tools/g167_plate_shape.py:194-203`）：无牌 → 3；`ok = all(shape != AMBIGUOUS and text_pixels > 0)` 且必须 `ok and capsules==1 and "RECTANGLE" in shapes` → PASS 返回 0，否则打印 `结论：FAIL` 返回 4。
所以 02 的 exit=4 是「形状配比/文字区不合格」，不是「没拍到牌」。

### 5. 根因定位（已排除 3 个，剩 1 个）

按 A/B 逐个排掉：

| 假设 | 实验 | 结果 |
|---|---|---|
| 预热不足 | 05 重拍（同机位拍第二遍） | **排除**：05 与 01 同病（exit=3，diff=2229 vs 2473） |
| 像素风后处理写坏深度 | 06 `/worldbox pixel off` | **排除**：06 与 01 同病（exit=3，diff=2287） |
| 牌面尺寸标定错（远处太小） | 07/08 沿同一视线拉近 | **半排除**：139 格 3 块、41 格 1 块都画出来了 → **牌面尺寸不是主因**，但远处确实画不出 |
| **深度测试在 llvmpipe 下整批剔牌** | 透视 vs 正交 | **最可能**：透视（`solidType(false)` → `LEQUAL_DEPTH_TEST`）画 0 像素，正交（`solidType(true)` → `NO_DEPTH_TEST` + 显式 `RenderSystem.disableDepthTest()`）画 5 块。选中牌（`solidType(true)`）在 03/04 里**能画出来**。日志 `本帧画 5 块` 是真的，屏幕 0 像素 → 是光栅化/深度阶段的事，不是逻辑没画。 |

透视牌在 `NameplateRenderer.java:382` 用 `solidType(frameOrthoHalfHeight > 0.0)`：透视 `seeThrough=false` → `LEQUAL_DEPTH_TEST`；
正交 `seeThrough=true` → `NO_DEPTH_TEST`。`RenderSystem.depthMask(false)` 是牌面内部不写深度，挡不住**已画的**地形深度。
透视段相机高 100、pitch 8、牌在 278 格外，**地形深度比牌更近** → 牌在透视下本来就该被地形挡一部分；
但本机（真 GPU）透视牌完整画出 2 块，说明本机深度缓冲里牌是压过去的，llvmpipe 的 24-bit 深度 + 透视除法的量化差把牌全压没了。
**未定论的部分**：没有 llvmpipe 与真 GPU 的深度缓冲逐像素比对（硬约束不允许 Read png 回看），只靠「透视 0 像素 vs 正交 5 块 vs 选中牌能画」三点定性。

## 坑（按踩到的顺序）

1. **`upload-pack: not our ref <sha>`**：钉 mc-ai-scaffold 的 ref 时用了本机 HEAD，
   而本机 HEAD 比 `origin/main` 多 5 个未推提交，云端 fetch 直接 128 失败。
   规矩：**CI 里钉的 ref 必须是已推到 GitHub 的 commit**（`git rev-parse origin/<branch>` 的值）。
2. **`workflow_dispatch` 要求文件在默认分支**，见上文。
3. **`gradlew runClient --args="--width 854 --height 480"` 直接崩**：
   `Exception in thread "main" java.lang.IllegalArgumentException: Could not find main class or main method. Given main class: --width`
   / `Caused by: java.lang.ClassNotFoundException: --width` / `at net.neoforged.devlaunch.Main.main(Main.java:53)`
   / `Process 'command '/usr/lib/jvm/temurin-21-jdk-amd64/bin/java'' finished with non-zero exit value 1`。
   MDG 的 run 任务入口是 `net.neoforged.devlaunch.Main`，**第一个程序参数被当成主类名**；`--args` 是覆盖不是追加。→ 什么都不传。
4. **客户端指令表会截胡同名服务端指令**：`POST /api/clientcommand {"command":"/worldbox setup three 20261206"}` 回
   `{"ok":false,"error":"unknown_command"}`。scaffold 的 `ClientCommands.run` 先试客户端指令表，
   worldbox 客户端注册了 `/worldbox view`，解析失败 → 判「这是客户端指令」→ 直接报错，永不转发服务端。
   **所有与客户端指令同名的根节点下的服务端子指令都会被吃掉**。→ 服务端指令一律走 `POST /api/call {"name":"mc.runCommand"}`；
   只有 `/tp @s` 这种要玩家执行源的才走 `/api/clientcommand`。
5. **`mc.runCommand` 10 秒超时是假失败**：`/worldbox setup three 20261206` 在云端回 `{"ok":false,"error":"timeout"}`，
   但服务端日志显示场景已经铺完（`setup three 完成：seed 20261206，3 城…`）。铺场景本身超过 10s。→ 脚本不能因它中断。
6. **`/worldbox enter` 要玩家执行源**（`WorldBoxCommands.java:336-341` 先 `source.getPlayer()`，null 就回「这条指令要玩家来执行」），
   控制台源没有玩家 → 用 `/execute as @a run worldbox enter`。
7. **`/worldbox ui select "army:1"` 的引号不能省**，否则 `mc.runCommand` 报 `command timed out`（G168 原文已记过，云端复现）。
8. **时间/天气/游戏规则是按维度存的**：进沙盘后要重设一遍，用 `/execute in worldbox:sandbox run gamerule ...`，
   否则整屏亮度逐帧漂移，像素门禁必假红。
9. **llvmpipe 流式加载慢**：不等名牌稳定就拍会拍到中间态（`牌子 12 块 → 本帧画 0 块（还没收到模拟快照）`）。
   → `wait_plates_stable`：每 5s 读一次日志里 `本帧画 N 块` 的 N，连续两次相同且 N>0 才拍。
10. **`if: inputs.pixel_gate != false` 在 `push` 事件下静默跳过**：`push` 没有 `inputs`，`null != false` 被 GitHub 判成 false，
    二级判据整步不跑，日志里连一行都没有。→ 条件写成 `(github.event_name == 'push' || inputs.pixel_gate != false)`。
11. **门禁步骤不该让 job 变红**：Actions 默认 `bash -e -o pipefail`，`g167_plate_shape.py` 退 3/4 会打断整步 → job 红。
    → 步骤开头 `set +e`，退出码自己 `case`，末尾 `exit 0`。

## 二级判据的可移植性建议（给后续正式实现）

1. **别指望「云端像素 == 本机像素」**：同视角 01 组 labels-off 对 labels-off 整幅差分
   `mean|d|=19.32`、`>12` 的像素 97449（23.8%）；02 正交组 `mean|d|=64.51`、`>30` 的像素 307539（75%）。
   llvmpipe 与真 GPU 的采样/精度差异足够让任何绝对阈值假红。
2. **像素门禁要搬上云，得改成「形状/结构断言」而不是「像素等价断言」**：G167 现在已经是
   「找牌 → 判形状 → 数文字像素」的结构化判据，方向是对的；它这次挂是因为**牌根本没画**（透视）或**少一块 + 文字区空**（正交），
   不是阈值抖动。也就是说：**先解决 llvmpipe 下的深度/渲染差异，再谈对齐阈值**。
3. 短期可用的降级口径：云端只跑一级（854×480 + 非黑 + 三个统计数字 + unique 下界），
   人眼看 artifact 里的 PNG；像素门禁继续留本机 visual 槽。

## 环境自证（run10 日志原文）

- apt 只补了缺的两包：`mesa-utils`、`libopenal1`（`xvfb` 与 `libgl1-mesa-dri` ubuntu-latest 已预装）。
- `Xvfb pid=3500 DISPLAY=:99 screen=1280x800x24`（屏幕给 1280×800，游戏窗口仍是 854×480）。
- `Device: llvmpipe (LLVM 22.1.2, 256 bits) (0xffffffff)`、`GL version 4.6 (Core Profile) Mesa 26.2.4-1ubuntu1~26.04.1`。
- `Mem: 15983 MiB`、用户名 `Dev`（`MINECRAFT NAME >> Dev`）。
- 无害噪音：`[mojang/Narrator]: Error while loading the narrator` + `com.mojang.text2speech.Narrator$InitializeException: Failed to load library flite`（缺语音库）。
- 启动期 shader 告警（本机同场景 0 次，云端有）：
  `Shader rendertype_entity_translucent_emissive could not find sampler named Sampler2`、
  `Shader worldbox:sprite_dot could not find uniform named YawCS`、
  `Shader worldbox:far_voxel could not find uniform named ColorModifier`。

## 失败轮的完整报错原文

| run | 卡在哪 | 原文 |
|---|---|---|
| 47681630291 | Checkout mc-ai-scaffold | `fatal: remote error: upload-pack: not our ref 18b1c29686ef7722017b387551c517df483d5724` / `The process '/usr/bin/git' failed with exit code 128` |
| 47681911547 | 起客户端 | `Exception in thread "main" java.lang.IllegalArgumentException: Could not find main class or main method. Given main class: --width` / `Caused by: java.lang.ClassNotFoundException: --width` / `at net.neoforged.devlaunch.Main.main(Main.java:53)` / `Process 'command '/usr/lib/jvm/temurin-21-jdk-amd64/bin/java'' finished with non-zero exit value 1` |
| 47683434550 | 二级判据步骤（本该只报告却判红） | `结论：FAIL，读数 = [...]` → `##[error]Process completed with exit code 4.` |

## 已知边界 / 没做的事

- 只在 `ubuntu-latest` + Intel/AMD 公共 runner 上验证过，`macos`/`windows` runner 不管。
- llvmpipe 是 CPU 渲染，帧率低；场景里所有 `sleep` 都按"慢"给足，代价是三轮里拍图这一段占比高。
- 二级判据只跑了一条（G167）。要当日常门禁用，还得给它做成 reusable + 每轮必跑 + 与本机红绿对齐的判定规则。
- **透视名牌 0 像素的根因只做到「定性」**：受硬约束（不许 Read png 回看）限制，没有做逐像素深度缓冲比对；
  要坐实是深度精度问题，下一步可以（本机做、不占云槽位）把 `NameplateRenderer` 的透视路径临时改成 `NO_DEPTH_TEST`
  再拍一次对照——但那要改产品代码，超出 spike 范围，没做。
- 没做导航/输入类验证（点击、拖拽、UI 交互），只验证了「命令下发 + 拍图」这条最短链路。