# WorldBox — NeoForge 1.21.1 模组工作区

基于 NeoForge MDK（ModDevGradle）初始化的 Minecraft 1.21.1 模组工程。

## 环境

- Minecraft 1.21.1 / NeoForge 21.1.268
- Java 21（已在 `gradle.properties` 中通过 `org.gradle.java.home` 固定为 `C:/Program Files/Java/jdk-21.0.11`）
- Gradle 9.2.1（wrapper 已改为腾讯云镜像下载）

## 常用命令

```bash
./gradlew build          # 编译并打包，产物在 build/libs/
./gradlew runClient      # 启动带模组的客户端
./gradlew runServer      # 启动带模组的服务端（--nogui）
./gradlew runData        # 运行数据生成器
./gradlew --refresh-dependencies  # 依赖异常时刷新缓存
```

首次构建需要下载 Minecraft/NeoForge 工件与反编译，耗时较长属正常现象。

## 国内网络适配

`maven.neoforged.net` 在国内多地直连不通，`build.gradle` 已自动把该域名
重定向到 NeoForged 官方 CDN 镜像 `neoforged.forgecdn.net`，并追加了
Parchment 仓库与阿里云 Maven Central 镜像。若镜像失效，可把重定向地址
换回 `https://maven.neoforged.net/releases/`（需要能直连或代理）。

## 模组信息

- mod id：`worldbox`
- 主类：`com.yumo233.worldbox.WorldBoxMod`
- 资源命名空间：`assets/worldbox/`（含 `en_us` / `zh_cn` 语言文件）

## 参考资料

- NeoForge 文档：https://docs.neoforged.net/
- ModDevGradle：https://github.com/neoforged/ModDevGradle
- 官方 Discord：https://discord.neoforged.net/
