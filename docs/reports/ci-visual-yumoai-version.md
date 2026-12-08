# 云端视觉断线修复：yumoai 版本改成单一事实源

## 结论

云端视觉（`.github/workflows/visual.yml`）恢复可用：run **48012990108** 全绿，判据 01/05/06 三组云端像素门禁
`exit=0`，与断线前最后一次成功轮 47877205922 的读数逐行一致。

根因不是渲染，是**版本号写了两份**：`ci/visual/scenario/worldbox/prep-yumoai.sh` 硬写 `YUMOAI_VERSION=1.1.2`，
`build.gradle:198` 早就是 `com.yumo233:yumoai:1.1.4`，prep 发布的永远是 1.1.2，云端冷缓存下 `1.1.4` 无处可寻：

```
Could not find com.yumo233:yumoai:1.1.4.
```

本机看不出来，是因为 `~/.m2` 里一直留着 1.1.4，只有云端空 m2 才会暴露。

## 规则（下次照这个来）

- **版本号只有一处**：`build.gradle` 的 `implementation "com.yumo233:yumoai:X.Y.Z"`。
  prep 脚本用 `grep -m1 -oE 'com\.yumo233:yumoai:[0-9]+\.[0-9]+\.[0-9]+' build.gradle` 抠，**不许再写死**。
- **ref 只有一处**：`.github/workflows/build.yml` 的 `YUMOAI_REF`（CI 构建检出的同一个提交）。
  prep 脚本默认从那里 `awk` 取，薄壳仍可用环境变量 `YUMOAI_REF` / `YUMOAI_VERSION` 覆盖。
- **对不上必须炸**，三处：抠不到版本 / 读不到 ref → `exit 1`；检出后比对 `yumoai-src/gradle.properties`
  的 `mod_version` 与 `build.gradle` 要求 → 不一致 `exit 1`（在构建前就炸，省 5 分钟）；
  `publishToMavenLocal` 后断言 `$HOME/.m2/repository/com/yumo233/yumoai/$YUMOAI_VERSION/*.jar` 真存在 → 没有 `exit 1`。

## 当前钉的提交

| 项 | 值 |
|---|---|
| yumoai ref | `f6ae195b08e170f0be8edf3f63e335a16477e633`（PR #13「计划正文再清洗」merge commit，`ahead_by=0 behind_by=7`，即 main 上的提交） |
| 该提交 `mod_version` | `1.1.4` |
| 与 `build.gradle` 坐标 | 一致（1.1.4） |
| 与 `build.yml` 的 `YUMOAI_REF` | 同一个值（脚本默认就取它） |

## 云端读数（run 48012990108，2026-12-08T07:42:46Z → 07:51:26Z，约 8 分 40 秒）

prep 步原文：

```
== 取 yumoai 源码 ==
   ref=f6ae195b08e170f0be8edf3f63e335a16477e633  version=1.1.4
BUILD SUCCESSFUL in 18s
-rw-r--r-- 1 runner runner 54857628 Dec  8 07:44 yumoai-1.1.4.jar
```

判据行原文（`gh run view 48012990108 --log`，已去 ANSI）：

```
-> 01-透视 exit=0
-> 02-正交 exit=0
-> 02b-正交只关hud exit=0
-> 05-透视重拍 exit=0
-> 06-透视关像素风 exit=0
-> 07-透视中距 exit=4
-> 08-透视近距 exit=4
-> 09-贴地低机位 exit=4
```

PASS 计数 **5**（01 / 02 / 02b / 05 / 06），RED 3（07 / 08 / 09）。

07/08/09 的 `exit=4` 是既有口径，不是本次回归：断线前最后一轮成功 47877205922 的这八行**逐行相同**。
按 `GATES.md` G258 与 `CLAUDE.md`：像素级门禁只认透视干净帧 01/05/06；02、09 退结构判据记「已知差异」；
07/08 只诊断；判据脚本本身 `exit 0`（只出数字不判红绿）。

## 改动清单

| 文件 | 改了什么 |
|---|---|
| `ci/visual/scenario/worldbox/prep-yumoai.sh` | 版本从 `build.gradle` 抠、ref 默认取 `build.yml` 的 `YUMOAI_REF`；加检出后版本比对与发布后 jar 断言；头注释写明「版本从 build.gradle 抠，不要写死」 |
| `.github/workflows/visual.yml` | 两条注释：yumoai 版本不在 workflow 里再钉一份 |
| `docs/debug_md/common_debug.md` | §7 环境基线里 `yumoai 1.1.2` → `1.1.4`（文档与代码冲突，以代码为准） |

## 已知遗留（不许当成本次问题）

- `.github/workflows/visual-spike.yml:47` 仍钉旧的 `f997189c…`（1.1.2）。它是 spike 存档，
  正式跑一律走 `visual.yml`，本次不动；哪天要重跑 spike 必须自己先改这一行。
- `YUMOAI_REF` 跨两个文件（`build.yml` 与 prep 脚本默认取它）已收敛成一处；但若有人改 `build.gradle`
  版本却不动 `build.yml` 的 ref，prep 会在检出后立刻炸并指名要改哪里 —— 这就是设计意图。

## 验证

- 本地沙箱（`.tmp-*`，不入库）四种路径都试过：缺 `build.gradle`、缺 `build.yml`、`YUMOAI_REF` 指旧的
  `f997189c…`（1.1.2）、默认参数完整跑 → 前三种按预期 `exit 1` 且文案正确，第四种 `publishToMavenLocal`
  成功产出 `yumoai-1.1.4.jar`（54857703 B）。
- 云端：run 48012990108（visual）`conclusion=success`；PR #33 的 build + game-test 均 SUCCESS。