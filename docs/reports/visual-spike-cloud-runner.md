# 云端拍图 spike：GitHub Actions + Xvfb + Mesa llvmpipe

**性质**：可行性 spike（工单：视觉槽扩容）。不是最终实现。
**分支/入口**：`YuMo-233/visual-spike`，workflow `.github/workflows/visual-spike.yml`（手动触发）。
**日期**：2026-12-07。

## 一句话结论

（待填：客户端能不能起、图黑不黑、红绿对不对）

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

## 关键决定与理由

1. **不用 `xvfb-run`，改常驻 `Xvfb :99` + `$GITHUB_ENV` 里写 `DISPLAY`。**
   工单字面写的是 `xvfb-run`，但 Gradle 守护进程是在**它自己启动时**的环境里 fork 游戏 JVM 的，
   不继承调用方的环境变量；`xvfb-run` 开的临时 DISPLAY 到不了游戏进程。这是踩过的坑，
   所以改成 job 级 `DISPLAY=:99`。
2. **窗口尺寸走 `./gradlew runClient --args="--width 854 --height 480"`**。`--args` 是 Gradle
   JavaExec 的标准口子，MDG 的 runClient 继承它；`options.txt` 里 `overrideWidth/Height` 保持 0，
   让 MC 用参数里的尺寸。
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

（待填）

## 坑（按踩到的顺序）

1. **`upload-pack: not our ref <sha>`**：钉 mc-ai-scaffold 的 ref 时用了本机 HEAD，
   而本机 HEAD 比 `origin/main` 多 5 个未推提交，云端 fetch 直接 128 失败。
   规矩：**CI 里钉的 ref 必须是已推到 GitHub 的 commit**（`git rev-parse origin/<branch>` 的值）。
2. **`workflow_dispatch` 要求文件在默认分支**，见上文。
3. （其余待填）

## 已知边界 / 没做的事

- 只在 `ubuntu-latest` + Intel/AMD 公共 runner 上验证过，`macos`/`windows` runner 不管。
- llvmpipe 是 CPU 渲染，帧率低；场景里所有 `sleep` 都按"慢"给足，代价是三轮里拍图这一段占比高。
- 二级判据只跑了一条（G167）。要当日常门禁用，还得给它做成 reusable + 每轮必跑 + 与本机红绿对齐的判定规则。