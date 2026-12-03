# GATES — 小游戏mod（WorldBox · NeoForge 1.21.1）

> 验收合同。每条 = 跑什么命令 + 期望什么。派活时原样抄进 spec，交活后自己复跑一遍。
> 自动验不了的（画面、手感、游戏内效果）必须明说，不许假装验过。

- [x] G1: 能编译打包（防改坏构建）
  CHECK: ./gradlew build --console=plain
  EXPECT: 包含 "BUILD SUCCESSFUL"
  CWD: .

- [x] G2: 产物 jar 确实生成（防只编译不出包）
  CHECK: ls build/libs/worldbox-*.jar
  EXPECT: 存在
  CWD: .

- [x] G3: 数据生成器能跑通（改了注册表/方块/物品/配方后必跑）
  CHECK: ./gradlew runData --console=plain
  EXPECT: 包含 "BUILD SUCCESSFUL"
  CWD: .

- [x] G4: 模组元数据展开正确（防 ${mod_version} 之类占位符没替换）
  CHECK: unzip -p build/libs/worldbox-1.0.0.jar META-INF/neoforge.mods.toml
  EXPECT: 包含 "version=\"1.0.0\""
  CWD: .

- [ ] G5: 按 V 弹出居中的对话框并自动聚焦输入框；Esc 回左下角
- [ ] G6: 问一句能看到流式逐字回复，中文正常显示不出现豆腐块
- [ ] G7: 关掉游戏重开，对话记录清空
- [ ] G8: 退出游戏后 llama-server 进程不在了（任务管理器核对）
- [ ] G9: 左下角悬浮条常驻可见，且点它后面的游戏界面/物品栏不受阻
- [ ] G10: 引擎起来后 curl 打 POST /v1/messages 返回 200（不是 404），且回复是 type="message"
- [ ] G11: 第三方库已打进 jar：抽取 build/libs/worldbox-1.0.0.jar，META-INF/jarjar/ 下有 anthropic-java-core、okhttp、kotlin-stdlib 等约 20 个 jar

G10 的意义：证明我们打包的这版 llama-server **真的带 Anthropic 端点**（这功能是 2026 年初才进 llama.cpp 的，老构建没有）。手动命令：

```bash
curl -s -o /dev/null -w "%{http_code}\n" http://127.0.0.1:<port>/v1/messages \
  -H "Content-Type: application/json" -H "x-api-key: local-key" \
  -d '{"model":"x","max_tokens":8,"messages":[{"role":"user","content":"hi"}]}'
```

期望 `200`。若 `404`：**停下来报告**「打包的 llama-server 太旧，缺 /v1/messages」，别自己改用 OpenAI 端点绕过——协议是我们定的，绕过等于没交付。

G11 的意义：`jarJar files(configurations.aiLibs)` 是否真把传递依赖带上了。缺了会游戏一跑就 `NoClassDefFoundError`，而上构建时看不出来。手动命令：

```bash
unzip -l build/libs/worldbox-1.0.0.jar | grep "META-INF/jarjar/" | wc -l
unzip -l build/libs/worldbox-1.0.0.jar | grep -iE "anthropic|okhttp|kotlin"
```

期望：jarjar 目录下到多个 jar，`anthropic-java-core`、`okhttp-4.12.0`、`kotlin-stdlib` 都在。**只到 1–2 个就是踩了 `jarJar` 非传递的坑**，**停下来报告**，别改成单行 `jarJar(implementation(...))` 写法。

跑不了的明说，**不许假装验过**。模型文件不在位时，G6 那句就写「模型未就位，未跑」，别编。

## 只能人工看的

- `./gradlew runClient` 真能进游戏、模组列表里能看到 WorldBox —— 要人开客户端看一眼
- 方块/物品在游戏里的手感、贴图、音效 —— 没有命令能判

## 备注

- Java 21 固定写在 `gradle.properties` 的 `org.gradle.java.home`，别改
- 首次构建/换依赖会下载 Minecraft 工件，慢是正常的
- 版本号改了 `mod_version` 之后，G4 里的 jar 名和期望版本要一起改
