# 0029 ArchiGenX 模板库打包进 worldbox

## 状态

已落地（Item 447 P3）：5 份模板 + index 打进 `src/main/resources/data/worldbox/archigenx-templates/`，
`WorldboxTemplates` 装载，`ArchigenxHouses` 改用打包库。

前置：Item 442（ArchiGenX 硬依赖 + onnxruntime JPMS 剥除，见 build.gradle archigenx 段注释、
docs/reports/item-442-p0-api-notes.md）、Item 447（本单硬化）。

## 1. 背景

ArchiGenX 1.7.0 自带 5 份房屋模板（default 3×4 / timber 4×5 / brick 5×11 / azalea 5×7 / sand 4×7，
roofStyle 全 hip），index 为 `["azalea","brick","default","sand","timber"]`。接入初期 worldbox
直接调 `BuildingTemplate.byId(id)` 消费 jar 自带模板库。两条路摆在面前：

- **运行时依赖**：继续 `BuildingTemplate.byId`，模板集永远等于锁件 jar 自带的那 5 份；
- **打包**：把 5 份模板 JSON 复制进本仓库资源，自建 `WorldboxTemplates` 装载，`byId` 换源。

## 2. 决定：打包，且与锁件字节级一致

把模板 JSON 复制进 worldbox 资源目录，用 `BuildingTemplate(String, JsonObject)` 公开构造器装载；
打包副本与锁件 jar 自带模板**逐字节一致**是硬门禁。

理由：

1. **模板集由 worldbox 自己版本化**。房屋风格是 worldbox 的产品决策（tier→模板映射、palette
   角色映射都在 worldbox 侧），模板库跟着锁件 jar 走，等于把产品面交给上游发版节奏。打包之后，
   未来「因地制宜」的自定义模板（森林/沙漠/雪原风格）有了落点：加资源、加门禁即可，
   不必等 ArchiGenX 发版，也不必再碰 `BuildingTemplate.byId` 这类上游内部 API。
2. **漂移从运行时事故变成 CI 硬门禁**。锁件 jar 被 SHA-256 锁死（fetch-archigenx.sh），jar 内模板
   不可能悄悄变；打包副本若偏离锁件，`tools/check_archigenx_templates.py`（静态、无 JVM，build job）
   与 `ArchigenxTemplatePackGameTest`（运行时深度比对 + schema 校验 + 真跑出块）当场红。
   运行时依赖方案里「jar 换了模板」要等玩家侧才暴露。
3. **构造器是公开 API，不碰上游内部面**。`BuildingTemplate(String, JsonObject)`、`validRoofStyle`
   都是 public；`byId` 依赖上游的静态注册表（refresh 时序），打包路线少一个隐性依赖。
4. **生成管线零改动**。`Generator.plan(JsonArray, Params, BuildingTemplate)` 收的就是
   `BuildingTemplate` 实例，打包对象与 jar 对象同构，`ArchigenxHouses` 只换取模板的源头。

## 3. 代价与边界

- 打包副本是 5 份静态 JSON（合计约 31 KB），升锁件 jar 时必须同步复制（脚本比对会拦住漏同步）。
- 自定义模板（非上游 5 份）允许存在于打包库，但 schema 校验与 index 顺序照样过门禁；
  「与锁件一致」的判据只覆盖锁件自带的 id。
- 压测与 GameTest 全部用打包模板跑，读数即玩家侧形态（见 perf-bench job 与
  docs/reports/item-447-archigenx-hardening.md）。

## 4. 备选与否决

- 运行时依赖 `BuildingTemplate.byId`：理由见 §2.1/2.2——模板集失控 + 漂移不可门禁化。
- 运行时从 jar 解压模板到磁盘再读：多一次 IO 与临时文件管理，且「打包副本 == jar 条目」的
  静态比对就没有落点了。
