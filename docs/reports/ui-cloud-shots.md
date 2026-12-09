# 云端界面截图（世界盒）跑通记录

## 一句话

界面截图不进本机：十一张图（设置页两档缩放、开局按钮、聊天面板按钮、取景框、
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
- 每次请求写一行日志：`时间戳 messages stream=<> status=<> tools=<> images=<> bytes=<> body_bytes=<> blocks=<> reply=<>`，
  路径由 `STUB_MODEL_LOG` 环境变量给（云端指向 `ci-visual-out/worldbox/ui-shots/stub-requests.log`）。
  `reply=` 是本轮剧本（文字回 `text`，工具回工具名），`body_bytes=` 是请求体字节，两者都给门禁当读数；
  照片 / 标点请求另起一行 `photo|pin coord= day= speed= city=`（回显玩家消息里的坐标与城名）。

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

**run 48194226461（head `6f76149`）全绿，门禁 38 条 PASS、0 FAIL，一轮 5 分 59 秒**
（`gh run view 48194226461 -R YuMo-233/worldbox`）。同样全绿的三轮：48190390646（`57200cd`）、
48192922294（`a5d5773`）——差异只在纯文档，被测脚本与产品代码一个字没动。
按 `timing.tsv` 拆：环境准备 30.6s、构建 29.0s、起客户端到就绪 18.6s、两段拍图 278.2s、收尾 3.2s。
拍图里大头是 01/02 那两档（每档要重进沙盘 + 建世界，且 02 段要停客户端改 `guiScale:1` 再重启）。

| 图 | 判据（门禁号） | 实际读数 | 观感提示 |
|---|---|---|---|
| 01 设置页自动档 | G347/G348/G356 | `GameSetupScreen` scale=2.0、GUI 视口 427×240、`setup-hitbox ui-start` 打过；unique=1174 nonblack=1.0000 brightness=34.38 | 界面元素偏小是 427×240 档的预期，02 才是 1 档 |
| 02 设置页 1 档 | G347/G348/G356 | `GameSetupScreen` scale=1.0、GUI 视口 854×480；unique=1040 nonblack=1.0000 | 同机位两档对比用 |
| 03 点「开始对局」 | G349/G356 | tap 坐标取自 `setup-hitbox ui-start` 的 cx/cy，返回 `mode=hook`；阶段变 `PLACING`；unique=2353 | 选点面板已铺开 |
| 04 聊天按钮 | G350/G356 | 注入日志「标点」「拍照」两按钮都有，`chat-button wb-pin-button` / `chat-button wb-photo-button` 都打出矩形；unique=1102 | 观感归人眼：两按钮是否并排 |
| 05 取景框 | G351/G356 | 点拍照后 `screen=null` 且日志「进拍照模式」；unique=1393 brightness=104.67 | 取景框 + 提示文字 |
| 08 工具记录 | G352/G356 | 世界日志「参谋调用工具 query_world」，桩回放 `reply=query_world`；unique=1288 | 工具记录行要看得见 |
| 09 计划卡 | G353/G356 | 世界日志「参谋交了一份计划」，桩回放 `reply=submit_plan`；unique=2222 | 三个按钮是否齐 |
| 10 外交面板 | G354/G356 | `DiplomacyScreen` scale=2.0；`diplo-hitbox target-line-0..2` 三行都打过；unique=1098 | 收件箱是否有行 |
| 11 外交确认 | G355/G356 | 仍是 `DiplomacyScreen`；点第一下日志「外交「declaration of war」第一下只进入确认，5 秒内再点一次才真发出」；unique=1185 | 确认态高亮 |

**桩回放（门禁 G352/G353 的输入统计，逐条请求）**——每次请求的 image 块数、字节数也在这里：

```
2026-12-09 00:17:21 messages stream=False tools=- images=0 bytes=- blocks=text reply=text
2026-12-09 00:17:27 messages stream=True tools=submit_plan images=0 bytes=- blocks=tool_use reply=query_world
2026-12-09 00:17:27 messages stream=True tools=submit_plan images=0 bytes=- blocks=text reply=text
2026-12-09 00:19:02 messages stream=True tools=submit_plan images=0 bytes=- blocks=tool_use reply=submit_plan
```

四行分别是：yumoai 引擎自检、参谋工具轮（query_world → 客户端回 tool_result → 最终文字）、
计划轮（submit_plan）。**本轮没有图片块**（拍照流程不发给模型，取的是取景框），
所以 `images=0 bytes=-`；真发图时这两列就是块数与字节数（G268 的统计口径）。

### 这一轮踩过的坑（都写进产品问题段了）

1. 云端 `key_key.key.advancements:key.keyboard.unknown` **静默不生效**——键位行格式是「`key_` + 注册名」，
   原版成就键的正确行是 `key_key.advancements`；多写一层 `key.` 会被读进去但不改任何 mapping。
2. 写 mod 自己的键位行（`key_worldbox.key.diplomacy:key.keyboard.k`）**无效**：mod 的 `KeyMapping`
   在 `options.txt` 读完之后才注册，那行会被原样回写、从不生效（实测按 K 毫无反应）。
3. `/api/input/text` 的参数名是 **`text`** 不是 `value`（`Param.java:133` 的 `missing required param`）。
4. `png-stats.txt` 的文件名前面是斜杠不是空格，`grep -a " $name "` 永远匹配不到（第一版九张全被误判黑帧）。
5. 视图行有两个前导空格，`^NN 视图 ` 匹配不到，要 `^[[:space:]]*NN 视图 `。
6. `key L` 在 `screen != null` 时返回 `mode=screen`（被聊天框吃掉），所以 11 之后要先清屏再开设置页。
7. `08` 发下一句前必须等桩把上一句答完（数桩日志里 `reply=text` 的行数），否则 yumoai 走 busy 分支。

## 门禁条目

GATES.md 里新增 **G347–G356**（云端跑，命令与实测输出见 GATES.md 尾部，每条都带真实命令、真实读数与 run 号）。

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
