# 云端拍图 spike：GitHub Actions + Xvfb + Mesa llvmpipe

**性质**：可行性 spike（工单：视觉槽扩容）。不是最终实现。
**分支/入口**：`YuMo-233/visual-spike`，PR #9，workflow `.github/workflows/visual-spike.yml`（手动触发）。
**日期**：2026-12-07。

## 一句话结论

**一级过；二级在「透视组」上红绿一致，剩下正交组一块贴边牌的文字区算法差异。**

云端（ubuntu-latest + Xvfb + llvmpipe）能把开发客户端拉起来、能拍出 854×480 的非全黑图、
耗时可控（热轮 ~6.6 分钟、冷轮 ~6 分钟），**「拍图」这件事可以搬上云**。

第 1 轮发现同一套 G167 在云端与本机红绿不一致（透视机位名牌一个像素都不画）。
定位到根因是**透视牌走 `LEQUAL_DEPTH_TEST`、在 llvmpipe 下被整批剔掉**（正交牌与选中牌走 `NO_DEPTH_TEST`，正常）。
据此把代码改成「**名牌永远画在最上层**（深度策略统一 `NO_DEPTH_TEST` + 显式 `disableDepthTest()`）+ 遮挡判定换成**距离剔除**」，
云端重跑后：

| 组 | 本机（真 GPU） | 云端（llvmpipe） | 结论 |
|---|---|---|---|
| **01 透视（G167 的目标断言）** | exit=0 PASS，`diff=37084`，1 胶囊 + 2 矩形 | **exit=0 PASS**，`diff=36882`，1 胶囊 + 2 矩形 | **红绿一致**（三块牌 bbox/尺寸完全一致） |
| 05 透视重拍 / 06 透视关像素风 | PASS / PASS | **PASS / PASS** | 一致 |
| **09 贴地低机位（牌压在山脊上）** | PASS，`diff=27802`，`CAPSULE 242×90 text=426` + `RECTANGLE 194×52 text=179` | **PASS**，`diff=26869`，`text=426` + `text=178` | 一致（旧行为会因遮挡整块丢牌） |
| **02 正交** | exit=0 PASS，5 块牌文字区全 >0（最小 18） | **exit=4 FAIL**，5 块牌，其中贴左边缘那块 `text=0` | **不一致**：贴边牌的文字差分在 llvmpipe 下不稳 |

所以：**云端可以跑像素级门禁，但门禁机位必须把牌子完整框在屏内**（贴边/被裁切的牌，文字区亮像素在两套渲染器之间会飘）。
01 这条主断言在云端能原样复现本机的 PASS，`牌 bbox / 尺寸 / 文字像素数` 逐项对得上。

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
| `ci/visual/scenario/worldbox/three-cities.sh` | worldbox 专属 | 留 | 种子、三城 setup、sim 到第 60 天、机位坐标、9 组 on/off 拍照序列（含贴地低机位 09）、进沙盘与指令通道选择 |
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

## 6. 第 2 轮：深度策略统一 + 遮挡换距离剔除 + 云端重验

> 上面第 4 节的「二级不过」和第 5 节的假设表是**第 1 轮的结论**，已被本节推翻：真正的问题不是 llvmpipe 算错深度，
> 而是**透视牌自己带深度测试**——它在两套渲染器上的深度精度不同，云端就整批不出像素。去掉深度测试后云端立刻正常。

### 6.1 改了什么（提交 `6e181ab 名牌统一画最上层`）

- `NameplateRenderer.java`：名牌**永远画在最上层**。`solidType(true)` 与 `RenderSystem.disableDepthTest()` 变成无条件，
  删掉 `frameOrthoHalfHeight > 0.0` 这个分支判断，finally 里无条件 `enableDepthTest()`；
  文字恒用 `Font.DisplayMode.SEE_THROUGH`；`drawAvatar` / `drawIcons` / `drawAllyMosaic` 删掉 `boolean through` 参数。
- 遮挡判定整段删掉（`isOccluded` / `occludedByHeightmap` / `occludedByBlocks` / `cameraCell` / `OCCLUSION` 缓存），
  换成**距离剔除**：候选牌若投影后高度 < 牌面高度 × `NameplateLayout.MIN_READABLE_SCREEN_SCALE` 就不画。
  阈值推导：第二行小字 7.2 牌面像素 × 屏幕缩放 ≥ 6 屏幕像素可读 → 门槛 0.8333；
  `NameplateLayoutTest.readableFloorKeepsG168CameraAndCullsOnlyFarPlates()` 钉死（`scale(278 格)=1.151 > 门槛`、`scale(384 格)=门槛`、正交恒 1.25）。
  **2026-12-07 口径合并（名牌高清线）**：`MIN_READABLE_SCREEN_SCALE` 与它依赖的三个常量已从代码删除，
  距离剔除与文字层共用 `NameplateTextLayout.isReadable(wGui, hGui, guiScale)`（牌面 <24×10 设备像素才不画，
  透视段 1280 格触底），等价断言改成 `NameplateLayoutTest.readableFloorIsLayoutLineAndKeepsG168Camera()`；
  牌仍永远画最上层 —— 这段历史推导留作存档，现行判据见 `docs/reports/nameplate-hd.md` 的「#9 原常量与合并后口径」。
- **牌内三层绘制顺序、`depthMask(false)`、雾参数、`drawSelected` 路径、牌间无排序**一律没动（按工单要求）。

### 6.2 本机新基线（`docs/debug_shots/local-nodp5/`，14 张，全部 854×480、nonblack=1.0）

| 画面 | unique | brightness | | 画面 | unique | brightness |
|---|---|---|---|---|---|---|
| 01 透视 | 15502 | 134.55 | | 05 透视重拍 | 14906 | 134.70 |
| 01 关标签 | 15474 | 134.72 | | 05 关标签 | 14860 | 134.70 |
| 02 正交 | 450 | 205.51 | | 06 关像素风 | 15535 | 134.83 |
| 02 关标签 | 443 | 205.55 | | 06 关标签 | 15573 | 134.84 |
| 03 军队选中 | 15499 | 134.69 | | 07 中距 | 13809 | 153.03 |
| 04 城市选中 | 15383 | 134.71 | | 08 近距 | 13656 | 134.26 |

G167（本机，`python tools/g167_plate_shape.py <on> --off <off> --json`）：

- **01 exit=0 PASS**：`diff=37084` —— CAPSULE 231×63 bbox[479,209,709,271] text=206；RECTANGLE 220×60 bbox[124,267,343,326] text=165；RECTANGLE 187×52 bbox[194,191,380,242] text=160。
- **02 exit=0 PASS**：`diff=46057` —— CAPSULE 203×55 bbox[311,212,513,266] text=127；4 块 RECTANGLE 185×50/185×50/185×52/185×31，text 173/173/18/200（全部 >0）。
- 05 / 06 与 01 同（PASS）；07（3 块 RECTANGLE、无胶囊）、08（1 块）本来就是诊断组，不作门禁。

### 6.3 云端重验（run `47744246343`，headSha `a962f78`，success）

一级：全部 854×480、nonblack≈1.0、亮（01 unique=10769/brightness=113.21；02 3128/95.58；03 11084/113.54 …）。

二级（云端 `build/g167-gate.txt`）：

| 组 | 云端读数 | 本机 | 一致？ |
|---|---|---|---|
| **01 透视** | **exit=0 PASS**，diff=36882 —— CAPSULE 231×63 bbox[479,209,709,271] text=206；RECTANGLE 220×60 bbox[124,267,343,326] text=**26**；RECTANGLE 187×52 bbox[194,191,380,242] text=**145** | 同上，text 206 / **165** / **160** | **PASS 一致**；bbox 与尺寸逐项相同，**文字区亮像素数不同** |
| 02 正交 | exit=4 FAIL，diff=45908，5 块牌 `[('CAPSULE',127),('RECTANGLE',159),('RECTANGLE',15),('RECTANGLE',143),('RECTANGLE',0)]` | exit=0 PASS，5 块文字区 127/173/173/18/200 | **不一致**，差在贴左边缘那块 `text=0`（本机 18）与一块 185×50→158×50（被裁切） |
| 05 透视重拍 | exit=0 PASS，diff=38287 | PASS | 一致 |
| 06 透视关像素风 | exit=0 PASS，diff=38301 | PASS | 一致 |
| 07 / 08 | exit=4 / exit=4（3 块 RECTANGLE、1 块 RECTANGLE） | 同 | 同为诊断组，一致 |

**结论**：G167 的目标断言（01 透视）云端 `exit=0`、本机 `exit=0`，**红绿一致**，牌的 bbox、尺寸逐项相同。
残余差异只有两处，都是**「文字区亮像素数」这个读数**在 llvmpipe 下不稳：
01 里 165→26、160→145；02 里贴边那块 18→0（贴边牌的牌框被裁 27 px，差分掩膜吃的像素更少）。

### 6.4 「牌压在山脊上也能画出来」的证据（画面 09，本轮新增）

工单要求「八张图里必须有一张原本被地形挡住、改完会透出来」的机位。新增 `09-perspective-groundlevel`：
相机 `700 88 620`、yaw 56、pitch 4（离城#1 约 264 格，**视线近乎水平**，必然穿过地形起伏）。

- 旧行为会怎样：`occludedByBlocks` 走 `ClipContext` 射线找方块，命中就整块丢牌 —— 第 1 轮云端日志实证过
  `牌子 12 块 → 候选 5 块 → 本帧画 0 块（遮挡剔除 4 块）`。
- 新行为：不查几何，只看投影后尺寸。**本机**该机位实拍（同机位、同指令，`.tmp-yaw/low-on.png` / `low-off.png`）：
  G167 读出 **CAPSULE 242×90 text=426 bbox[275,158,516,247]** + **RECTANGLE 194×52 text=179 bbox[238,260,431,311]**，
  两块牌 bbox 全部落在画面下半（y 158~311），也就是**画在地形上**；诊断 `牌子 12 块 → 候选 5 块 → 本帧画 3 块（距离剔除 0 块）`。
- **云端同一机位（run `47746072129`，headSha `b7aedff`，`exit=0` PASS）**：`diff=26869` ——
  CAPSULE 242×90 text=**426** bbox[275,158,516,247] + RECTANGLE 194×52 text=**178** bbox[238,260,431,311]；
  与本机**逐项对得上**（本机 426/179、diff 27802）。这一组的亮度也接近（本机 117.56 / 云端 112.33）。
  → 「牌子压在山脊上照样画出来」这件事在两套渲染器上一致，且读数可复现。

### 6.5 耗时（第 2 轮热轮，run `47746072129`，9 组 on/off 共 18 张图）

| 段 | 秒 |
|---|---|
| 环境准备（apt + Xvfb + glxinfo 自证） | 22.7 |
| 构建（worldbox + yumoai + scaffold） | 56.0 |
| 客户端启动（到 HTTP 就绪） | 27.8 |
| 拍图（9 组 on/off + 场景指令） | 295.1 |
| 收尾 | 3.2 |
| **一轮总** | **404.8** |

上一轮 8 组图的同口径热轮（run `47744246343`）：环境 29.7 / 构建 57.5 / 客户端启动 29.9 / 拍图 278.9 / 收尾 3.2 / 总 399.2。
多一组图多约 16 秒（每组约 16 秒：两次 tp + 等稳定 + 两张 shot + 一次 labels 切换）。

冷轮（空 `GRADLE_USER_HOME`，run `47686894288`）：环境 30.8 / 构建 **145.6** / 客户端启动 33.6 / 拍图 159.6 / 收尾 2.1 / 总 **371.6** 秒。
冷热差几乎全在构建（145.6 vs 56~57.5 秒），其余各段基本不变。

### 6.6 这套读数怎么复跑（给别人用的口径）

```bash
# 本机（真 GPU）：先 mcgate acquire 占槽，再起客户端，然后跑场景
mcgate acquire -Holder <名字> -Kind visual -RunDir "$PWD/run" -Hold 60
ci/visual/client.sh start                                   # VB_RUN_TIMEOUT=900
bash ci/visual/scenario/worldbox/three-cities.sh docs/debug_shots/<输出目录>
python ci/visual/png_stats.py docs/debug_shots/<输出目录>/01-city-and-army-perspective.png
python tools/g167_plate_shape.py \
  docs/debug_shots/<输出目录>/01-city-and-army-perspective.png \
  --off docs/debug_shots/<输出目录>/01-city-and-army-perspective-labels-off.png --json
```

- **三个统计数字**的口径（`ci/visual/png_stats.py`，只用标准库）：`unique_colors` = 全图不同 RGB 三元组数；
  `nonblack_ratio` = `max(r,g,b) > 8` 的像素占比；`mean_brightness` = Rec.709（`0.2126R + 0.7152G + 0.0722B`）的均值。
- **G167 的判读口径**（`tools/g167_plate_shape.py`）：同一机位拍「labels on / labels off」两张，
  掩膜 = 任一通道 `|on − off| > 12`；8 邻域连通、面积 ≥ 400；认牌条件 `w∈[100,420]`、`h∈[28,130]`、宽高比 `∈[2.0,6.0]`
  （滤掉右侧 AUI 面板）；形状靠 `top_ratio`（首条真实行宽 / 最大行宽）≤0.85 → CAPSULE、≥0.98 → RECTANGLE；
  文字区 = 牌框内缩 3 px 后 `x∈[+0.14w, +0.80w]`、`y∈[+0.10h, +0.58h]`，三通道全 ≥ 200 的像素数，须 > 0。
- **依赖版本必须钉死**（云端 pip 里同时钉了）：python 3.12 / numpy 2.5.5 / pillow 13.0.0 / scipy 1.18.1。
- 重跑时**不要换机位、不要换种子、不要动 options.txt**；机位差异 12 格就会让牌子落到屏幕外或被别块牌压住（见 6.2 的 yaw 说明）。

### 6.7 干净帧（D 方案）：像素断言帧关掉 AUI 浮层，云端最终红绿

**做法**：断言用的两张图（labels on / labels off）都在 `hud` + `panel` 关掉的状态下拍，
中间不动相机、不发别的指令；同机位另拍一张浮层全开的 `-full.png`，只进 artifact 给人眼观感，
不参与门禁。浮层与牌都在同一张画布上，浮层会把牌压暗到判不出文字区——
这是「rebase 到带 AUI 缩放修复的 master 之后整片变红」的唯一原因。

定量证据（同一块牌，`plate_stats.py`）：

| 画面 | 牌 bbox | 浮层开着 text / 牌体亮度 | 浮层关掉 text / 牌体亮度 | 本机（真 GPU） |
|---|---|---|---|---|
| 01 透视第四块 | [124,268,343,326] | **0 / 25.13** | **240 / 69.36** | 165 / 66.9 |
| 02 正交第二块 | [118,213,302,264] | **0 / 27.47** | **179 / 77.46** | 18 / 75.0 |
| 02 正交第三块 | [182,279,366,328] | **0 / 27.70** | **157 / 73.79** | 159 / 73.9 |

零牌的 01 在干净帧下恢复成 4 块牌、每块文字区 160~240 像素；02 恢复成前四块正常、只剩第五块不行（见下）。
另测：正交同机位 `02-clean` 与 `02b`（只关 hud）两张 PNG 的 **md5 完全相同**（`fab31b6b…`），
panel 在正交这个机位对像素零影响，所以「关 panel」不是门禁的隐形前提。

**画面稳定性**（每个干净帧都有一段 3 秒连拍 `-clean` vs `-clean-dup`，中间不发任何指令）：

| 场景 | 连拍噪声底 mean / frac>12 | 牌开 vs 牌关 mean / frac>12 |
|---|---|---|
| 01 透视 | 0.12 / 0.42% | 8.80 / 12.3% |
| 05 透视重拍 | 0.24 / 0.87% | 9.07 / 13.2% |
| 06 透视关像素风 | 0.22 / 0.78% | 8.90 / 13.0% |
| 09 贴地 | 0.13 / 0.46% | 5.09 / 6.9% |
| **02 正交** | **11.26 / 13.9%** | 7.02 / 11.5% |

**结论（留档）：正交帧会整块没画完 → 正交像素门禁不可靠。** 02 那张 `-clean-dup` 里有
13.2% 的像素是纯黑（三通道全 0），而且集中在画面左侧（右 134 列一个黑像素都没有），
同状态、间隔 3 秒的两帧整幅亮度从 101.21 掉到 88.41。透视组同一指标是 0.1 量级、无黑像素。

**云端最终逐组 exit（run `47762580227`，head `5e61710`，artifact `visual-spike-run21`）**：

| 组 | 门禁/诊断 | exit | 读数 |
|---|---|---|---|
| 01 透视（干净帧） | **门禁** | **0** | 胶囊 231×63 [479,209,709,271] t=206；矩形 220×59 [124,268,343,326] t=240；202×54 [50,131,251,184] t=190；187×52 [194,191,380,242] t=160 |
| 05 透视重拍（干净帧） | **门禁** | **0** | 与 01 同四块（206/240/190/160） |
| 06 透视关像素风（干净帧） | **门禁** | **0** | 与 01 同四块（206/240/190/160）→ 像素风合成 pass 与牌渲染无关 |
| 02 正交（干净帧） | 已知差异 | 4 | 胶囊 203×55 t=123；185×52 t=179；185×50 t=157；185×50 t=172；**185×31 [55,352,239,382] t=0** |
| 02b 正交只关 hud | 诊断 | 4 | 与 02 完全相同的读数（md5 相同） |
| 07 透视中距 | 诊断 | 4 | 3 块矩形 t=492/171/33，无胶囊 |
| 08 透视近距 | 诊断 | 4 | 1 块矩形 t=198，无胶囊 |
| 09 贴地低机位（干净帧） | 已知差异 | 4 | 3 块矩形 t=193/167/95，无胶囊 |

**02 的已知差异**：唯一失败的那块 `[55,352,239,382]` 高只有 31 px，文字区亮像素 0、
该框内最大亮度只有 150（本机同牌最大 255、≥200 的 991 个）；它所在的整片左下背景在云端
只有本机一半亮度（关牌底图该区均值 72.8 vs 本机 144.1）。run19/run20/run21 三轮回读一致，
不是抖动，但也落在「正交帧不完整」的同一条线索上。按主控拍板：**02 不进云端像素门禁**，
云端只做结构判据（牌在不在、数量、尺寸），像素级绝对值留本机真 GPU 终验。

**09 的已知差异**：云端与本机的牌数其实一致——两边诊断日志都是
`本帧画 3 块（距离剔除 0 块）重叠避让：移动 2 块，丢弃 2 块`，即重叠避让在两台机器上
丢的是同样两块。差异只在 G167 的分组：本机把上半那块认成一块大胶囊（242×90），
云端拆成 179×50 与 148×40 两个矩形，于是「恰好 1 胶囊」不成立。属于判型对像素差异敏感，
不是牌少画。

**耗时（run21）**：环境 46.8 / 构建 49.0 / 客户端启动 23.4 / 拍图 334.4 / 收尾 2.1 / **总 455.7 秒**。
拍图变长是因为每个断言场景从 2 张变 4 张（clean / clean-dup / clean-labels-off / full），
其中多出来的是连拍噪声底那两张。

### 6.8 云端后端最终口径（run `47766004888` 收尾，已写进 `GATES.md` G258）

| 场景 | 云端后端判据 | 说明 |
|---|---|---|
| 01 / 05 / 06 透视干净帧 | **像素级**（原 G167 判据全套，一个字节不改） | 全绿，这是云端像素门禁的**全部范围** |
| 02 / 02b 正交 | **结构判据**：≥2 块牌、至少含矩形、每块文字区非空、非黑帧 | 像素级不可用：正交帧会整块没画完（13.2% 纯黑、右侧 134 列全黑） |
| 09 贴地 | **结构判据**：≥2 块牌、含矩形、文字区非空、非黑帧 | 判型分裂（本机 1 胶囊 / 云端 2 矩形）已确认为软件渲染差异，抬机位到俯仰 8° 未能消除 |
| 07 / 08 | 不作门禁，只作距离诊断，读数进报告 | 两边同为「只有矩形无胶囊」，红绿一致 |

**关键一句**：本机（真 GPU）后端上 G167 全部场景仍按原判据原样跑，一个条件都不放宽；
云端后端只是另一套执行环境，**判据降级只发生在云端后端，且理由跟门禁写在一起**（`GATES.md` G258）。
不是「G167 放宽了」，是「G167 在云端跑时，正交/贴地这两类场景退化为结构判据」。

run22（head `3693ca4`，09 俯仰 4°→8°）逐条 exit：
01 透视 **0** / 02 正交 4 / 02b 正交只关 hud 4 / 05 透视重拍 **0** / 06 透视关像素风 **0** /
07 中距 4 / 08 近距 4 / 09 贴地 4。耗时：环境 30.9 / 构建 52.7 / 客户端启动 26.3 / 拍图 331.7 / 收尾 4.2 / **总 445.8 秒**。

09 抬升后的读数（结构判据通过）：3 块 RECTANGLE，195×53 bbox[237,239,431,291] 文字 187；
180×49 [337,178,516,226] 文字 156；149×40 [274,136,422,175] 文字 91；diff=28019；
854×480、nonblack=1.0000、brightness=119.04；同状态连拍噪声底 mean_abs_diff=0.116 / frac_gt_12=0.41%。
**用户最终口径：09 不再调机位**——8° 这版牌省了互叠、画面更干净，本机按 8° 拍新基线。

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
## 7. 搬到 mc-ai-scaffold 的方案（只出方案，未动 mc-ai-scaffold 仓库）

### 7.1 通用 vs 专属的边界

**通用（与 worldbox 无关，靠变量/参数驱动，整块搬）**

- `ci/visual/lib.sh` —— HTTP 封装（`vb_curl/vb_get/vb_post/vb_call/vb_cmd/vb_server_cmd/vb_shot/vb_wait_client`）
  与分段计时（`vb_mark/vb_timing_summary`），输入全是环境变量（`VB_PORT`、`VB_SHOT_DIR`、`VB_TIMING_FILE`）。
- `ci/visual/headless.sh` —— Xvfb + Mesa llvmpipe + OpenAL 假声卡 + `glxinfo` 自证，写 `$GITHUB_ENV`。
- `ci/visual/client.sh` —— `start/stop` 起停 gradle 客户端（`VB_GRADLE_TASK`、`VB_CLIENT_ARGS` 变量化）。
- `ci/visual/png_stats.py` / `plate_stats.py` / `frame_diff.py` —— 只看 PNG 的判据工具，不含任何 worldbox 语义。
- workflow 里这些 step：环境自证、分段计时汇总、job summary 组装、artifact 命名与上传。

**专属（worldbox 语义，搬的时候一点都不动）**

- `ci/visual/scenario/worldbox/three-cities.sh`（种子、指令序列、机位、画面清单）。
- `ci/visual/scenario/worldbox/options.txt`（本机 `run/options.txt` 原样）。
- yumoai `publishToMavenLocal` 那一步（worldbox 的本地 Maven 依赖）。
- 「哪个场景算门禁、哪个只是诊断」的组合表（G167 的归类列，见 G258）。

### 7.2 落地形态

`mc-ai-scaffold` 侧新增：

```
.github/workflows/visual-shot.yml      # reusable workflow: on.workflow_call
.github/visual/lib.sh
.github/visual/headless.sh
.github/visual/client.sh
.github/visual/png_stats.py
.github/visual/plate_stats.py
.github/visual/frame_diff.py
```

`visual-shot.yml` 的输入（全部可选、给默认值）：

| 输入 | 用途 |
|---|---|
| `scenario` | 场景脚本相对路径（调用方仓库里），如 `ci/visual/scenario/worldbox/three-cities.sh` |
| `scenario_args` | 传给场景脚本的参数（通常是输出目录） |
| `prep_script` | 调用方仓库里的准备脚本，如 `ci/visual/prep-yumoai.sh`（发布本地 Maven、装插件、抄 options.txt） |
| `shot_dir` | 产物目录，默认 `docs/debug_shots/cloud` |
| `seed` / `cold` / `timeout_minutes` / `run_client_task` / `client_args` | 原样透传 |

内部步骤：setup java 21 → setup gradle → setup python → 取通用脚本（`actions/checkout` 把 `mc-ai-scaffold` 拉到 `.visual-ci`，**ref 与 workflow 自身的 tag 对齐**）→ `headless.sh` → `prep_script`（有就调）→ `client.sh start` → `scenario` → 统计 + 计时 → `client.sh stop` → upload artifact。

worldbox 侧变成薄壳（约 15 行）：

```yaml
name: visual
on: workflow_dispatch
jobs:
  shot:
    uses: YuMo-233/mc-ai-scaffold/.github/workflows/visual-shot.yml@visual-v1
    with:
      scenario: ci/visual/scenario/worldbox/three-cities.sh
      prep_script: ci/visual/prep-yumoai.sh
      seed: 20261206
```

### 7.3 版本钉法

调用方一律写 `@<tag>`（如 `visual-v1`），不写 `@main`；tag 打在 `mc-ai-scaffold` 里，
内部 checkout 脚本时用同一个 tag，保证「workflow 逻辑」与「脚本实现」同版本。
要追新就改 tag 再跑一轮基线，不允许一处 tag 一处 main 的混搭。

### 7.4 新项目接入三步

1. 复制薄壳 workflow 到 `.github/workflows/visual.yml`，改 `uses` 的版本号、`scenario` 路径、`seed`。
2. 写自己的场景脚本（一条命令一行，`srv`/`cli`/`shot`/`wait_plates_stable` 由通用层提供），
   把本机 `run/options.txt` 抄一份到 `ci/visual/scenario/<项目>/options.txt`。
3. 手动跑一次，artifact 里应有 PNG + `png-stats.txt` + `visual-timing.txt`；
   把第一轮的 `unique / nonblack / brightness` 记成该项目的基线。

### 7.5 搬之前要先修的风险

- `client.sh` 默认 `VB_GRADLE_TASK=runClient` 是 MDG 项目约定（不是 worldbox 专属），保留但要在说明里写清。
- `headless.sh` 的 apt 包列表是按 MC 客户端写死的，别当通用 Linux 环境脚本用。
- 通用层不能假设工作区有 `run/`：现在多处硬编码 `run/`，搬之前要参数化成 `VB_RUN_DIR`。
- artifact 名里的 `github.run_number` 是调用方 job 的属性，reusable 里要允许覆盖。
### 7.6 落地进度（2026-12-07 下午）

mc-ai-scaffold PR：<https://github.com/YuMo-233/mc-ai-scaffold/pull/10>（分支 `visual-shot-v1`），
按主控补的四条落地：

| 主控补的约束 | 在 PR #10 里怎么落的 |
|---|---|
| 两次 checkout 分开、脚本只从 `.ci-visual` 引用 | `Checkout 调用方`（`$GITHUB_WORKSPACE`）+ `Checkout 工具层`（`path: .ci-visual`）；场景脚本从 `.ci-visual/.github/visual/lib.sh` source，不拷进调用方 |
| JDK 走输入、缓存 key 含仓库名 + 场景 | `java_version` 默认 21；Gradle 缓存改 `actions/cache`，key = `gradle-<os>-<github.repository>-<scene>-<gradle 哈希>` |
| `shot_dir` 不许调用方指 | 输入改为 `scene`；`VB_OUT_DIR = $GITHUB_WORKSPACE/ci-visual-out/<scene>/`，`VB_SHOT_DIR` / `VB_TIMING_FILE` / `VB_RUN_LOG` 全部派生 |
| 三仓 CLAUDE.md 随 PR 一起写 | mc-ai-scaffold 随 PR #10；yumoai 见 <https://github.com/YuMo-233/yumoai/pull/10>；worldbox 见本 PR |

7.5 节列的三个通用化已做进 PR #10 分支：`VB_RUN_DIR` 参数化（默认 `<workspace>/run`）、
`headless.sh` 的系统包列表按 `VB_MC_MAJOR` 分支（1.21/1.22 一套，其它版本告警）、artifact 名可覆盖。

**尚未做**：tag `visual-v1` 由主控在合并后打；本仓库的薄壳 workflow 切换（现在跑的仍是本仓库
`.github/workflows/visual-spike.yml` 的全量版）。切换后要用 `scaffold_ref` 先指 PR 分支跑一轮对照，
确认产物目录 `ci-visual-out/<scene>/` 下的 `shots/`、`timing.txt`、`png-stats.txt` 与现在逐一对得上。


### 6.9 本机新基线（local-nodp7，2026-12-07 15:30–15:47）与黑带定性

取法：本机 mcgate holder=`visual-spike-nodp`，`run/` 用本工区；场景脚本同云端（种子 20261206、
`/worldbox setup three` → `sim attack 1 2` → `sim tick 40`、冻结时间天气、spectator），
28 张图全 854×480，39 条指令零非 ok。图只存盘不回看，以下全部是工具读数。

| 场景 | unique / 亮度（clean） | G167 |
|---|---|---|
| 01 透视 | 6562 / 99.31（黑带帧）；dup 6863 / 113.74 | clean exit=4（黑带把牌连成 AMBIGUOUS）；dup 组正常 |
| 02 正交 | 652 / 92.91 | exit=0：CAPSULE 202×55 t=123、RECT 184×51 t=179、RECT 184×44 t=169 |
| 05 透视重拍 | 6897 / 114.24 | exit=0：231×63 t=206、220×56 t=228、202×54 t=190、187×52 t=160 |
| 06 关像素风 | 同 01，黑带帧 | 同 01 |
| 09 贴地 8° | 6102 / 99.08 | exit=0：RECT 262×111 t=481 + CAPSULE 194×63 t=223 |
| 07 / 08 诊断 | 13809～14477 | 照旧只诊断 |

**黑带复现条件（另立产品 bug 的素材）**：断言帧流程是「关 hud + 关 panel → 等 4 秒 → 拍 clean →
等 3 秒拍 dup → 关名牌拍 labels-off → 全部恢复」。黑带只出现在刚切换浮层后的那一两帧：
01 clean 纯黑 13.21%、bbox [0,0,685,450]，同一机位 3 秒后的 dup 完全没有；02 的 dup 也有
13.15% 纯黑；逐行带黑带比例在 clean/dup/labels-off 三张里完全一致（同一帧残留被拍到三次）。
本机真 GPU 与云端 llvmpipe 都出现，所以与平台无关，属采样时序问题；出现比例约每轮 1～2 个场景，
等 3 秒即消失。处置：G258 改为「有效帧重拍」，重拍次数记 resample.tsv；黑带本身另开单查。

### 7.7 迁移完成后的文档切换点

- `CLAUDE.md`「云端拍图」里的 `gh workflow run visual-spike.yml -f seed=20261206` 要在薄壳上线后
  改成 `gh workflow run visual.yml -f scene=<场景>`（主控 2026-12-07 指令）。薄壳已在临时分支
  `temp/visual-thin-shell` 验证，不进 PR #9。
- reusable 侧 job 级 `JAVA_TOOL_OPTIONS=-Daiscaffold.gateGuard=off`：runner 上没有 mcgate，
  GateGuard 会让 aiscaffold 在 FMLClientSetupEvent 加载失败，并把 c2me/sodium 的 NPE 伪装成根因。
  排查这类崩溃先看第一条 `Description: Mod loading failures have occurred`，别看最后一条 NPE。
- 后续可选（本轮不做，归 mcadb 线）：脚手架 GateGuard 在「检测不到槽目录」时直接放行并打警告，
  云端就不必再设 `JAVA_TOOL_OPTIONS`。在那之前，**任何升级脚手架版本的动作都要同步检查
  gateGuard 在云端的处置**——spike 一直用的 `3f0784a` 早于 GateGuard，所以从没踩过。

### 6.10 端到端薄壳验证与本机 01/06 补拍（2026-12-07 16:39–16:58）

薄壳（临时分支 `temp/visual-thin-shell` → reusable `mc-ai-scaffold@visual-shot-v1`）：
- run 47775507444 = success：客户端 42.1s 起来，28 张图全 854×480 非黑，01/05/06 全 PASS；
  分段 15.6 / 153.1 / 42.1 / 360.0 / 3.2 / 总 574.2 秒（新缓存 key 第一轮，构建慢）。
- run 47778777565：场景脚本被旧版覆盖回「不吃 VB_SHOT_DIR」，图落到默认目录，九组门禁全报缺图——
  已修（`OUT="${1:-${VB_SHOT_DIR:-...}}"`），教训：薄壳分支同步场景脚本时别把路径适配覆盖掉。
- run 47782289870 = success：01/05/06 全 PASS，02/02b/09 已知差异、07/08 诊断，与 G258 一致；
  `resample.tsv` 里 02 正交 `attempt=2`（第一帧黑带被重拍救回），机制在云端真实生效。
  分段 51.3 / 27.3 / 18.4 / 341.3 / 2.1 / 总 440.3 秒。

本机补拍（`local-nodp8`，只跑 `VB_SCENES="01 06"`）：
- 06 关像素风：clean unique=6589 亮度 113.65 非黑 1.0000，G167 **exit=0**，四块牌
  CAPSULE 230×62 [479,209,709,271] t=206、RECT 219×55 [124,268,343,323] t=228、
  RECT 201×53 [50,131,251,184] t=190、RECT 186×51 [194,191,380,242] t=160，diff=58127；
  labels-off 同样是干净帧（6234 / 119.30）。
- 01：clean 是好帧（6919 / 114.06 / 非黑 1.0000），但 labels-off 对照帧黑带 13.21%、
  bbox [0,0,685,450] → G167 exit=4（两块 AMBIGUOUS + 黑带造成的假 CAPSULE text=0），这一对作废待补。
  06 的 dup 帧也是 13.21% 黑带。
- **本机重拍机制失效的根因**：Git Bash 下 `HERE` 是 `/c/...` 形式，Windows python 打不开
  `png_stats.py`，`frame_nonblack` 恒返回 0 → 每张都「重拍 3 次仍失败」。修法：有 `cygpath`
  就把脚本与图片路径转 Windows 路径（提交 786a770）。另：本机跑场景要 `VB_RUN_LOG` 指到
  `build/visual-client-local.log`，否则名牌稳定等待空等 180 秒。

### 6.11 分支形态

PR #9 在 master `c34e3b6`（GATES.md 移出 git 的 PR #17）之上 squash 成一笔 + 两笔后续修复，
`git diff origin/master` 不含 GATES.md；`.gitignore` 两边条目都保留。原始 33 笔开发历史在本地
`bak-visual-spike-pre-rebase`。`visual-spike.yml` 只留 `workflow_dispatch`。

云端末轮（47782289870）`resample.tsv` 原文——「重拍机制真起作用」的证据：

```
01-city-and-army-perspective-clean.png	1	1.0
01-city-and-army-perspective-clean-dup.png	1	1.0
01-city-and-army-perspective-clean-labels-off.png	1	1.0
02-city-and-army-ortho-clean.png	2	0.999876
02-city-and-army-ortho-clean-dup.png	1	0.999876
02-city-and-army-ortho-clean-labels-off.png	1	1.0
05-perspective-rewarm-clean.png	1	1.0
05-perspective-rewarm-clean-dup.png	1	1.0
05-perspective-rewarm-clean-labels-off.png	1	1.0
06-perspective-pixeloff-clean.png	1	1.0
06-perspective-pixeloff-clean-dup.png	1	1.0
06-perspective-pixeloff-clean-labels-off.png	1	1.0
09-perspective-groundlevel-clean.png	1	1.0
09-perspective-groundlevel-clean-dup.png	1	1.0
09-perspective-groundlevel-clean-labels-off.png	1	1.0
```

### 6.12 本机 01 补拍成功与正式薄壳（2026-12-07 17:09–17:25）

本机 01 补拍（`local-nodp9`，只跑 `VB_SCENES="01"`，带上 `VB_RUN_LOG=build/visual-client-local.log`）：
- 重拍机制真实生效：clean 与 dup 第一帧都黑带（0.867901），第二次拿到 1.0；labels-off 第一次就干净。
  没有手动挑图。
- 01 clean unique=6867 亮度 113.74 非黑 1.0000；labels-off unique=6487 亮度 119.35 非黑 1.0000；
  G167 **exit=0**，四块牌 CAPSULE 230×62 [479,209,709,271] t=206、RECT 219×55 [124,268,343,323] t=228、
  RECT 201×53 [50,131,251,184] t=190、RECT 186×51 [194,191,380,242] t=160，diff=53517，
  与 06 那组逐块一致（同机位）。连拍噪声底 mean_abs_diff=0.37、frac_gt_12=1.3%。
- 本机基线分工：**01 看 `local-nodp9`，06 看 `local-nodp8`，02/05/09 看 `local-nodp7`**。

正式薄壳（分支 `YuMo-233/visual-thin-shell`，基于 master 2feb5a0）：
- `.github/workflows/visual.yml`：`workflow_dispatch` 输入 `scene`（默认 `worldbox/three-cities`，
  scenario 路径派生为 `ci/visual/scenario/<scene>.sh`）、`seed`、`cold`；
  `uses: YuMo-233/mc-ai-scaffold/.github/workflows/visual-shot.yml@visual-v1`，`scaffold_ref: visual-v1`。
- worldbox 只新增场景侧 `prep-yumoai.sh` 与 `g167-gate.sh`（判据常量留在本仓库）；
  `ci/visual` 通用工具脚本未改，`visual-spike.yml` 保留为 spike 存档。
- 行为变更落在 `docs/adr/0026-nameplate-always-on-top.md`，`CONTEXT.md` 名牌词条同步。
- 三档口径（UI 观感只能本机 / UI 交互逻辑可上云 / 世界内画面云端主力）与同机位同世界时间硬要求
  写进脚手架 `docs/visual-shot.md`（mc-ai-scaffold PR #13，docs-only，不动 visual-v1 tag）。
