# 升 yumoai 1.1.6（输入桥自愈）交付报告

## 顶部

> 范围：worldbox 依赖升到 yumoai 1.1.6（yumoai PR #24「输入桥自愈」），只改依赖坐标与 CI 版本钉，业务代码一行不动。
> 分支：`YuMo-233/yumoai-116`

## 改动清单

| 文件 | 改动 |
|---|---|
| `build.gradle:198` | `com.yumo233:yumoai:1.1.5` → `1.1.6` |
| `.github/workflows/build.yml` | `YUMOAI_REF: d84bf9d…` → `6667f0930e44e4783c51746a340a6cc9405d0e87`（`gh api repos/YuMo-233/yumoai/commits/6667f093…` 标题「Merge pull request #24 … 输入桥自愈」，同提交 `gradle.properties` 的 `mod_version=1.1.6`）；第 88、135 行制品检查路径 → `~/.m2/…/yumoai/1.1.6/`；env 块注释同步 |
| `.github/workflows/visual-spike.yml` | 同一份 ref 与制品路径对齐到 1.1.6（该文件此前停在 1.1.2，属于独立钉的死版本） |
| `docs/reports/yumoai-116.md` | 本报告 |

`.github/workflows/visual.yml` 与 `ci/visual/scenario/worldbox/prep-yumoai.sh` **未改也不需要改**：版本由脚本从 `build.gradle` 抠、ref 由脚本从 `build.yml` 的 `YUMOAI_REF` 读，两者都是单一事实源；脚本里第 34~37 行会校验检出提交的 `mod_version` 与 `build.gradle` 坐标一致，对不上直接失败。

## 读数

```
$ ./gradlew build --console=plain
XML=73 tests=505 failures=0 errors=0 skipped=0
BUILD SUCCESSFUL
$ ./gradlew test --rerun-tasks --console=plain
BUILD SUCCESSFUL
build/libs/worldbox-1.0.0.jar
```

`./gradlew build` 内含 `test`，两项一次通过；`test --rerun-tasks` 单独复跑同样全绿。

## `SandboxSimTest.perf()` 计时抖动

首轮全量 `build` 曾红一次：`平均 tick() 2.919 ms，必须 < 2ms`（`SandboxSimTest.java:556`）。判定为机器计时抖动而非升版回归，依据是**同机交替对照实测**：

| 轮次 | 1.1.6 平均 ms | 1.1.5（`origin/master` c8e309f 临时 worktree）平均 ms |
|---|---|---|
| 1 | 1.693 PASS | 1.739 PASS |
| 2 | 1.824 PASS | 1.483 PASS |
| 3 | 1.690 PASS | 1.524 PASS |
| 4 | 1.560 PASS | 1.531 PASS |
| 5 | 1.649 PASS | **2.089 FAIL** |

另一组单边连跑（不同时段）：1.1.6 六次 `1.686 / 2.245 / 3.898 / 2.129 / 1.653 / 1.875`，1.1.5 六次 `1.914 / 1.582 / 1.937 / 1.642 / 1.691 / 1.609`。两边的均值与抖动区间重叠，**未升版的基线自己也会越过 2ms 线**（上表第 5 轮、以及 1.1.5 早期一组 4.471 ms）。同机存在大量并行构建的 worktree，该用例是单次 1000 tick 的墙钟测量、无预热隔离，2ms 阈值贴着实测均值（约 1.7 ms），余量只有 15% 左右，跑红是环境噪声。

结论：**该用例在 1.1.5 上同样会红**，不是 1.1.6 引入的行为回归。治本要让用例做多轮取中位数或放宽阈值，属于性能用例改造，不在本工单「只改依赖与版本钉」的范围内，留作后续。

## 没做 / 注意事项

- 按纪律没起客户端、没申请视觉槽；1.1.6 的输入桥自愈行为（鼠标/键盘回填）只依赖单测与构建验证，真机手感未验。
- 仓库当前分支没有 `GATES.md`（项目 `CLAUDE.md` 引用了它，但文件不在本检出内），因此本工单未追加门禁条目。
- 依赖解析确认走本地 `~/.m2/repository/com/yumo233/yumoai/1.1.6/yumoai-1.1.6.jar`（54884908 字节，与本工单给的一致）。
