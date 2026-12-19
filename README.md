# WorldBox · 世界盒子

把《WorldBox》式的上帝模拟搬进 Minecraft 的 NeoForge 模组。

一块浮在虚空里的立体沙盘悬在你面前：从高处俯视，几个王国在地面上自己长城、抢地、结盟、开战；你也可以飞近，看清每一块砖、每一面旗。你决定大方向，不去微操任何一个居民——这就是「世界盒子」。

- 游戏版本：Minecraft 1.21.1
- 模组加载器：NeoForge 21.1.268
- 运行环境：Java 21

## 这是什么

- **沙盘**：一整块悬浮在虚空中的棋盘（默认 1024×1024 格），棋盘外圈铺着一圈海（回字形，不铺到棋盘底下）。拉远看，远景是体素地形（一格一块），带像素风着色，一眼能看出山川、河流和疆域颜色，建筑与树是立着的像素精灵；飞近了，同一块地无缝变成真实的 Minecraft 方块——同一块地，两套画法。
- **上帝视角**：进沙盘即旁观者模式，像创造模式一样自由飞。`WASD` 移动、`空格` 上升、`Shift` 下降，滚轮调速，移动速度随缩放变化——飞得越高，一下就划过越远。
- **会自己生长的世界**：模拟核心独立于画面运转，管着天数、人口、粮食、城市、王国和军队。城市人口满了会自己盖房、扩墙；王国之间会起摩擦、宣战，军队自己行军、接战、攻城。
- **神级干预**：亲手升降地形、投放移民建立新城、对城市下扩张或攻击指令，指令立刻反映到世界与后续模拟里。

## 安装

1. 装好 **Minecraft 1.21.1 + NeoForge 21.1.268**（官方安装器即可，Java 21 交给启动器管）。
2. 下载 release 里的 zip 解开，把 `mods/` 里的 jar 全部丢进 `.minecraft/mods/`。表中的 ArchiGenX 不随 zip 提供，要单独下载后放进同一个目录：

   | jar | 是谁的 | 干什么 |
   | --- | --- | --- |
   | `worldbox-<版本>.jar` | 本项目 | 沙盘本体：模拟、建造、画面、指令 |
   | `yumoai-1.1.10.jar` | [yumoai](https://github.com/YuMo-233/yumoai) | 聊天面板、HUD、本地 AI 引擎；worldbox 只做接入 |
   | `ApricityUI-neoforge-1.21.1-1.3.2.jar` | [ApricityUI](https://maven.sighs.cc/) | HUD 的 HTML/CSS 渲染引擎 |
   | ArchiGenX（NeoForge 1.21.1 构建） | [ArchiGenX](https://www.curseforge.com/minecraft/mc-mods/archigenx/files/10380578) | worldbox 的必需依赖，客户端与服务端都要装 |

3. 客户端要装齐上表四个 jar：没有 worldbox 就没有沙盘；少了任一依赖，游戏会在加载阶段报错。

   > 版本别搞混：`ApricityUI-neoforge-1.21.1-1.3.2.jar` 里那个 `1.21.1` 是 **Minecraft 版本**，末尾的 `1.3.2` 才是 ApricityUI 的版本；本模组要的是 ApricityUI 1.3.2（NeoForge 1.21.1 构建）。

4. 启动游戏，进一个世界后执行 `/worldbox enter` 进入沙盘。

> 单人游戏直接装即可。联机时**服务端要装 `worldbox-<版本>.jar` 和 ArchiGenX**——`yumoai` 与 `ApricityUI` 在本模组的 `neoforge.mods.toml` 里都声明成 `side="CLIENT"`，专用服务端不装它们也能正常加载；但**每个客户端**都要装齐四个 jar。
>
> 没有显卡时 AI 参谋会降级（本地引擎不自启），联机各端装什么、要不要装显卡，细节看 [`INSTALL.md`](INSTALL.md)。

### 光影（Iris）兼容

装了 Iris + 光影包时，本模组会自动切到兼容模式：

- **光影包启用**：关闭远景 LOD、像素风、视界过渡、自绘精灵 / 纸片 / 点 / 生长动画，沙盘俯瞰改用原版方块地形（交给 Iris 受光与投影；此时俯瞰段不再隐藏真方块）。
- **光影包关闭**：自动恢复本模自绘，不需要重启客户端。
- 检测只读 `IrisApi.isShaderPackInUse()`，每 20 tick 刷新；未装 Iris 或接口异常时回落普通模式。客户端日志关键字 `[iris-compat]`。
- 推荐 Iris `1.8.14-beta.1+1.21.1-neoforge` + Sodium `0.8.13`（与构建依赖一致）；CI 用 `MakeUp-UltraFast-9.6b` 做结构烟测，完整光影包验收在本机另做。
- `allowUnknownShaders=true` 只是旧版的临时观察项，不推荐日常使用：它只让自建 shader 画出来，自绘层仍不参与光影光照 / 阴影。

## 玩法与指令

### 界面入口

- **按 J** 打开「对局设置」（键位可在「按键设置 → 世界盒子」里改）：世界大小、开局人口、这局打多久、游戏速度、野外部落、上帝工具六张卡，下面还有一行「本局时长」读数——按当前速度把这局折成「多少年（多少天）· 约多少分钟」，改速度它跟着变。
- **画面开关**：`/worldbox ui <hud|labels|territory|armies|panel|log> on|off`。Item 414 起左侧旧选择面板 `#panel` 已退役，全屏只有右上角一套 `#selpanel`，`panel` 开关现在**只控制右上角 `#selpanel`**（选中城市/军队时那块信息面板；`off` 时整块不画）。
- **状态条下方的控制条**：直接点 `暂停 / 1× / 2× / 4× / 8×` 改流速，不必再连点循环芯片；`+1 年` 一次推进 360 天（界面口径 1 年 = 360 天，与设置页时长卡同一把尺）；右边常驻「剩 X 天（约 Y 分钟）」。鼠标压在哪一格上，最后会出现一句这格的说明。

所有指令以 `/worldbox` 开头，需要权限等级 2（单人开作弊 / 服务器 OP）。进游戏敲 `/worldbox help` 就能看到下面这些玩法指令；画面调试那一支收在 `/worldbox debug` 下，不出现在帮助里。

### 进出沙盘

| 指令 | 作用 |
| --- | --- |
| `/worldbox enter` | 传送到沙盘棋盘中心上方，进入上帝视角；会记住你原来的位置 |
| `/worldbox leave` | 离开沙盘，回到进入前的位置与游戏模式 |
| `/worldbox god on\|off` | 开关上帝视角（旁观者 / 创造模式并落到地面） |
| `/worldbox info` | 查看沙盘尺寸与当前坐标 |

### 模拟世界

| 指令 | 作用 |
| --- | --- |
| `/worldbox sim info` | 第几天、速度、城/军/国数量、建城间距、行军速度 |
| `/worldbox sim tick <天数>` | 立刻推进 N 天（1–1000），暂停时也能推 |
| `/worldbox sim speed <0\|1\|2\|4>` | 时间流速；0 = 暂停 |
| `/worldbox sim city list` | 列出所有城市与其人口、粮食、军队等状态 |
| `/worldbox sim city found <x> <z>` | 在指定坐标建一座新城（走正常建城校验） |
| `/worldbox sim attack <from> <to>` | 命令 `from` 城出兵攻打 `to` 城 |
| `/worldbox sim march [格/天]` | 查看或设置军队每天行军几格 |

### 城市建造

模拟里的城市会由建造器逐块铺成真实方块（小屋、围墙、塔、农田），按时间预算分帧施工，不卡主线程。

| 指令 | 作用 |
| --- | --- |
| `/worldbox build status` | 建造器这一 tick 的账：跟踪城市数、排队方块、已铺格数 |
| `/worldbox build info <城市ID>` | 查看某座城算出来的布局规模（房/门/塔/田） |
| `/worldbox build flush [轮数]` | 把排队的方块一次铺完（调试 / 截图用） |
| `/worldbox build on\|off` | 强制开关建造器（沙盘里没人时也能铺） |
| `/worldbox build clear` | 把建造器铺过的方块全部还原 |

### 画面调试

| 指令 | 作用 |
| --- | --- |
| `/worldbox debug pixel on\|off` | 开关远景像素风着色 |
| `/worldbox debug pixel debug <0–4>` | 远景调试输出（原色 / 分类 / 抖动 / 分辨率） |
| `/worldbox debug pixel shade <min> <max>` | 标定受光系数映射窗口 |
| `/worldbox debug sprite on\|off\|info` | 开关像素精灵层，`info` 打逐帧耗时 |
| `/worldbox debug sprite debug <0–3>` | 精灵层调试输出 |
| `/worldbox debug sprite lift <格>` | 精灵离地高度（-1–4） |
| `/worldbox debug sprite minpx <像素>` | 精灵最小屏幕尺寸（0–64） |
| `/worldbox debug sprite nodepth on\|off` | 精灵是否忽略深度 |

## 配置

首次启动会生成 `config/worldbox-common.toml`，常用项：

- `sandbox.size`：沙盘边长（默认 1024，128–2048），只在新建世界时生效
- `sim.settleMinDistance`：新城之间最小间距（默认 100 格）
- `sim.aiPolities`：开局额外放置的 AI 王国数量（默认 2，0 = 只有玩家）
- `sim.startPopulation`：开局每国初始人口（默认 20）
- `sim.marchSpeedBlocksPerDay`：军队行军速度（默认 4 格/天）
- `build.tickBudgetMillis`：建造器每 tick 铺方块的时间预算（默认 8 ms）

## 路线图

- [x] M1 沙盘世界与上帝相机（浮空棋盘、远景网格、进出沙盘）
- [x] M2 模拟核心（人口、粮食、城市、王国、军队、战斗）
- [x] M3 城市建造器（模拟数字 → 真实方块，分帧施工）
- [x] M4 沙盘呈现与 HUD（疆域染色、城市标签、军队旗帜、选中信息）
- [x] M5 神级干预（升降地形、投放部落、下扩张/攻击指令）
- [x] M6 三国开局、选点流程与存档

## 从源码构建

需要 JDK 21。首次构建会下载 Minecraft / NeoForge 工件并反编译，耗时较长属正常现象。

```bash
bash scripts/fetch-archigenx.sh  # 下载并校验 ArchiGenX jar，放到 libs/
./gradlew build        # 编译打包 → build/libs/worldbox-1.0.0.jar
./gradlew runClient    # 启动带模组的客户端
./gradlew runServer    # 启动带模组的服务端
./gradlew runData      # 运行数据生成器
```

另外两个构建依赖从 Maven 解析：`com.yumo233:yumoai:1.1.10`（从 Maven Local 解析，需要先在 yumoai 工程执行 `publishToMavenLocal`）与 `com.sighs:ApricityUI-neoforge-1.21.1:1.3.2`（从 `maven.sighs.cc` 解析）。两者的版本与坐标都只写在 `build.gradle`，`ci/visual/scenario/worldbox/prep-yumoai.sh` 与 `.github/workflows/build.yml` 从那里抠，不要各处各写一份。

## 许可证

本项目采用 [Business Source License 1.1](LICENSE)。

源码可见，但**不是开源**：你可以免费游玩，也可以为个人或公开服务器、整合包平台修改与再分发（包括通过广告、捐赠、订阅或平台分成获得的收入）；但不能把本项目或其修改版当作独立付费产品出售或做成付费托管服务。每个版本自首次公开发布起满 **两个星期** 后，自动转为 **GPL-3.0-or-later**。

来自 NeoForge MDK 的模板文件仍按 [TEMPLATE_LICENSE.txt](TEMPLATE_LICENSE.txt) 的 MIT 许可。
