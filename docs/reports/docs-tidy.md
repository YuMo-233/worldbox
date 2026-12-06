# 文档归位交付报告（世界盒子 / yumoai / mc-ai-scaffold）

日期：2026-12-06。范围：三仓的报告全部搬进 `docs/reports/` 并统一命名，引用只改路径字符串，README 只修事实错误；世界盒子另加调试提醒 hook 与项目级 CLAUDE.md。全程只提交、不合并，三仓各推一条 `docs-tidy` 分支。

## 1. 结果一览

| 仓库 | 检出位置 | 分支 | 提交 | 推 origin |
| --- | --- | --- | --- | --- |
| 世界盒子 | `C:/Users/Administrator/orca/workspaces/小游戏mod/porcupinefish` | `docs-tidy` | `4c7cb45 文档归位`、`64418fc 接调试提醒` | 是（`64418fc`） |
| yumoai | `D:/app/yumoai-docs-tidy`（worktree） | `docs-tidy` | `aa19172 文档归位` | 是（`aa19172`） |
| mc-ai-scaffold | `D:/app/mc-ai-scaffold-docs-tidy`（worktree） | `docs-tidy` | `a7b2d57 文档归位` | 是（`a7b2d57`） |

主检出 `D:/app/小游戏mod`（master `bd104fa`）、`D:/app/yumoai`（main `c283482`）、`D:/app/mc-ai-scaffold`（main `3f0784a`）都没动，工作树干净；两个临时工作树留着没删，方便合并前复核。

搬完后 `docs/reports` 的规模：世界盒子 34 份 md + `assets/`；yumoai 15 份；scaffold 12 份。三仓根目录都不再有 `REPORT*`。

## 2. 世界盒子：搬进 docs/reports 的 16 份

根目录 15 份：

| 原路径 | 新路径 |
| --- | --- |
| `REPORT-ci-game.md` | `docs/reports/ci-gametest.md` |
| `REPORT-heap.md` | `docs/reports/item72-heap-limit.md` |
| `REPORT-ink-look.md` | `docs/reports/sandbox-ink-look.md` |
| `REPORT-m2.md` | `docs/reports/m2-sim-core.md` |
| `REPORT-m3.md` | `docs/reports/m3-city-builder.md` |
| `REPORT-m3b-look.md` | `docs/reports/m3b-city-look.md` |
| `REPORT-m3b.md` | `docs/reports/m3b-city-rebuild.md` |
| `REPORT-m4.md` | `docs/reports/m4-render-hud.md` |
| `REPORT-m5.md` | `docs/reports/m5-god-tools.md` |
| `REPORT-m6.md` | `docs/reports/m6-three-kingdoms.md` |
| `REPORT-m6b.md` | `docs/reports/m6b-war-ignition.md` |
| `REPORT-mesh.md` | `docs/reports/far-mesh-v1.md` |
| `REPORT-perfmods.md` | `docs/reports/perf-mods.md` |
| `REPORT-pop-cap.md` | `docs/reports/population-cap.md` |
| `REPORT-voxel-far.md` | `docs/reports/far-voxel-v2.md` |

`docs/` 里还有一份：`docs/REPORT-view-state.md` → `docs/reports/item68-view-state.md`。

## 3. 世界盒子：docs/reports 里改名的 12 份

| 原文件名 | 新文件名 |
| --- | --- |
| `item-nameplate-readability.md` | `item91-nameplate.md` |
| `item-territory-display.md` | `item86-territory-display.md` |
| `travel-commands.md` | `item67-travel-commands.md` |
| `playability-batch1.md` | `item97-playability-batch1.md` |
| `worldbox-alliance-bonus-combat-report.md` | `alliance-bonus-combat.md` |
| `worldbox-city-policy-report.md` | `city-policy.md` |
| `worldbox-diplomacy-batch1-report.md` | `diplomacy-batch1.md` |
| `worldbox-game-framework-2-report.md` | `game-framework-2.md` |
| `worldbox-diplomacy-research.md` | `diplomacy-research.md` |
| `worldbox-mechanics-research.md` | `mechanics-research.md` |
| `worldbox-units-research.md` | `units-research.md` |
| `worldbox-visuals-research.md` | `visuals-research.md` |

不动的 7 份：`item64-ortho-camera.md`、`item65-aui-hud-nameplate.md`、`item69-pixel-sprites.md`、`item107-gate-honesty.md`、`item109-rebuild-deadlock.md`、`gametest-isolation.md`、`assets/`。

## 4. 世界盒子：ADR 撞号

`docs/adr` 施工前最大号是 `0018`，两份撞号按最大号顺延：

| 原 | 新 | 标题同步 |
| --- | --- | --- |
| `0008-population-capacity.md` | `0019-population-capacity.md` | `# ADR 0019 · 人口用 logistic 增长 + 承载上限，粮库按 30 天封顶` |
| `0011-war-ignition.md` | `0020-war-ignition.md` | `# ADR 0020 · 三国开局怎么才会真的打起来：不对称开局 + 紧张门槛 1.4` |

撞号的另一头没动：`0008-ocean-and-lod-seam.md`、`0011-orthographic-sandbox-camera.md`。现在 `docs/adr` 是 0001–0020 连号、无重号。裸写不带 `.md` 的写法（`worldbox-mechanics-research.md:198` 里那句「ADR 0008-population-capacity」）也一起换成了新编号。

## 5. 引用同步

只改路径字符串，不动句子结构和结论。世界盒子一次提交里 25 个文件、55 处替换，覆盖：

- `GATES.md`（12 处）、`docs/adr/0015-war-visuals.md`、`docs/adr/0018-resident-individuals.md`、`docs/adr/0020-war-ignition.md`
- `docs/reports/` 内部互引（`item72-heap-limit.md`、`item86-territory-display.md`、`m3b-city-look.md`、`population-cap.md`、`m6b-war-ignition.md`、`perf-mods.md`、`units-research.md` 等）
- `specs/` 六份工单（`worldbox-m3-city-builder.md`、`worldbox-m3b-city-rebuild.md`、`worldbox-m4-render-hud.md`、`worldbox-m5-god-tools.md`、`worldbox-m6-three-kingdoms.md`、`worldbox-residents-a1.md`）
- 4 个 Java 的注释路径：`src/main/java/com/yumo233/worldbox/far/FarTerrainRasterizer.java`、`client/ui/TerritoryBeam.java`、`client/ui/TerritoryClaim.java`、`sim/AllianceBonuses.java`

yumoai 命中 4 个文件（`GATES.md` 5 处、`README.md`、`docs/debug_md/yumoai_debug.md` 4 处、`docs/reports/vision-mmproj.md`）；scaffold 命中 7 个文件（`GATES.md` 5 处，含把 `D:/app/yumoai/REPORT-item57.md` 改成 `D:/app/yumoai/docs/reports/item57-aui-input.md`；`docs/reports/channel-fixes.md`、`mcgate-no-multi-client.md`、`mcgate-vendored.md`、`perf-mods.md`、`v3-expose.md`；`src/main/java/com/yumo233/aiscaffold/builtin/DiscoveryFunctions.java` 注释）。

刻意**没**改的非路径文字：报告的 H1 里留着旧名当历史标记，例如 `docs/reports/ci-gametest.md` 首行仍是「# GameTest 上 GitHub Actions（REPORT-ci-game）」、`docs/reports/perf-mods.md` 首行仍是「# 开发者性能模组档（REPORT-perfmods）」；`docs/reports/item97-playability-batch1.md` 里的分支名 `playability-batch1` 是分支不是文件，保持原样。

## 6. README

世界盒子只改四处事实错误：

1. 「拉远看，远景是程序化生成的光滑 3D 地形网格」→ 远景已是体素地形（一格一块）＋像素风着色，建筑与树是立着的像素精灵。
2. 「棋盘之外是黑虚空」→ 盘外是一圈海（回字形，不铺到棋盘底下）。
3. 路线图 M4 / M5 / M6 三行 `[ ]` → `[x]`。
4. 「神级干预（开发中）」去掉「（开发中）」。

yumoai 的 README 有两处版本号事实错误：`yumoai-1.0.2.jar` 和依赖坐标 `com.yumo233:yumoai:1.0.2` 都更正为 `1.1.1`（依据 `gradle.properties` 第 37 行 `mod_version=1.1.1`）；`GATES.md` 里历史读数中的 `1.0.2` 是当时实测值，没动。scaffold README 核对后没发现事实错误（端口 25599 与 `src/main/java/com/yumo233/aiscaffold/config/ScaffoldConfig.java:43` 一致、`bin/mcgate.cmd` 存在），未改。

## 7. 世界盒子：调试提醒 hook 与项目 CLAUDE.md

新增三个文件（yumoai / scaffold 不装）：

- `.claude/hooks/debug-hint/remind.sh`、`reset.sh`：照 `D:/app/YuMoBox/.claude/hooks/debug-hint/` 的结构改。触发正则 `\bmcadb\b|\bmcgate\b|/api/(call|clientcommand|instances|state)|client\.(tap|key|text|swipe|createWorld|enterWorld|leaveWorld)`；构建/测试命令不提醒；同一 `session_id` 15 分钟（900 秒）节流，首次给完整提醒、窗口内静默、过热给一句短的；`reset.sh` 在压缩后清标记。标记文件前缀 `worldbox-debug-hint-`，两脚本索引模式 `100755`。
- `.claude/settings.json`：`PreToolUse`（matcher `Bash`）→ `remind.sh`，`PostCompact` → `reset.sh`，`timeout` 都是 10 秒。
- 根 `CLAUDE.md`：68 行、4 个二级标题（硬规则 / 知识入口 / 验证与调试入口 / 文档与记忆同步规则），结构照 `D:/app/YuMoBox/CLAUDE.md`，内容换成 WorldBox 说法（GATES 为准、同时只允许一个客户端实例、截图只进 `docs/debug_shots/`、ADR 取最大号 +1、事实三级分档、冲突处理）。

## 8. yumoai / scaffold 的硬链接

两仓的调试地图是同一份文件：

1. `D:/app/yumoai-docs-tidy/docs/reports/debug-map.md`（由根目录 `REPORT-debugmap.md` 搬入），第 1 行插入说明行，原 H1 保留在第 3 行。
2. `D:/app/mc-ai-scaffold-docs-tidy/docs/reports/debug-map.md` 用 `ln` 指向前一份，`stat -c %i` 两边都是 `65302194596993898`，`diff -q` 输出 `SAME`。

说明行原文：`> 同一份报告，yumoai 与 mc-ai-scaffold 各存一份（硬链接）；改一边必须同步另一边，验收跑 diff 确认。`

注意：硬链接建在两个临时工作树之间。主检出的 `D:/app/yumoai/docs/reports/debug-map.md` 要等 `docs-tidy` 合入 `main` 才出现，届时需在主检出里重建同一条硬链接（工单 §5 已写明）。

## 9. scaffold 的 12 份搬移

`REPORT.md`→`docs/reports/v1-implementation.md`；`REPORT-activity-stamp`→`activity-stamp.md`；`REPORT-channel-fixes`→`channel-fixes.md`；`REPORT-debugmap`→`debug-map.md`（硬链接）；`REPORT-mcadb-launch`→`mcadb-launch.md`；`REPORT-mcgate-no-multi-client`→`mcgate-no-multi-client.md`；`REPORT-mcgate-vendored`→`mcgate-vendored.md`；`REPORT-mouse-takeover`→`mouse-takeover.md`；`REPORT-perfmods`→`perf-mods.md`；`REPORT-v2-discovery`→`v2-discovery.md`；`REPORT-v3-expose`→`v3-expose.md`；`REPORT-v4-mcadb`→`v4-mcadb.md`。yumoai 的 14 份同理：`REPORT-ci.md`→`ci-non-gui.md`、`REPORT-idle`→`item72-idle-stop.md`、`REPORT-item57`→`item57-aui-input.md`、`REPORT-item66`→`item66-node-failover.md`，其余按报告本名去掉 `REPORT-` 前缀。

## 10. 断链扫描

扫描口径：全仓 `.md` / `.java`，认 `specs/*.md`、`docs/reports/*.md`、`docs/adr/*.md` 三类相对路径与 `X:/…` / `/…` 绝对路径，逐个 `test -e`。

| 仓库 | docs-tidy | 主干基线 | 新增断链 |
| --- | --- | --- | --- |
| 世界盒子 | `refs=64 broken=10` | master `refs=53 broken=10` | 0 |
| yumoai | `refs=12 broken=2` | main `refs=5 broken=2` | 0 |
| scaffold | `refs=8 broken=1` | main `refs=1 broken=0` | 1（见下） |

- 世界盒子那 10 条是既有断链：5 份工单从来没入库（`specs/dev-perf-sentinel.md`、`specs/worldbox-m3b-look.md`、`specs/aiscaffold-client-v1.md`、`specs/worldbox-nameplate-readability.md`、`specs/worldbox-sim-api.md`，正文在 `C:/Users/Administrator/.orca/bots/bot/specs/`），5 份报告只存在于其它分支（`item64-sandbox-controls.md`、`item104-war-visuals.md`、`item110-residents-a1.md`、`item114-sandbox-controls-v2.md`、`item115-transition-fade.md`）。
- yumoai 那 2 条同理：`specs/yumoai-node-failover.md`、`specs/yumoai-ci-e2e-llama.md`，主干的 `specs/` 只有 `yumoai-hardware-preset.md` 与 `yumoai-node-sharing.md`。
- scaffold 那 1 条是 `GATES.md:533` 的绝对路径 `D:/app/yumoai/docs/reports/item57-aui-input.md`：原来写的是 `D:/app/yumoai/REPORT-item57.md`（当时存在），改名后要等 yumoai 主检出切到 `docs-tidy` 才通。yumoai 合并后立刻归零。
- 扫描器的一个坑：先用的正则会把 `C:/Users/.../bot/specs/worldbox-population-cap.md` 这种绝对路径截尾成相对路径，误报成断链；加了「左边界不能是路径字符」的负向后顾（`(?<![A-Za-z0-9._\/-])`）后误报消失，上表是修正后的数字。

## 11. 门禁实测（G165 ~ G178 / G14 ~ G27 / G46 ~ G59）

三仓门禁条文相同，只换编号，已追加到各自 `GATES.md` 末尾，每条都带当次实际输出。关键读数：

- G165：worldbox `docs-tidy` / 空 / `64418fc 接调试提醒`；yumoai `docs-tidy` / 空 / `aa19172 文档归位`；scaffold `docs-tidy` / 空 / `a7b2d57 文档归位`。
- G166：根目录 md 分别是 `CLAUDE.md CONTEXT.md GATES.md README.md` / `CONTEXT.md GATES.md README.md` / `GATES.md README.md`。
- G167：映射表逐条 `test -f` 全 OK（34 / 15 / 12 条）；`ls docs/reports | grep -E '^(REPORT|worldbox-)'` 三仓无输出；`find docs/reports -name '*report*'` 只回显目录自身 `docs/reports`（目录名带 reports），无文件命中。
- G168：`refs=64 broken=10` / `refs=12 broken=2` / `refs=8 broken=1`，新增断链 0（明细见第 10 节）。
- G169：`ls docs/adr | cut -c1-4 | sort | uniq -d` 三仓空；旧编号 `0008-population-capacity` / `0011-war-ignition` 三仓 0 命中。
- G170：`grep -rn "REPORT-" src` 三仓 0 命中。
- G171：`BUILD SUCCESSFUL in 55s`（7 tasks executed）；`build/libs/worldbox-1.0.0.jar` 894925 字节；`worldbox.mixins.json` 计数 `1`。
- G172：hook 五条命令 —— `mcadb devices` 首触发输出完整提醒（`{"hookSpecificOutput":{"hookEventName":"PreToolUse","additionalContext":"⚠ 这看起来是要操作 Minecraft 实例。…"}}`）；随后 `mcgate.cmd status` 与 `./gradlew build` 在 15 分钟窗口内都没有输出；`reset.sh` 后 `mcadb devices` 又给完整提醒，且与第一条逐字相同。
- G173：`grep -c '"PreToolUse"\|"PostCompact"' .claude/settings.json` = `2`；`100755 b80195c43313ad865090144819d5d2f47ddb0f35 0	.claude/hooks/debug-hint/remind.sh`。
- G174：二级标题 `4` 个；关键词命中 `docs/debug_md/INDEX.md=2 GATES.md=3 docs/adr/=3 docs/reports/=3 docs/debug_shots/=1 硬规则=1 事实分级=1 冲突=4`；`68` 行。
- G175：两路径 inode 都是 `65302194596993898`，`diff -q` 打 `SAME`，首行含「硬链接」。
- G176：`光滑 3D 地形网格|黑虚空|开发中` 0 命中；`- [x] M[456]` 计数 `3`。
- G177：worldbox `48 files changed, 210 insertions(+), 60 deletions(-)`；yumoai `18 files changed, 15 insertions(+), 13 deletions(-)`；scaffold `14 files changed, 16 insertions(+), 14 deletions(-)`。只有 `.md`、`.claude/`、`CLAUDE.md` 和仅注释变化的 Java；`build.gradle`、`.github/` 未动。
- G178：`git rev-parse docs-tidy origin/docs-tidy` 三仓两行同哈希。

## 12. 收尾重扫

施工期间没有其它会话往三仓主干塞新报告：`git fetch origin` 后 origin/master 仍是 `bd104fa`，根目录还是那 15 份按表搬；yumoai 的 origin/main（`846ab63`）已经在本地 main（`c283482`）的历史里、没有新提交；scaffold main 就在 `3f0784a`（协调者指认的最新主干）上，`origin/main` 与它相同，无需先合并。三仓根目录 `REPORT*` 数量仍是 15 / 14 / 12，与映射表一一对应，没有漏搬的。

## 13. 没做的事和原因

- 不合并、不开 PR：本单只提交加推送。
- 没起游戏、没占 mcgate、没截图：本单是文档归位，构建已经能证明 jar 完好。
- 没在主检出里重建硬链接：yumoai / scaffold 主检出的 `docs/reports/` 还不存在，等 `docs-tidy` 合入后再建。
- 没修既有断链：那 12 条指向的是没入库的工单和其它分支的报告，属于内容缺失，不是路径问题，改了也还是断。

## 14. 合并后要补的手续

1. 三仓合入 `docs-tidy` 后，在 `D:/app/yumoai` 与 `D:/app/mc-ai-scaffold` 主检出里重建 `docs/reports/debug-map.md` 硬链接（`git rm` 掉文件后 `ln` 一份）。
2. 复核 `D:/app/mc-ai-scaffold/GATES.md:533` 的绝对路径能打开——yumoai 一合并就通。
3. 两个临时工作树 `D:/app/yumoai-docs-tidy`、`D:/app/mc-ai-scaffold-docs-tidy` 确认没用了再 `git worktree remove`。
