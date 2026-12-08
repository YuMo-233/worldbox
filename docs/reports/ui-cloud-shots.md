# 云端界面截图（世界盒）跑通记录

## 一句话

界面截图不进本机：九张图（设置页两档缩放、开局按钮、聊天面板按钮、取景框、
参谋工具记录、计划卡、外交面板、外交二次确认）全部由 GitHub Actions 云端拍，
门禁只读游戏状态与请求日志，不读像素；像素观感归人眼。

## 流水线怎么接的

`.github/workflows/visual.yml` 是薄壳，`uses YuMo-233/mc-ai-scaffold/.github/workflows/visual-shot.yml@visual-v4`，
本仓库只给场景脚本、options 基线与判据：

- `scene=worldbox/ui-shots` → `scenario: ci/visual/scenario/worldbox/ui-shots.sh`
- `gate_script=ci/visual/scenario/worldbox/ui-gate.sh`
- `prep_script=ci/visual/scenario/worldbox/prep-yumoai.sh`（照旧把 yumoai 发布到 mavenLocal，并把
  `options.txt` 抄进 `run/`）
- 云端环境：`VB_PORT=25599`、`VB_OUT_DIR=ci-visual-out/worldbox/ui-shots`、
  `VB_SHOT_DIR=ci-visual-out/worldbox/ui-shots/shots`、`VB_RUN_DIR=$GITHUB_WORKSPACE/run`、
  `VB_LIB_DIR=ci-visual/.github/visual`、`VB_RUN_LOG=ci-visual-out/client.log`

**桩模型为什么在场景脚本里装**：visual-v4 的 reusable workflow 只有 prep 一个钩子
（固定 prep-yumoai.sh），不能加步骤。所以 `ui-shots.sh` 自己开头跑
`prep-stub.sh`，把 `ci/visual/stub-model.py` 拷到 `$VB_RUN_DIR/yumoai-ai/stub-model.py`，
并在 `$VB_RUN_DIR/yumoai-ai/bin/llama-server.exe` 放一个同名 shell 包装（`#!/bin/sh` 起桩并
导出 `STUB_MODEL_LOG`），再在 `models/` 放个空占位 `stub.gguf`。
`YumoAiRuntime` 找引擎只认这个文件名，所以换引擎 = 换这一个文件。

## 桩模型（ci/visual/stub-model.py）

- 纯标准库 `ThreadingHTTPServer`，只讲 Anthropic Messages 协议：`GET /health`、`GET /props`、
  `POST /v1/messages`（流式走 SSE，非流式回 `{"type":"message"}`）、
  `POST /v1/messages/count_tokens`。命令行只解析 `--port`，llama-server 的位置参数全忽略。
- 剧本按请求内容分派：
  - 最后一条消息里有 `tool_result` → 回一句中文文字（带数字）。
  - 有 image 块 → 回一句看图的话。
  - `tools` 里有 `submit_plan` 且用户文字含「计划/规划/安排/plan」→ 交三步中文计划（带风险说明）。
  - `tools` 非空 → 调一次 `query_world`。
  - 都没有 → 普通中文文字。
- **世界数据类回答是固定数字**：桩拿不到世界状态，所以「几城几粮」写死为 3 座城、
  粮食够吃 2 天。要真数据得接 yumoai 自己的模型引擎。
- 每次请求写一行日志：`时间戳 messages stream=<> tools=<> images=<> bytes=<> blocks=<> reply=<>`，
  路径由 `STUB_MODEL_LOG` 环境变量给（云端指向 `ci-visual-out/worldbox/ui-shots/stub-requests.log`）。

## 场景顺序（不能换）

`InjectionHooks` 只有一个槽位：`GameSetupScreen` 打开时把槽抢走，yumoai 的点击桥随后点不动，
只能重启客户端恢复。所以设置页组放最后。

1. 第一段（guiScale=auto，云端 854×480 实际是 2）：建世界 → `setup three` 造三座城 → `setup go`
   进对局 → `settle` 把玩家绑到一座城（这一步很关键，外交面板收件箱要有内容）→ 桩模型 →
   V 开聊天 → **04** 聊天面板按钮 → **08** 工具记录 → **09** 计划卡 → Esc → 外交面板 → **10/11**
   → Esc → J 开设置页 → **01**
2. 停进程，`run/options.txt` 改 `guiScale:1`，重启客户端（`reenter_sandbox` 不带 start，留 IDLE）
   → J → **02** 等待开局 → tap「开始对局」→ **03** → Esc → V → tap 拍照 → **05**

## 门禁（G347 起，只读状态与日志，不读像素）

| 号 | 断言 | 读什么 |
|---|---|---|
| G347 | 01/02 是设置页 + 缩放档 2 / 1 | `state.json` 的 `name` 与 `scale` |
| G348 | 01/02 都打出过 `ui-start` 命中框 | 产品日志 |
| G349 | 03 的 tap 走注入桥（mode=hook）+ 阶段变「选点中」 | 读数字段、产品日志 |
| G350 | 04 两个按钮都注入过 + 都有矩形 | 产品日志 |
| G351 | 05 进了拍照模式 | 产品日志 |
| G352 | 08 世界里有工具调用记录 + 桩回的是 query_world | 世界日志、桩请求日志 |
| G353 | 09 世界里有计划卡 + 桩回的是 submit_plan | 世界日志、桩请求日志 |
| G354 | 10 是外交面板 + 打出目标行命中框 | state、产品日志 |
| G355 | 11 屏幕类没换 + 点第一下进入确认态 | state、产品日志 |
| G356 | 九张图都拿到且不是黑帧 | png-stats（unique / nonblack） |

桩模型回放记录（每次请求 image 块数、工具名、回复类型）就是门禁 G352/G353 的输入统计。

## 跑通记录

<!-- 待补：run 链接、每图断言结果、耗时 -->

## 产品问题（要主人拍板）

**外交键默认 L 与原生成就键冲突。** `DiplomacyKeys` 默认键 `L`，原版本 `L` 就是「成就」，
原版在 `Minecraft.handleKeybinds` 里先消费 L（且比 mod 的 `ClientTickEvent` 更早），
`DiplomacyKeys.onClientTick` 的 `consumeClick()` 分支被 `screen != null` 挡掉——
按 L 出来的是 `AdvancementsScreen`，面板永远开不了。要不要把默认键换成空闲键，等主人定。
**产品代码一个键位没改**，云端用配置绕：`ci/visual/scenario/worldbox/options.txt` 里只写

```
key_key.advancements:key.keyboard.unknown
```

把原版成就键置空（原版 KeyMapping 名是 `key.advancements`，options 行是 `key_` + 注册名，即 `key_key.advancements`），
L 就只落到外交面板上。

**踩过的坑（别再试）：** ①多写一层 `key.`（`key_key.key.advancements`）会静默不生效，正确写法是 `key_` + 注册名；②写 mod 自己的键位行（`key_worldbox.key.diplomacy:key.keyboard.k`）**无效**——
mod 的 `KeyMapping` 在 options.txt 读完以后才注册，那一行会被原样回写、但从不作用到 mapping 上，
实测按 K 毫无反应、按 L 仍开成就界面（探针 run 48185861626：同世界按 J 能开设置页，证明不是世界/玩家问题）。
