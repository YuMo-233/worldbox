# 0004 渲染不硬依赖 Sodium，只留可选快路径

## 状态

已采纳（2026-12-04，主人提出「可以依赖 Sodium，它的渲染方法比自研高效」后讨论定稿）

## 背景

主人提出：Sodium 提供的一些渲染方法效率比我们自己写的要高，能不能直接依赖它。

先把事实摆齐（都查过源码/README，不是印象）：

- **Sodium 0.6.0 起官方支持 NeoForge**，仓库里有 `neoforge` 模块，Modrinth 上 `sodium` 项目的分类带 `neoforge`，1.21.1 有构建。主人这个判断是对的，不需要 Embeddium 那种第三方移植。
- **它确实有公开 API**：`common/src/api/java/net/caffeinemc/mods/sodium/api/` 下有 `vertex/buffer/VertexBufferWriter.java`、`vertex/format/VertexFormatRegistry.java`、`vertex/attributes/common/*`、`memory/MemoryIntrinsics.java` 等，并且 `common/build.gradle.kts:127` 有 `exportSourceSet("commonApi", sourceSets["api"])`，README 也说明 CaffeineMC 提供 Maven 仓库供开发工作区引用。所以「compileOnly 拿它的 API」这条路通。
- **Sodium 仅客户端**：Modrinth 上 `server_side: unsupported`、`environment: ["client_only"]`。它优化的是渲染，服务端跑不了也不需要。

## 决定

**不硬依赖 Sodium，做成「装了就走它的快路径，没装就走原版」。**

理由四条，按重要性排：

1. **Sodium 装不了在服务端。** 我们的三个模组都要上服务端：worldbox 的模拟核心要服务端权威，aiscaffold 有服务端函数，yumoai 也要能装在服务器上。硬依赖 Sodium = 这些模组在专用服务器上直接起不来。
2. **玩家不一定装它，也可能装别的。** 主播和整合包作者常换渲染栈（Sodium / Embeddium / Oculus 各有拥趸）。硬依赖等于把「用别的渲染模组」的人全部挡在门外，和他们装不装优化模组这件事我们无权要求。
3. **它的 API 跟着 MC 版本和 Sodium 版本走。** 硬依赖意味着 Sodium 一次小版本变动就可能让我们崩，而崩的那一端我们没法替玩家修。
4. **收益面其实很窄。** 我们真正吃渲染性能的只有两处：远景地形网格（一张静态网格，建一次画很多帧）和 AUI 的 HTML 界面（那是 AUI 的代码）。不是每帧成千上万个动态批次那种场景，Sodium 的顶点写入优势在这两处拿不到最大收益。

## 做法

- `compileOnly` 引 CaffeineMC Maven 上的 Sodium API，**不进 jarJar、不进发布 jar**。
- 上传顶点走一个桥接口（例如 `MeshUploader`），两个实现：原版 `Tesselator` / `BufferBuilder`，和 Sodium 的 `VertexBufferWriter`。Sodium 那个实现只在 `ModList.get().isLoaded("sodium")` 为真时才被加载，类加载是懒的，没装 Sodium 时不会触发 `NoClassDefFoundError`。
- 现在**不写** Sodium 那一路。先把原版那一路做对做稳，远景网格落地后量一次顶点数和上传耗时，再决定值不值得加。
- 两条路径将来都要在门禁里跑：纯净档（G 档）与装了 Sodium 的性能档（P 档，见 `specs/dev-perf-sentinel.md`）。

## 后果

- 渲染代码天然分两条路径，验收要两条都跑。这是「不把玩家挡在门外」的代价，认。
- 如果将来真上了 Sodium 快路径，改动范围被限制在 `MeshUploader` 的实现里，不会渗进渲染逻辑。
- 这条同样适用于 AUI：AUI 自己的渲染能不能在 Sodium 下正常工作，是 AUI 的事，我们只负责「装了 Sodium 时我们的界面不崩、能打字、截图能出图」。

## 相关

- [0002](0002-one-world-two-look.md)：远景网格与三层细节——需要快路径的正是这里的远景层。
- `C:\Users\Administrator\.orca\bots\bot\specs\dev-perf-sentinel.md`：开发环境默认装性能模组，以及 P1–P5 门禁。
