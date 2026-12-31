# 工单：世界盒子 HUD 换 AUI + 城市名牌改世界空间立体牌

基线：`master`（**等 #61 远景体素合入之后再开分支**）。分支命名 `YuMo/aui-hud-nameplate`。
前置阅读：`CONTEXT.md`（术语）、`docs/adr/0006-nameplate-and-aui-hud.md`（为什么这么做）、`specs/worldbox-m4-render-hud.md`（M4 原样，本单推翻它的第 2 条「城市人口牌」与 HUD 部分）。

Done means（主人原话）：「模组的所有 HUD 都用 AUI 做前端，3D 世界的城市信息改成类似原版文本展示实体的感觉，始终渲染成面向玩家，但不再无透视地显示在玩家屏幕上。」

---

## 一、硬约束

1. **AUI 依赖由本模组自己声明。** `build.gradle` 加 `implementation "com.sighs:ApricityUI-neoforge-1.21.1:1.3.2"`，`neoforge.mods.toml` 里把 `apricityui` 声明为 `type="required"`。**不要改 yumoai 的 `implementation` 为 `api`，不要做封装层。** 仓库地址 `https://maven.sighs.cc/repository/maven-public/` 已经配好了。
2. **服务端代码不许 import 客户端包。** 客户端专属类放 `com.yumo233.worldbox.client.ui`（和 `client.render`），跨端纯数据放 `com.yumo233.worldbox.net`（纯 Java，无 `net.minecraft`）。AUI 相关类只在客户端侧引用。
3. 不改 `sim` 包的模拟数学与既有断言。本单对 `sim` 只允许**加字段**（种族、玩家归属），不许改任何现有计算。
4. 测试必须 hermetic：不读 `run/config` 里的值，512 与 1024 两种沙盘尺寸都要绿。
5. **客户端画面问题自己跑起来看截图**，不许只靠读代码下结论。
6. 不许用 AUI 的 `WorldWindow` 挂城市名牌（理由见 ADR 0006）；不许用原版 `TextDisplay` 实体当名牌。

---

## 二、屏幕 HUD 换 AUI

### 2.1 页面

- 资源目录 `src/main/resources/worldbox/pages/`，启动时按 yumoai 的做法解压到 `<gameDir>/apricity/worldbox/`（版本文件 + 缺文件才复制，`.tmp` 原子替换，复制过就 `ClientLoader.reloadResources()`）。**AUI 只认 gameDir 下的页面，jar 里的页面必须先解压。**
- 用**非 persistent 平面文档**：`Document.create(path)`，不要 `createInWorld`、不要 `ApricityUI.createDocument`（后者 persistent，会叠在背包/暂停界面上还会挡鼠标）。
- **页面里不要写 `aui-mouse-events` meta。** AUI 默认不拦鼠标，HUD 才天然纯穿透。
- 页面骨架按「多 HUD 页面」搭：`/apricity/worldbox/hud/status.html`（顶部条）、`/apricity/worldbox/hud/selection.html`（左上选中面板）、`/apricity/worldbox/hud/hud.css`。以后加军队面板/事件通知只新增页面，不改这套加载器。
- **自己写一套 WorldBox 风 CSS**，不要用 AUI 自带的 `ore` 主题。

### 2.2 数据怎么进去

- **Java 直接改页面文字，不写 JS。** AUI 的脚本要 KubeJS（可选依赖），不碰。
- 每 tick 或快照变化时才更新，不要每帧重建文档。yumoai 的 `YumoAiUi.ensureHud` 是现成范例（`hudDoc.isActive()` 判断 + 只在 `getRefreshGeneration()` 变化时重写）。
- 顶部条文案保持现在的语义：`第 N 天 · 速度 x2 · 城 5 座 · 在外军队 2 支 · 下次推进 0.8s`；`speed == 0` 时显示「已暂停」。
- 选中面板字段保持不变：城 = 名称 / 王国 / 人口+粮食 / 兵力+幸福 / 科技+等级 / 城墙+疆域半径 / 坐标；军队 = 王国 / 兵力 / 出发城 / 目标城 / 行军 / 坐标；未选中时显示「未选中（左键点城/军队，Tab 切城）」。
- 数字前用图标（见 §2.4）。

### 2.3 显示规则

- 只在「沙盘维度 + 收到快照」时存在文档；退出沙盘/退出世界时 `removeDocument`。
- 打开背包或菜单时跟着隐起，关掉回来（非 persistent 平面文档的自然行为，别额外做）。
- **沙盘维度内原版 HUD 全隐**：物品栏、血条、护甲、经验、准星、聊天提示都不画。俯瞰段与近景段都一样。用一个 GUI 层在沙盘维度里 `cancel` 掉，别去改玩家的 `hideGui` 设置（会污染普通世界）。
- 旧的 `SandboxHud` 里手写 `graphics.drawString` 的两块**整块删掉**，只留一行兜底：AUI 页面解压失败或模板报错时，屏幕左上角画一行「界面加载失败，看日志」。不许保留两套并存。

### 2.4 图标

- 用 **Twemoji 开源 emoji 图集 PNG**（CC-BY 4.0，`NOTICE`/`LICENSES` 里署名）。放进 `src/main/resources/worldbox/textures/icons/`，随页面一起解压到 gameDir 供 HTML 的 `<img>` 引用。
- 需要的一套：👥人口 ⚔️兵力 🍞粮食 😊幸福 🔬科技 ⭐等级 🧱城墙 🗺️疆域（用地图，不要 📍）🧭坐标。
- **为什么必须是 PNG**：AUI 的 `GlyphCache.rasterize()` 一律 `setColor(WHITE)` 只存覆盖率 alpha、绘制端用顶点色染，字体天生单色；Java2D 在 Windows 上也不展开 COLR 彩色字体，实测所有系统 emoji 字体出来都是白色剪影。彩色 emoji 只能当贴图。
- **字体分工**：HUD 用 AUI 自带的平滑字体（微软雅黑）；名牌用原版点阵字（见 §3.4）。两套并存是有意的。

---

## 三、城市名牌改世界空间立体牌

### 3.1 总体

自己画世界空间的 billboard，**挂 `RenderLevelStageEvent`**，走真实 3D 深度。M4 的 `ArmyMarkerRenderer` 已经有现成范例（相机基向量现搭四边形 + `VanillaMeshUploader`），照着它的路子做。

删除 `CityLabelRenderer`（屏幕空间那版）整份。

### 3.2 范围与取舍

- **所有城都挂**，靠近大远小分主次。
- **军队也挂，且完全同款扁牌**——去掉现在的旗杆/旗面/脚下圈，改成和城市名牌一模一样的扁牌。旗上写「兵力 + 目标城名」（行军时「→ 霜谷堡」），驻守时不显目标。
- 同屏取舍：**正交段**只做「屏幕外剔除 + 按人口取前 120 块」，不设距离上限；**透视段**再加一道距离上限。超出不画，不做重叠避让（原版也是按人口排序取前 100）。

### 3.3 朝向（两套）

- **透视段（近景真方块与过渡期）**：牌面在世界里真实转向相机（真 billboard，边缘有透视、随视角歪）。
- **正交段（沙盘两级，90° 正俯）**：牌面**屏幕对齐**，正对屏幕、像一张 2D 地图上的字。正俯视下真 billboard 会把牌面转到水平、字看不清。

### 3.4 尺寸与字体

- 尺寸 = **屏幕占比打底 + 透视段距离再缩、封顶**：先按屏幕高度的一个固定比例定基准（飞多高都读得清），正交段不缩；透视段按距离再乘衰减并封顶。所有城牌子一样大，不分大小城。
- 字体用**原版点阵字**（`Minecraft#font`），纹理采样必须最近邻（原版 `RenderType.TEXT_INTENSITY` 就是 `blur=false`），放大保持硬边，不许出现模糊。
- 牌上的图标同样是 Twemoji PNG 四边形，不是字符。

### 3.5 牌面内容

- 底色：**王国色暗底**（同亮度 25%）+ 透明度 75% + 黑色渐变。
- **种族头像**：裁原版生物贴图的脸——人类用玩家皮肤头，僵尸/骷髅/灾厄村民用原版实体贴图裁脸。头像数据驱动（见 §4），加种族只需丢 json + 图。
- 两行字：第一行 `[头像] 城名 👥323`，第二行小字 `⚔️32`（兵力）。
- **首都**在头像上加皇冠角标；**选中的那座**加粗边框。
- 徽记：首都皇冠用原版贴图或自制 8×8 小图，随种族资源一起放。

### 3.6 遮挡

- **被山或房子完全挡住就完全不画**，一点虚影不留。
- 只有**选中的那座城**例外：直接画在最上层（穿透地形）。
- 透视段用方块射线（`level.clip`，参考 `WorldWindow.isOccluded` 的写法）；**正交段的远景不是真方块，方块射线挡不住，必须用高度图射线**（`FarTerrain` 那套高度数据）。
- 别每帧每块牌都跑射线：按牌的位置做一次粗筛（相机到牌连线分几段采样高度图/方块），并做帧间缓存。

---

## 四、种族数据（占位，不做野怪势力）

- `Polity` 加两个字段：`race`（字符串 key，默认 `"human"`）、`playerUuid`（可空，AI 王国留空）。**只加字段，不改任何现有计算，不生成任何野怪城。** 本单做完世界里还是只有人类王国——野怪头像做出来但暂时没有城用得上。
- 种族清单数据驱动：`src/main/resources/worldbox/races/*.json`，每个文件一个种族，运行时读（加种族 = 丢 json + 图，不改代码）。首批：`human` / `zombie` / `skeleton` / `pillager`。
- 头像来源：`human` 用玩家皮肤头（`playerUuid` 拉）；其余裁原版实体贴图的脸。
- **联盟拼图**：城市仍归一个王国，但如果它有**平等的同盟**（`Stance.ALLIANCE`，**不含附庸/殖民地**），牌上画所有同盟成员玩家的头像拼图，几个成员就拼几块、平分宽度。
- 现在 `SandboxSim` 只有单个 `playerPolityId`（仅单人），要做成多玩家映射才能拉多个皮肤。这是本单允许的唯一 `sim` 改动范围。

---

## 五、门禁（交活前必须自己跑一遍，把命令与输出贴回来）

1. `./gradlew build` 绿。
2. `./gradlew runGameTestServer` 绿，512 与 1024 两种尺寸都要过（既有断言一条不许改）。
3. 用 `D:/app/mc-adb/bin/mcadb.cmd launch --project "<本工区>" --port <空闲端口> --show-window` 启动客户端并**进游戏截图**：
   - 正交俯瞰全景：名牌是正对屏幕的 2D 感，字清楚，聚在山后的城被挡掉，选中的那座穿透显示。
   - 飞到近景 3D：名牌有体积感、会随视角歪，字体硬边不模糊。
   - 顶部条 + 左上选中面板是 AUI 渲染的（不是原版字体），挑一座城切换，面板内容跟着变。
   - 原版 HUD（物品栏/血条/准星）在沙盘维度里不出现。
   - 打开背包：AUI 面板隐起，关掉回来。
   - 截图存到 `docs/debug_shots/`，**只存盘：不许 `Read` 回看图片，也不要把图贴到 Item**（看图归监工）。交付时只列路径。
   - 验完用 `D:/app/mc-adb/bin/mcadb.cmd stop --project "<本工区>" --port <启动时的端口>` 停止客户端。
4. `/worldbox ui hud off|on` 之类的既有开关仍然有效。

## 六、交活时报告什么

- 改了哪些文件、删了哪些文件；
- 上面四条门禁的**实际命令与输出**（不许只写「已通过」）；
- 截图路径（不要贴图）；
- 没做到或做不动的，明说哪一条、为什么。
