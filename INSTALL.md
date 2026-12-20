# WorldBox 安装说明

这份说明随发布件 zip 一起发。zip 解开后的目录长这样：

```
worldbox-<版本>/
  mods/
    worldbox-<版本>.jar
    yumoai-1.2.0.jar
    ApricityUI-neoforge-1.21.1-1.3.2.jar
    archigenx-1.7.0-release-mc1.21.1-neoforge-stripped.jar
  NOTICE-archigenx.md
  安装说明.md
  README.md
```

把 `mods/` 里的 jar 全部放进 `.minecraft/mods/` 即可。zip 里的 ArchiGenX 是本项目重打包过的剥除版
（去掉了它自带的 onnxruntime，改由 yumoai 提供，见 `NOTICE-archigenx.md`），
**不要**再去 CurseForge 另下一份原版换进去——两份 onnxruntime 会在加载阶段撞车。

## 1. 先准备环境

| 要装什么 | 版本 |
| --- | --- |
| Minecraft | 1.21.1 |
| NeoForge | 21.1.268 |
| Java | 21（用启动器自带的，官方安装器会自动配） |

显卡不是硬性要求。没有显卡照常能玩，只是 AI 参谋不自动开起来，详见第 4 节。

## 2. 客户端四个 jar，缺一不可

| jar | 是谁的 | 干什么 | 缺了会怎样 |
| --- | --- | --- | --- |
| `worldbox-<版本>.jar` | 本项目 | 沙盘：模拟、建造、画面、指令 | 连游戏功能都没有 |
| `yumoai-1.2.0.jar` | [yumoai](https://github.com/YuMo-233/yumoai) | 聊天面板、HUD、本地 AI 引擎 | 加载阶段就报依赖错误 |
| `ApricityUI-neoforge-1.21.1-1.3.2.jar` | [ApricityUI](https://maven.sighs.cc/repository/maven-public/) | HUD 的 HTML/CSS 渲染引擎 | 加载阶段就报依赖错误 |
| `archigenx-1.7.0-release-mc1.21.1-neoforge-stripped.jar` | [ArchiGenX](https://www.curseforge.com/minecraft/mc-mods/archigenx)（本项目重打包剥除版） | worldbox 的双端依赖：模板与房屋生成 | 加载阶段就报依赖错误 |

worldbox 的 `neoforge.mods.toml` 把 `yumoai`、`apricityui` 与 `archigenx` 都声明成**必需**（`type="required"`），
所以客户端少装任一依赖，游戏就不加载。

两个 jar 里的版本号别搞混：

- `yumoai-1.2.0.jar` 里的 `1.2.0` 是 yumoai 的版本；
- `ApricityUI-neoforge-1.21.1-1.3.2.jar` 里的 `1.21.1` 是 **Minecraft 版本**，末尾的 `1.3.2` 才是 ApricityUI 的版本。
  ApricityUI 按 Minecraft 版本分开构建，别拿别的 MC 版本下的同名 jar。

本模组要的是 **ApricityUI 1.3.2**（NeoForge 1.21.1 构建）与 **yumoai 1.2.0**。这两个版本号不需要你记：
发布件 zip 里的 jar 就是对的那两个，照原样放进 `mods/` 即可。

## 3. 联机时各端装什么

- **服务端（专用服务器）：装 `worldbox-<版本>.jar` 和 ArchiGenX 剥除版。**
  `yumoai` 与 `ApricityUI` 在 `neoforge.mods.toml` 里的声明都是 `side="CLIENT"`，
  专用服务器不装它们也能正常加载；worldbox 里所有用到它们的功能（AI 顾问、HUD）本来就只在客户端跑。
- **客户端：四个 jar 都要装。** 服务端没装不代表客户端可以省——客户端是依赖的强制方，
  少一个就加载失败。
- 进服后 `/worldbox` 系列指令需要权限等级 2：单人开作弊即可；多人游戏要 OP（房主自己）。

## 4. 没有显卡时，AI 参谋会降级

沙盘模拟、城市建造、画面渲染、指令系统**都不依赖 AI 参谋**，没有显卡（或是核显、跑不动本地模型）
照样能玩，世界盒子照样自己生长。

受影响的是 AI 顾问：它靠 yumoai 的本地引擎跑模型。yumoai 第一次启动时按本机硬件探测，
把结论写进 `config/yumoai-hardware.toml`。没认出显卡时日志会这样写：

```
[yumoai-ai] 首次硬件探测：没认出显卡，显存 0 MB（空闲 0 MB），内存 …，逻辑核 …，来源 none → 自动启动=false，共享=false，并发槽=1
```

`自动启动=false` 的意思是：**本地引擎不会自启，AI 参谋不自动可用。**
这不是报错，是刻意的降级——在一台没有 GPU 的机器上硬跑模型体验会很差，所以默认不启动。

想用 AI 参谋的话，两条路：

1. 进游戏后打开 yumoai 的设置页，把「引擎自动启动」打开（改完点保存）。
   引擎会用 CPU 跑模型，能用，就是慢。
2. 如果手上有别人已经跑起来的引擎节点，把它填进 yumoai 自己的配置
   （`config/yumoai-client.toml` 的 `[share]` 段），本机就不必跑模型了。细节看
   [yumoai 的 README](https://github.com/YuMo-233/yumoai)。

## 5. 常见问题

| 现象 | 原因 |
| --- | --- |
| 加载阶段报依赖错误 | 对照第 2、3 节检查本端的 jar 是否装齐，再核对依赖版本是否符合要求 |
| HUD 一片空白、按钮点不动 | ApricityUI 版本不对（本模组要求 1.3.2） |
| 装了却 `/worldbox enter` 没反应 | 指令需要权限等级 2，单人开作弊 / 服务器要 OP |
| AI 面板有、但问什么都不回 | 本地引擎没起来，见第 4 节 |

## 6. 升级与卸载

- 升级：把 `mods/` 里的 jar 换掉。worldbox 升版时 `yumoai`、`ApricityUI` 与 ArchiGenX 剥除版
  一起换，免得版本对不上。三个依赖的版本都由发布件 zip 带齐，按 zip 原样替换即可。
- 卸载：删掉 worldbox 的 jar。`yumoai` 与 `ApricityUI` 也可以一起删——它们离开 worldbox 没有别的用途。
