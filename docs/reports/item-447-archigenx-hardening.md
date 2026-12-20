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
| ONNX 冷启动 | 待填（CI BENCH phase=coldstart） |
| 首次 blueprint | 待填（CI BENCH phase=first_blueprint） |
| 批量 32 栋 平均/中位/最小/最大 | 待填（CI BENCH summary） |
| 方块总数/平均 | 待填 |
| CI run | 待填（run 链接） |

## 3. 门禁读数

| 门禁 | 结果 | 链接/读数 |
| --- | --- | --- |
| build（含模板一致性门禁） | 待填 | 待填 |
| game-test 512 | 待填 | 待填 |
| game-test 1024 | 待填 | 待填 |
| archigenx-api | 待填 | 待填 |
| perf-bench | 待填 | 待填 |
| visual（worldbox/three-cities seed 20261206） | 待填 | 待填 |
| release 验证（测试 tag → draft release 核验 → 清理） | 待填 | 待填 |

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
