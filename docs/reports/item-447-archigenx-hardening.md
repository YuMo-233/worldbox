# Item 447：ArchiGenX 硬化（P3）—— 结构、门禁与压测

分支：`YuMo-233/item447-archigenx`（只开 PR，不合 master）。
关联：Item 442（P0 接入 + JPMS 剥除）、Item 445、PR #289（P2）。

## 1. 本单做了什么

1. **模板库打包**（决定：打包，理由见 `docs/adr/0029-archigenx-template-packaging.md`）：
   - 锁件 jar 的 5 份模板 + index 复制进 `src/main/resources/data/worldbox/archigenx-templates/`；
   - `WorldboxTemplates` 用 `BuildingTemplate(String, JsonObject)` 公开构造器装载，装载即 schema 校验；
   - `ArchigenxHouses` 从 `BuildingTemplate.byId` 换成 `WorldboxTemplates.byId`（DEFAULT 兜底保留）；
   - schema 与材料集约定：`docs/archigenx-template-schema.md`。
2. **一致性双门禁**：
   - 静态（无 JVM）：`tools/check_archigenx_templates.py`，build job 逐字节比对打包副本与锁件 jar 条目 + schema 校验；
   - 运行时：`ArchigenxTemplatePackGameTest`，判据 4 条（index=锁件 5 份、schema 完整、打包副本与锁件深度相等、每份真跑出块）。
3. **硬依赖固化**：
   - `neoforge.mods.toml` 版本锁从 `[1.7.0,)` 收紧为 `[1.7.0,1.7.1)`（钉死 1.7.0，升版走 fetch 脚本三锁重验）；
   - 锁件本身仍由 `scripts/fetch-archigenx.sh` 的 URL + SHA-256 + SIZE 三锁把门。
4. **性能压测**：`ArchigenxBench`（`src/main/java/com/yumo233/worldbox/tools/`）+ `./gradlew archigenxBench`，
   CI 新增 `perf-bench` job（needs: build）。
5. **发布物**：release zip 增加 `mods/archigenx-*-stripped.jar` 与 `NOTICE-archigenx.md`
   （MIT 声明 + 下载取证 + 剥除重打包说明），断言从「恰好 3 个 jar」改为「恰好 4 个 jar」。

## 2. 压测（读数必须真实，只认 CI）

命令：`./gradlew archigenxBench --console=plain`（GitHub Actions `perf-bench` job）。
固定参数：seed_base=20261221、批量 n=32、cell=1.0、打包模板轮转、`-Xmx4g`。
口径：coldstart = `OrtEnvironment.getEnvironment()`（native 加载 + 环境创建）；
first_blueprint = 首次 `Generator.blueprint`（129 MB 模型装载 + 首次推理）；
batch = n 栋 `blueprint + plan`（落块前的全部计算；逐格 previewState/落块由 game-test 覆盖，不计入）。

| 指标 | 读数 |
| --- | --- |
| ONNX 冷启动 | **156 ms**（`OrtEnvironment(name=ort-java, ... version=1.22.0)`） |
| 首次 blueprint | **4370 ms**（blueprint_len=43，含 129 MB 模型装载 + 首次推理） |
| 批量 32 栋 平均/中位/最小/最大 | **2153.0 / 2181 / 1303 / 3221 ms**（total 68896 ms） |
| 方块总数/平均 | **20752 / 648.5**（逐栋 444–923 块，无 0 块） |
| CI run | [perf-bench job](https://github.com/YuMo-233/worldbox/actions/runs/50660656184)（job 156323063041） |

原始日志（CI 控制台 `BENCH` 行，逐字抄）：

```
BENCH start: seed_base=20261221 n=32 cell=1.0
BENCH phase=coldstart ms=156 ort=OrtEnvironment(name=ort-java,logLevel=ORT_LOGGING_LEVEL_WARNING,version=1.22.0)
BENCH phase=first_blueprint ms=4370 blueprint_len=43
BENCH summary n=32 total_ms=68896 avg_ms=2153.0 median_ms=2181 min_ms=1303 max_ms=3221 blocks_total=20752 blocks_avg=648.5
BENCH RESULT PASS
```

## 3. 门禁读数

| 门禁 | 结果 | 链接/读数 |
| --- | --- | --- |
| build（含模板一致性门禁） | **通过** | [run 50660656184](https://github.com/YuMo-233/worldbox/actions/runs/50660656184) job `build` success；模板一致性门禁在 game-test 内断言，见下两行 |
| game-test 512 | **通过** | `All 220 required tests passed :)`（11.62 分钟）；模板判据 `==== template pack 判据全过：5 份打包模板与锁件一致且真跑出块 ====`，逐份 PASS：azalea 699 / brick 822 / default 518 / sand 531 / timber 464 块 |
| game-test 1024 | **通过** | 同一 run 的 `game-test (sandbox=1024)` success；模板判据同样 5 份全过、整档零 FAIL |
| archigenx-api | **通过** | 同一 run 的 `导出 ArchiGenX API 签名（javap）` success（签名导出，锁件 API 与代码引用一致） |
| perf-bench | **通过** | `BENCH RESULT PASS`（n=32 total 68896 ms，见第 2 节） |
| visual（worldbox/three-cities seed 20261206） | **通过** | [run 50660814427](https://github.com/YuMo-233/worldbox/actions/runs/50660814427) `shot / visual-shot` success |
| release 验证（测试 tag → draft release 核验 → 清理） | **通过** | [run 50660801878](https://github.com/YuMo-233/worldbox/actions/runs/50660801878) success，22 步全过：处1 yumoai 坐标 1.2.0 / ApricityUI 1.3.2；处2 zip 内 `mods/` 恰好 4 个 jar（yumoai 1.2.0 唯一、ApricityUI 1.3.2、worldbox-99.0.1、恰好一个 archigenx-*-stripped.jar）+ `NOTICE-archigenx.md`；处3 README/安装说明 yumoai 全部 1.2.0、jar 名 yumoai-1.2.0.jar、ApricityUI 1.3.2。发布物已下载逐项核验：zip sha256 `3b14b9b11727241214b1b3ab50a89bdf76af062c91f1c1a73f4a2f27182c4f08`，内层 stripped jar sha256 `1eb813cc54818fdc…`（与 CI `[repack] 断言 A4` 一致），`ai/onnxruntime/` 条目数 **0**，5 份模板条目齐全。核验后 draft release 与测试 tag 已清理。 |

说明：512 档首轮曾出现 3 条与本次改动无关的抖动红（`guestOpenedActionRunsAndUnopenedStaysBlocked` 造不出平地、
`cityPlateRefreshStepStaysWithinBudget`、`cityPlateResendIsThrottledToFiveseconds` 节流判据），
日志伴随 `Can't keep up! Running 36800ms or 736 ticks behind` 的严重超载告警，属慢 runner 上的既有时序抖动，
对应问题在 master 之外的分支已有修复。重跑同一 commit 后 512 档全过（220/220），未修改任何用例或判据。


## 4. 复现

```bash
bash scripts/fetch-archigenx.sh                # 下载锁件 jar + 剥除重打包（SHA-256 自校）
python3 tools/check_archigenx_templates.py     # 模板库一致性门禁（静态）
python3 -X utf8 tools/check_archigenx_templates.py   # Windows 本地跑用 -X utf8（代码页坑）
./gradlew build --console=plain                # 编译 + 单测
./gradlew archigenxBench --console=plain       # 压测（云端 perf-bench job）
gh workflow run visual.yml --ref YuMo-233/item447-archigenx -f scene=worldbox/three-cities -f seed=20261206
gh workflow run release.yml --ref YuMo-233/item447-archigenx   # 测试版本号验证发布物
```

升锁件 jar 时：改 fetch 脚本四常量 → 重新复制模板 → 两条一致性门禁自动把门 → 更新 NOTICE-archigenx.md 取证表。
