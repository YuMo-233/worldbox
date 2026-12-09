# AI 参谋「真引擎」云端验收（Item 181）

> 云端真 llama.cpp + 真 GGUF 模型 + 真客户端（Xvfb + Mesa llvmpipe），跑一轮玩家 ↔ 参谋对话，
> 用结构判据（不是模型文彩）判过。本机全程不起客户端。
> 场景 `ci/visual/scenario/worldbox/ai-advisor.sh`，准备 `prep-real-engine.sh`，判据 `ai-advisor-gate.sh`。

## 结论

（RUN3_PLACEHOLDER）

## 用了什么

| 件 | 取值 | 出处 |
|---|---|---|
| 引擎 | llama.cpp `b12972`，`llama-b12972-bin-ubuntu-x64.tar.gz` | GitHub Releases，扁平布局（`llama-server` 与 `lib*.so` 同层），`find` 定位后 `LD_LIBRARY_PATH` 指过去 |
| 模型 | `Qwen/Qwen2.5-3B-Instruct-GGUF` · `qwen2.5-3b-instruct-q4_k_m.gguf`（约 1.9 GB） | HuggingFace `resolve/main` |
| 客户端 | worldbox `runClient`，`run/yumoai-ai/bin/llama-server.exe` 是 bash 包装脚本（`exec` 真二进制） | `EnginePaths` 把可执行文件名写死成 `llama-server.exe`，Linux 上同名脚本即可 |
| 窗口 | 1280×800 + `guiScale: 2`（options.txt 与 `config/fml.toml` 两处都写） | 照抄 `prep-photo.sh` |

**没有用 1.5B。** 工单允许 3B 太慢时退到 1.5B，实测 3B 在 4 vCPU 上虽然慢（生成约 8 token/s），
但在"先热身 + 每步等引擎真空 + 提示词限长"之后仍能在 yumoai 的 30 秒读超时内收尾，
没必要退。下面「已知限制」里写了速度账。

不下载 mmproj：本轮不测看图，纯文本即可（图片气泡另有 item 152/183 已验）。

## 脚本做了什么

`prep-real-engine.sh`（build 之前跑）

1. 原样跑 `prep-yumoai.sh`（发布 yumoai 到 mavenLocal、拷 `options.txt`）。
2. 下引擎 tarball → 解压进 `run/yumoai-ai/`，`find -maxdepth 4 -name llama-server` 定位。
3. 下模型 → `run/yumoai-ai/models/`；顺手把 `models/` 里非本轮的 `.gguf` 删掉
   （`EnginePaths.resolveModel` 留空时取目录里第一个 `.gguf`，多一个就选错）。
4. 写 `run/yumoai-ai/bin/llama-server.exe`：`#!/usr/bin/env bash` + `export LD_LIBRARY_PATH=...` + `exec "$LLAMA_BIN" "$@"`。
5. 写 `config/yumoai-client.toml`（`[engine] dir/port/autoStart/modelFile=""/mmproj=""/idleMinutes=30`）、
   窗口尺寸、`config/apricityui_config.toml` 的 `[debug] remoteDebug = true`。

**没有装 `stub-model.py`**——判据 A1 就是查这个。

`ai-advisor.sh`（场景）

起世界（3 王国 18 城，打一仗再推 60 天）→ `/worldbox sim speed 0` 冻结 → `/yumoai on` 起真引擎 →
AUI DOM 往 `#ya-input` 填字、点 `#ya-send` → 三步对话 → 两张截图。

`ai-advisor-gate.sh`（判据，客户端已停，只读文件）

A1 真引擎 / A2 回复带局势数字 / A3 工具调用成功过 / A4 计划卡且没执行 / A5 两张图非黑。
任一 FAIL 退出 1。

## 踩到的坑（这是本次真正花时间的地方）

### 坑 1：yumoai 对本机引擎硬编码 30 秒读超时

`YumoAiClient.timeoutSeconds(NodeStatus node)`：`node.source() == LOCAL ? 30 : QUEUE_TIMEOUT_MS/1000`。
本机节点永远 30 秒，没有可配项，也不能改 yumoai 代码。

而 3B 在 4 vCPU 上**冷启动预填**那段局势上下文要 ~50 秒（引擎日志首单 `n_tokens = 740`）。
所以**第一条请求必撞「节点排队超时，换一个节点或稍后再试」**——这不是模型能力问题。

### 坑 2：超时后引擎还在算，下一条只会继续排队

客户端 30 秒撒手，但 llama-server 会把这一单算完，实测**还要约 20 秒**
（引擎日志：`0.49.060 W srv stop: cancel task, id_task = 9` → `1.08.473 I slot release: ... n_tokens = 740`）。
这期间发下一条只会继续撞排队超时。

**解法**：用引擎日志里 `slot release:` 的行数当"引擎真空了"的信号（`eng_releases` / `wait_engine_free`），
每步超时后先等它出现再往下走。顺带把 KV 缓存捂热——下一单只预填差量
（实测 `prompt eval time = 1553.93 ms / 18 tokens`，热了之后预填几乎不花时间）。

### 坑 3：`wait_reply` 抢跑到上一轮的终态

第一版把"日志变长"的基准取在填字之前，于是"我方气泡进了聊天记录"就算变长；
此时 `#ya-status` 还是上一轮遗留的 `出错了`，`wait_reply` 一秒就返回，切出来是空回复。
**解法**：三条件同时成立——基准取在我方气泡进日志之后（之后再变长才是参谋说话）、
状态已收尾、这一轮确实"忙过"或切出了非空回复。

### 坑 4：30 秒预算下，回复长度就是能不能收尾

3B 实测约 8 token/s，200 token 就顶到 25 秒，加上预填必超 30 秒。
所以第 1/2/3 步的提示词都加了"一句话 / 不要超过 30 字"。
这不是凑数——超时和回复长度是直接绑死的。

## 读数

（RUN3_READINGS_PLACEHOLDER）

## 已知限制

- **3B 不是产品模型**：产品线上用的是 Qwen2.5-4B，这里为了云端 4 vCPU + 30 秒超时退了一档。
  文彩比 4B 差，工具调用偶尔会绕远路（比如该先 `query_world` 时直接凭上下文答）。
- **CPU 推理慢**：4 vCPU 无 GPU，`-ngl 99` 等于纯 CPU，生成约 8 token/s、预填约 11 token/s。
  yumoai 拼的 `-t` 是「核数/2」= 2 线程，这个参数本轮没动（工单要求不改参数）。
- **客户端和服务端跟推理抢 CPU**：客户端日志有 `Can't keep up! ... 1052 ticks behind`。
  世界已 `sim speed 0` 冻结，所以读数不漂，但推理速度确实被拖慢。
- **城策（第 2 步）是记录项**，不判红：模型没把城策改过来时只打 `[NOTE]`，
  避免首轮卡在模型能力上。原因写在读数里。
- 判据只判结构事实（日志行、DOM 节点、像素非黑比例），不判回复内容好不好。
  这是故意的：CPU 上的 3B 文彩不稳，拿它当门禁会变成"门禁在测模型的幽默感"。
