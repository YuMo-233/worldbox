# NOTICE：ArchiGenX（Shaded 进 WorldBox 的 gen 核心）

WorldBox（本仓库）经 **Item 529 落地**把 ArchiGenX 的 AI 房屋生成核心（`com/archigenx/gen/**`）
**shade 进发布 jar**，`neoforge.mods.toml` 不再声明 ArchiGenX 依赖（专用服务器免前置，
客户端装原版 jar 时才需要）。运行时只读离线预烘焙的房屋蓝图（`Generator.blueprint` 的
输出已固化为资源 JSON），**零 ONNX 推理**。本文件是分发时的许可声明与下载取证。

## 许可

ArchiGenX 上游在其 `neoforge.mods.toml` 元数据里声明 **`license = "MIT"`**（作者 ArchiGenX，
CurseForge 项目页 https://www.curseforge.com/minecraft/mc-mods/archigenx）。上游 jar 内未附带
LICENSE 文本文件，本仓库以该元数据声明为许可依据。

## 分发形态：gen 核心 Shaded + 离线预烘焙（Item 529）

- **shade**：build.gradle 的 `tasks.named('jar')` 只从剥壳 jar 抽取 `com/archigenx/gen/**`
  打进发布 jar（不整包 jarJar，避免原 mod 的 `META-INF/neoforge.mods.toml` 造成 modId 重复）。
  开发/GameTest 运行期仍走 `localRuntime` 的剥壳 jar（`ArchigenxOnnxProbeGameTest` 直接调用
  Generator 验证 ONNX 链路需要它），发行包则只含本 jar 内的 shaded 类。
- **离线预烘焙**：`tools/ArchigenxBake.java`（`./gradlew bakeArchigenxBlueprints`，云端专用）
  对 `BlueprintSeeds.all()`（容量取 `CityPlots.HOUSE_CAP`，单一事实源）逐 (tier,index) 跑
  `Generator.blueprint`，Gson 确定性序列化落 `src/main/resources/data/worldbox/archigenx-blueprints/`，
  运行时由 `BlueprintStore` 只读，缺失才回退在线 ONNX。确定性门禁：CI `prebake-blueprints`
  两次烘焙字节一致，`prebake-gate` 仓库内产物与重烘焙逐字节比对 + `verify_archigenx_blueprints.py`
  清单校验（sha256/字节数/JSON 非空）。

### FQN 撞包风险（明确不 relocate）

gen 包 56 个类、0 处 FML 依赖、纯 Java。**未做 FQN 重定位**：重定位需要 ASM 改写全部类引用，
风险与维护成本高于收益。客户端同时装原版 ArchiGenX 时，`com.archigenx.gen.*` 出现两份
class 定义，由 classloader 二选一，去重行为不可控——本仓库以「专用服务器不装原版、客户端
装了原版也只取一份」的运行形态接受该风险，如实记录于此，**不做隐藏、不做规避承诺**。

## 分发形态：剥除重打包 jar

WorldBox 发布包里分发的是**剥除重打包版** `archigenx-1.7.0-release-mc1.21.1-neoforge-stripped.jar`：
上游 jar 自带的 `ai/onnxruntime/`（77 个 class + 各平台 native 库）被整段剥除，重打包时
**不加任何新代码、不改任何原有条目内容**，并复用 worldbox 已发布的
[yumoai](https://github.com/YuMo-233/yumoai)（同为 MIT）里那份打包完整的 `onnxruntime`
（com.microsoft.onnxruntime 1.22.0，含 Windows / Linux / macOS native）。两个 jar 同时
上架时原版会撞 JPMS 同包导出（JDK 25.0.2 下 `Exports-Package` 解析为
`java.lang.Object`），剥除后由 yumoai 提供类，冲突即解。

- 剥除脚本与断言：`scripts/repack_archigenx.py`（断言：产物无 `ai/onnxruntime/` 条目、
  ArchiGenX 自身条目数与剥除前一致、两次重打包字节一致）。
- 定案与背景：build.gradle 的 archigenx 段注释与 docs/reports/item-442-p0-api-notes.md
  （Item 442，A 方案：剥除 + 复用 yumoai 的 onnxruntime）。

## 下载取证

| 项 | 值 |
| --- | --- |
| 上游项目 | ArchiGenX（作者 ArchiGenX），https://www.curseforge.com/minecraft/mc-mods/archigenx |
| 上游文件 | 文件 id `10380578`，直链 https://mediafilez.forgecdn.net/files/10380/578/archigenx-1.7.0-release-mc1.21.1-neoforge.jar |
| 上游版本声明 | `1.7.0-release`（Minecraft 1.21.1 / NeoForge；ComparableVersion 下 release == 无后缀） |
| SHA-256 | `b595a99f62fcd573015ce70996085f9705ac28c3b746d8cfab983c8c3a81c055` |
| 大小 | 234,198,780 字节 |
| 锁定位置 | `scripts/fetch-archigenx.sh`（URL + SHA-256 + SIZE 三锁，升版走独立工单重验） |
| 获取日期 | 2026-12（首次接入 Item 442；重验与换件门禁 Item 447） |

## 一致性门禁（Item 447）

打包进 worldbox 资源目录 `src/main/resources/data/worldbox/archigenx-templates/` 的 5 份
模板（default/timber/brick/azalea/sand）与上游 jar 内 `data/archigenx/templates/` 的对应
条目逐字节一致：`tools/check_archigenx_templates.py`（静态）与
`ArchigenxTemplatePackGameTest`（运行时深度比对）双路把门；模板 schema 见
docs/archigenx-template-schema.md。换掉锁件 jar，这两条门禁与 fetch 脚本的 SHA-256 会一起红。
