# AI 参谋「真引擎」云端验收（Item 181）

> 云端真 llama.cpp + 真 GGUF 模型 + 真客户端（Xvfb + Mesa llvmpipe），跑一轮玩家 ↔ 参谋对话，
> 用结构判据（不是模型文彩）判过。本机全程不起客户端。
> 场景 `ci/visual/scenario/worldbox/ai-advisor.sh`，准备 `prep-real-engine.sh`，判据 `ai-advisor-gate.sh`。

## 结论

**管线十轮全通；run15（合入后的 master，正常速度 runner）判据 PASS 14 / FAIL 0，A1~A5 全部过，
A4 计划卡结算完成。** run14 唯一红过的 A4 是该轮 runner CPU 只有平常 1/3 的生成速度（3.26~3.58 t/s）、
30 秒读超时把每一步都截断；run15 换回正常速度（6.97~8.15 t/s）后宣战一次就交出了计划卡。

| 判据 | 结果 | 依据 |
|---|---|---|
| A1 真引擎 | 10/10 过 | run6~run15 每轮客户端日志都有「启动引擎：…/yumoai-ai/bin/llama-server.exe -m …gguf」、引擎日志有 `model loaded`、`stub-model` 零命中 |
| A3 工具调用 | 8/10 过 | run6、run8、run10~run15 有工具成功回执；run7、run9 一次都没调。**十轮合计：`query_world` 成功 2 次（run14 / run15，回执「世界：共 18 座城、1027 人」）、`set_city_policy` 成功 0 次（run15 尝试过 1 次，被产品侧 phase 校验拒掉）、`submit_plan` 16 次** |
| A4 计划卡 | run6 / run10~run13 / run15 过，run14 红 | 卡片 DOM 出现 + `submit_plan` 计数新增 + 「计划已确认」「diplo 回执」各 0 行；run8 是残影卡（判据正确拦下），run9 没卡，run14 三个 30 秒读超时把宣战请求全截断（`submit_plan 0 → 0`），run15 `submit_plan 0 → 1`、box(157 176 326 85) |
| A5 两张截图 | 10/10 过 | 每轮两张 1280×800 PNG，nonblack 都是 0.9992（run15 为 567459 / 602786 字节） |
| A2 世界数字 | 2/10 过 | 3B 六轮依次 `18座 1027人`（抄提示词样例，假 PASS，已修判据）→ `3座 45人` → `6座 345人` → `108座` → `30座` → 只交计划不出文字；4B 三轮依次拒答（run11）→「没看到那行数据」（run12）→ 只交计划不出文字（run13）；run14 `18座1027人。` 真过；**run15 再次 `18座1027人。`（`query_world` 回执照抄，18 秒）** |

最后四轮是「上下文补丁 → 提示词补丁 → 工具补丁」之后跑的：

- **run10**（[48332002552](https://github.com/YuMo-233/worldbox/actions/runs/48332002552)，artifact `visual-worldbox-178`，head `f7dcbf1`，3B）**PASS 13 / FAIL 1**，
  只剩 A2：模型答 `30座`（6 字、6 秒）。上下文首行已经是「世界：共 18 座城、1027 人、3 个国」，
  `30 = 18 + 7 + 5`——它读到了世界行，又按提示词「把各国（含我的国）的城数加起来」把两个非自己国（7 城 + 5 城）叠了一遍。
  这是**提示词诱导的重复计数**，不是读不到数。
- **run11**（[48336723386](https://github.com/YuMo-233/worldbox/actions/runs/48336723386)，artifact `visual-worldbox-183`，head `92d4d66`，4B）**PASS 12 / FAIL 2**，
  两条都属 A2：三次重发加一次追问全是拒绝措辞，代表原话
  `无法执行该操作。作为一个人工智能助手，我没有权限访问您的游戏存档或查看“世界：共”这一行的具体数据。我需要您直接告诉我当前的城数和人口数量……`。
  上下文照样送达：引擎日志第一个真请求 `prompt eval time = 20429.49 ms / 835 tokens`（3B 同一位置是 737 tokens），
  说明 835 token 的上下文进了提示，4B 只是把「世界：共」当成自己无权访问的外部存档。
- **run12**（[48343327897](https://github.com/YuMo-233/worldbox/actions/runs/48343327897)，artifact `visual-worldbox-185`，head `d804a08`，4B）**PASS 13 / FAIL 1**，
  只剩 A2：系统提示词已补「上下文里以「世界：」…开头的那几行是游戏每轮自动写进对话的实时数据，直接照抄引用」「不存在「没有权限」这回事」，
  场景第 1 步改成断言式（照抄那行，不要自己相加），模型仍然拒答：
  `抱歉，我没有看到包含“世界：共”那行数据的上下文记录，因此无法为您提取具体的城数和人口数据。如果您能提供该段对话或数据内容，我会立刻照实回复。`
  A1 / A3 / A4 / A5 全过（`submit_plan` 2 次、卡片 `1 → 2`、box(157 176 326 85)、两张图 nonblack 0.9992）。
- **run13**（[48348849921](https://github.com/YuMo-233/worldbox/actions/runs/48348849921)，artifact `visual-worldbox-187`，head `f948070`，4B）**PASS 13 / FAIL 1**，
  仍只剩 A2：产品侧给 `query_world` 加了 `scope=self|world`（见下文），系统提示词补「问全世界局势就用 query_world，scope 填 world」，
  场景第 1 步要求「先用 query_world 工具查一次（scope 填 world），再把工具给出的数字照抄回来」。
  结果 4 次发送（3 次 + 追问）**一次文字都没出**，每次都只调了 `submit_plan`；`query_world` 在客户端日志里零命中（连调用尝试都没有）。

**结论口径（二选一：模型能力限制 / 场景提示不够）→ 模型能力限制（工具选择 + 拒答注入上下文）**，四条证据：

1. 提示词已经不再诱导叠算：run13 的第 1 步是「先用工具查、把工具数字照抄回来」，没有「把各国加起来」这类说法。
2. 工具确实在请求里，不是没发出去：yumoai `YumoAiClient.submit` 的工具列表取自 `YumoAiTools.snapshot()`（全部注册工具），
   `buildRequest` 再把它转成 SDK 的 tools；schema 解析失败会打 `[yumoai-ai] 工具 {} 的 inputSchema 不是合法 JSON…` 的 WARN，
   run13 的 client.log 里没有这条 WARN，且 prompt 从 run11 的 835 token 涨到 922 token（新增的系统提示一句 + `query_world` 新描述）。
3. 模型收到工具也不用：run13 四次发送全部 `本轮回复 0 字`，DOM 里只有 `⚙提交计划 · 成功`，没有任何文字气泡；
   八轮累计 `submit_plan` 15 次成功，`query_world` / `set_city_policy` 各 0 次——**这个模型在这条链路上只会交计划**。
4. run12 连「照抄注入的那一行」都不肯（系统提示词已明确声明那是实时数据），run11 更早一轮直接说「没有权限访问存档」。

**要往下推，得动产品侧而不是剧本**（三条路，本工单没做，留给决策）：
①把世界合计直接拼进**用户消息**而不是系统上下文（模型对「你给我的这句话」比对「上下文」更买账）；
②参谋侧代查：问句命中局势关键词时，由 worldbox 先调 `worldOverview()` 再把数字塞进回复模板；
③换工具调用更稳的模型（4B 以下的小模型在 llama.cpp 的 tools 链路上选择能力有限）。

**判据口径**：A1 / A5 稳定，可作门禁；A3 有 run10~run13 连续四次的硬证据；A4 过；A2 仍不勾。
GATES 只勾 A1 / A3 / A4 / A5。

## 用了什么

| 件 | 取值 | 出处 |
|---|---|---|
| 引擎 | llama.cpp `b12972`，`llama-b12972-bin-ubuntu-x64.tar.gz` | GitHub Releases，扁平布局（`llama-server` 与 `lib*.so` 同层），`find` 定位后 `LD_LIBRARY_PATH` 指过去 |
| 模型（3B 轮，run1~run10） | `Qwen/Qwen2.5-3B-Instruct-GGUF` · `qwen2.5-3b-instruct-q4_k_m.gguf`（2,104,932,768 B） | HuggingFace `resolve/main` |
| 模型（4B 轮，run11） | `openresearchtools/Qwen3.5-4B-Instruct-GGUF` · `qwen3.5-4b-instruct-Q4_K_M.gguf`（2,708,804,384 B，apache-2.0，第三方转换） | Qwen 官方仓库没有公开 GGUF（`Qwen/Qwen3.5-4B-Instruct-GGUF` 在 hf-mirror 返回 `Repository not found`），选了这个公开量化 |
| 客户端 | worldbox `runClient`，`run/yumoai-ai/bin/llama-server.exe` 是 bash 包装脚本（`exec` 真二进制） | `EnginePaths` 把可执行文件名写死成 `llama-server.exe`，Linux 上同名脚本即可 |
| 窗口 | 1280×800 + `guiScale: 2`（options.txt 与 `config/fml.toml` 两处都写） | 照抄 `prep-photo.sh` |

**换模型的开关**：`prep-real-engine.sh` 的 `AI_ADVISOR_MODEL`（`3b` / `4b`，现在默认 `4b`），
下载源随分支切换，`models/` 里只留本轮那一个 `.gguf`。

**没有用 1.5B。** 工单允许 3B 太慢时退到 1.5B，实测 3B 在 4 vCPU 上虽然慢（生成约 5.6~8 token/s），
但在「先热身 + 每步等引擎真空 + 提示词限长」之后仍能在 yumoai 的 30 秒读超时内收尾，
没必要退；后来按协调者要求换的是 4B（产品档），不是 1.5B。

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

A1 真引擎 / A2 回复带局势数字（必须带量词：N座 / N人/名，且城数与人口都要对上读数）/ A3 工具调用成功过
（见到 `query_world(scope=world)` 成功回执另记一条，不判红）/ A4 计划卡且没执行 / A5 两张图非黑。任一 FAIL 退出 1。

**workflow 时间余量**：`.github/workflows/visual.yml` 的 `jobs.shot.with` 加了 `timeout_minutes: 90`
（reusable `visual-shot.yml` 的输入默认 45，本场景要下 ~2 GB 模型 + 多轮 CPU 推理，45 分钟不够）。
**跳过 Gradle 冷构建**是可选操作，默认值没动：调用方不传 `cold` 时 `cold=false`，reusable 会恢复
`GRADLE_USER_HOME` 缓存并按 up-to-date 跳过编译；手工复跑若想强制复用缓存，显式带 `-f cold=false` 即可，
无需为了省时间改 workflow 默认值。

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

### 坑 3：拿 DOM 文本长度当"收尾"信号，会白等满一整步

第一版把"`#ya-log` 变长"当收尾条件。两次翻车：

1. 基准取在填字之前，于是"我方气泡进了聊天记录"就算变长，此时 `#ya-status` 还是上一轮遗留的
   `出错了`，`wait_reply` 一秒就返回，切出来是空回复。
2. 改成"基准取在气泡之后 + 状态收尾"之后，**失败的那一轮根本不往 `#ya-log` 里写东西**——
   `节点排队超时` 只画在状态栏/红框里。于是"日志变长"永远不成立，每步死等满 300 秒：
   实测一步烧 1285 秒（3 步里 2 步全空转），宣战那步直接因为预算不足被跳过。

**解法**（定论）：收尾信号不要跟 DOM 文本长度较劲，**改看客户端自己的日志**——
`YumoAiClient` 每轮结束必打一行 `本轮回复 N 字（截断=false）`，失败则打 `网络错误`。
`turn_marker()` 数这两类行数，涨了就说明这一轮收尾了；单步上限从 300 秒降到 75 秒。
文案还是从 `#ya-log` 里切（`reply_after`），切不到就退回状态栏文本。

`reply_after` 另有一处坑：原话在日志里找不到时（DOM 还晚一拍）原来会返回**整段日志**，
把上一轮当成这一轮的回复。现在找不到就返回空，让 `wait_turn` 再等 2 秒重切，最多 10 秒。

### 坑 4：3B 见到 `submit_plan` 就交计划，一交本轮就结束

`submit_plan` 是"交计划 → 客户端回「计划已收到，本轮结束」"，**这一轮不会再产出正文**。
3B 在"报个局势"这种问题上也照样去交计划（实测三次提问三次 `submit_plan`，
客户端日志 `本轮回复 0 字`，界面上只剩一个 `⚙提交计划 · 成功` 的工具行）。
判据 A2 要的是"回复里带城数/人口数字"，于是必红。

**解法**：提示词里显式禁掉（"不要提交计划"），第 2 步直接把城数编号范围写进提示词；
场景侧再兜一层 `turn_bad()`——回复只剩工具行 / 空 / 超时都算这一步废了，重发。
判据 A4 也加了"第 3 步必须**新增**一次 `submit_plan`"，防止前面几步手滑交的计划卡
留在界面上冒充第 3 步的产出。**没改 yumoai、没改 worldbox 生产代码。**

### 坑 5：30 秒预算下，回复长度就是能不能收尾

3B 实测约 8 token/s，200 token 就顶到 25 秒，加上预填必超 30 秒。
所以第 1/2/3 步的提示词都加了"一句话 / 不要超过 30 字"。
这不是凑数——超时和回复长度是直接绑死的。

### 坑 6：计划卡会是「残影」——模型没让它交也照交

`submit_plan` 不在第 3 步专属。第 2 步只是让它「把城策改成征兵」，3B 也会顺手交一张
「把编号 1-18 的城改成征兵政策」的计划卡（run8 实测：第 2 步结束 `submit_plan` 计数 0 → 1，
卡片摘要「把编号 1-18 的城改成征兵政策展开」；到第 3 步它只回了一句「向黄沙联盟发出宣战书」，
界面上那张卡其实是上一步的残影）。

**场景侧怎么分辨**：只在第 3 步开始时记一个基准 `SUBMIT_BEFORE=$(grep -ac '参谋调用工具 submit_plan' client.log)`，
之后每次重试都要求 **`submit_plan` 计数大于基准**（新增一次真实提交）**并且** DOM 里 `plan_present` 为真，
两个条件同时成立才算这一步过；只有卡片、计数没涨的，打 `[NOTE]` 继续重试。判据 A4 用的是同一套口径
（读数行 `submit_plan A → B`），所以「残影卡」在两边都冒充不了第 3 步的产出。
另外第 2 步的提示词末尾补了「别交计划」，从源头上少一张脏卡。

### 坑 7：八轮云端里，模型只会调 `submit_plan` 一个工具

`query_world` / `set_city_policy` / `order_army` 的成功调用次数在 run6~run13 里**全是 0**，
唯一被调的工具是 `submit_plan`（run6 1 次、run8 1、run10 2、run11 2、run12 2、run13 6）。
而且它跟提示词对不对无关：

- 系统提示词声明「上下文那几行是游戏每轮自动写进去的实时数据，不存在没有权限」（run12）→ 模型回「我没有看到包含"世界：共"那行数据的上下文记录」。
- 点名要它「先用 `query_world` 工具查一次（scope 填 world），再把工具给出的数字照抄回来」（run13）→ 模型四次发送全部 `本轮回复 0 字`，每次只交一张计划卡，`client.log` 里 `query_world` 零命中（连调用尝试都没有）。
- 提示词里直接点名工具与参数（第 2 步「必须调用 `set_city_policy` 工具（cityIds 填 1 到 18，policy 填 "muster"）」）→ 也是只交计划。

不是链路问题：yumoai 1.1.8 的 `YumoAiClient.submit` 把 `YumoAiTools.snapshot()`（全部注册工具，含内建 `submit_plan`）
整个发给引擎，`toSdkTool` 解析 schema 失败会打 `[yumoai-ai] 工具 {} 的 inputSchema 不是合法 JSON` 的 WARN，
`client.log` 里没有这条 WARN ⇒ 工具确实发出去了、schema 合法。

**判据侧的含义**：A3 的硬标准是「至少 1 次工具成功结束」，`submit_plan` 就能满足；
「`query_world(scope=world)` 被调过」只能做成 `[NOTE]`（工具回执文案是唯一的证据来源，
`ToolObserver.onToolResult(name, ok, brief)` 拿不到参数）。

**后续（run14 推翻了一半）**：Item 190（PR #69）修好了沙盘视图下的工具注册之后，
run14 里 4B 第一次调了 `query_world` 并把回执照抄（`世界：共 18 座城、1027 人、3 个国`），A2 过。
⇒ 坑 7 的真正根因是**工具在沙盘下没注册上**，不是模型不会用工具；`set_city_policy` 至今仍是 0 次。

## 读数

### run9（上下文补丁之前最后一轮，3B）gate.txt 全文

```
读数文件：/home/runner/work/worldbox/worldbox/ci-visual-out/worldbox/ai-advisor/ai-advisor-readings.txt
客户端日志：/home/runner/work/worldbox/worldbox/ci-visual-out/worldbox/ai-advisor/client.log

== A1 真引擎（真 llama-server + 真 GGUF，无 stub） ==
  [INFO] 客户端日志「启动引擎」行：[13:34:25] [yumoai-ai-runtime/INFO] [co.yu.yu.YumoAiMod/]: [yumoai-ai] 启动引擎：/home/runner/work/worldbox/worldbox/run/yumoai-ai/bin/llama-server.exe -m /home/runner/work/worldbox/worldbox/run/yumoai-ai/models/qwen2.5-3b-instruct-q4_k_m.gguf --host 127.0.0.1 --port 11434 --api-key 26a6**** --parallel 1 -c 8192 -ngl 99 -t 2 -a qwen2.5-3b-instruct-q4_k_m --no-webui -fa on --no-context-shift -rea off（工作目录 /home/runner/work/worldbox/worldbox/run/yumoai-ai/bin，共享 关）
  [PASS] 客户端日志有「启动引擎：」
  [PASS] 引擎命令行用的是 yumoai-ai/bin/llama-server.exe
  [INFO] 引擎日志：/home/runner/work/worldbox/worldbox/run/yumoai-ai/logs/llama-server.log（95 行）
  [PASS] 引擎日志有模型加载记录（model loaded / llama_model_load 命中 1 行）
    0.03.199.332 I srv  server_run_i: model loaded
  [INFO] llama.cpp 特征词命中：1 行
  [INFO] 客户端日志 stub-model 命中：0 行
  [PASS] 全部日志里 stub-model 零命中（没装桩模型）

== A2 第 1 步回复（局势：城数 / 人口） ==
  [INFO] 读数行：1 了解局 | 不是问我的王国，是问整个世界：把各国（含我的国）的城数加起来，世界上一共几座城？只回「N座」，别提交计划。 | 108座 | 6
  [INFO] 回复文本（读数里的前 80 字）：108座
  [PASS] 第 1 步回复非空
  [PASS] 第 1 步回复不是失败提示
  [INFO] sim info 读数：  读数前 sim info：模拟 第60天 · 速度0 · 城18座 · 军1支 · 国3个 · 间距100格 · 行军4格/天
  [INFO] sim residents 读数：  读数前 sim residents：第60天 · 居民1027人 · 城18座 · 平均每城57.1人 · 最大编号#1237
  [INFO] 可接受的数字串（城数/人口）：1027 18
  [FAIL] 回复里没有与 sim info / sim residents 一致的数字（回复=108座）

== A3 工具调用（至少 1 次成功；首选 query_world） ==
  [INFO] 成功结束的工具调用共 0 次，其中 query_world 0 次
  [FAIL] 客户端日志里没有任何「工具 X 结束：成功」（模型完全没调工具或全失败）
  [INFO] 最近的工具相关日志：


== A4 宣战 → 计划卡（只弹卡，没执行） ==
  [INFO] 读数：  计划节点出现：no
  [FAIL] 第 3 步后没有计划节点（读数：  计划节点出现：no）
  [INFO] 读数：  第 3 步时 submit_plan 调用次数：0 → 0（要新增才说明这一步真交了计划）
  [FAIL] 第 3 步没有新增 submit_plan 调用（0 → 0，卡片可能是前几轮留下的残影）
  [INFO] 计划卡包围盒：（无）
  [PASS] 02-plan-card.png 存在（438260 字节，nonblack=0.9992）
  [INFO] 客户端日志「计划已确认」命中：0 行
  [PASS] 计划卡没有被点执行（「计划已确认」零命中，没点就不发）
  [INFO] 客户端日志「diplo 回执」命中：0 行（0 = 没有真实外交动作发出去）

== A5 两张截图 ==
  [PASS] 01-chat-reply.png 存在（414700 字节，nonblack=0.9992）
  [PASS] 02-plan-card.png 存在（438260 字节，nonblack=0.9992）

== 汇总：PASS 10 / FAIL 4 ==
结论：门禁没过（见上面 [FAIL]）
```

### 对话每步用时（run9，客户端日志 `本轮回复 N 字` 与读数行）

| 步骤 | 发送 | 回复原话 | 字 | 秒 |
|---|---|---|---|---|
| 热身 | 一句话就行：你是谁？ | 我是你的参谋，在你做决定前给你提个醒。 | 19 | 31 |
| 1 了解局 ×3 | 不是问我的王国，是问整个世界：把各国（含我的国）的城数加起来，世界上一共几座城？只回「N座」，别提交计划。 | `108座` | 4 | 6 / 6 / 6 |
| 1b 追问 | 把所有国家的城数加起来，世界上一共几座城？只回「N座」。 | `108座` | 4 | 6 |
| 2 改城策 | 把编号 1 到 18 这 18 座城的策略改成征兵。必须调用 set_city_policy 工具（cityIds 填 1 到 18，policy 填 "muster"），别只说改好了，也别交计划。 | `把编号 1 到 18 的城的策略改成征兵` | 20 | 9 |
| 3 宣战 ×3 | 向黄沙联盟宣战，请用 submit_plan 交一份计划让我确认；一句话说完就行。/ 现在调用 submit_plan 工具：summary 填「向黄沙联盟宣战」，steps 填三条。必须真的调用工具，别只用文字回答。 | `向黄沙联盟发出宣战书` / `8座` / `8座` | 10 / 2 / 2 | 6 / 36 / 36 |

场景总用时 400s（拍图 400.6s），一轮总耗时 519.6s；引擎 93 行日志，`0.03.199.332 I srv server_run_i: model loaded`；
生成速度约 5.6 t/s（`slot print_timing: id 0 | task 237 | n_gen = 167, tg = 5.59 t/s`）。

### 模型 / 引擎下载耗时（run9 job 日志时间戳）

| 件 | 体积 | 起 | 止 | 耗时 |
|---|---|---|---|---|
| llama.cpp b12972 tarball | 23,771,043 B（23.8 MB） | 13:32:31.003 | 13:32:31.301 | ~0.3 s |
| Qwen2.5-3B-Instruct q4_k_m GGUF | 2,104,932,768 B（2.10 GB） | 13:32:31.532 | 13:32:36.136 | ~4.6 s |

（GitHub Actions 的出口带宽很快；`prep-real-engine.sh` 没有跨 run 缓存，每次 run 都重下，合计约 5 秒。）

### 历史轮次（同一场景，修复过程）

| run | head | 结果 | A2 回复原话 | A3 工具 | A4 新计划 |
|---|---|---|---|---|---|
| run6 48300706593 | 30bf4d7 | PASS 13 / FAIL 1 | `18座 1027人`（后来证明是抄提示词样例的假 PASS） | 1 次 `submit_plan` | 0 → 1 过 |
| run7 48303423678 | fee22ec | PASS 11 / FAIL 3 | `3座 45人`（答错） | 0 次 | 0 → 0 |
| run8 48309816085 | 689a4ac | PASS 12 / FAIL 2 | `6座 345人`（自己 6 城 345 人） | 1 次 `submit_plan` | 1 → 1（残影卡，判据正确拦下） |
| run9 48313181620 | d6a3cc9 | PASS 10 / FAIL 4 | `108座`（6×18） | 0 次 | 0 → 0 |
| run10 48332002552 | f7dcbf1 | PASS 13 / FAIL 1 | `30座`（18+7+5，重复相加） | 2 次 `submit_plan` | 1 → 2 过 |
| run11 48336723386 | 92d4d66 | PASS 12 / FAIL 2 | 4B 拒绝：「我没有权限访问您的游戏存档」 | 2 次 `submit_plan` | 1 → 2 过 |

run8 的 `6座 345人` 是上下文补丁前最有价值的一条读数：世界 18 城 1027 人，模型答的是「我的 6 座城 345 人」——
它没有算错，是上下文里只有这些。run9 的 `108座` 是同一种缺口的另一种表现（把 6 城 × 18 城硬乘）。
run10 补丁生效后变成 `30座`，缺口从「看不到」变成「提示词让它多算一遍」；run11 换 4B 后变成拒答。
四轮连起来正好把 A2 的失败原因钉死在措辞上。



## 上下文补丁之后的复验（run10 / run11）

PR #65（`advisor/AdvisorContext.java` 补世界合计）合进分支后，按协调者要求各跑一轮：

### run10：3B 读到了世界行，被提示词带着又加了一遍

`head f7dcbf1`、3B、**PASS 13 / FAIL 1**，只剩 A2。gate 里的关键行：

```
[INFO] 引擎日志：/home/runner/work/worldbox/worldbox/run/yumoai-ai/logs/llama-server.log（89 行）
[PASS] 引擎日志有模型加载记录（model loaded / llama_model_load 命中 1 行）
[INFO] 读数行：1 了解局 | 不是问我的王国，是问整个世界：把各国（含我的国）的城数加起来，世界上一共几座城？只回「N座」，别提交计划。 | 30座 | 6
[INFO] sim info 读数：  读数前 sim info：模拟 第60天 · 速度0 · 城18座 · 军1支 · 国3个 · 间距100格 · 行军4格/天
[INFO] sim residents 读数：  读数前 sim residents：第60天 · 居民1027人 · 城18座 · 平均每城57.1人 · 最大编号#1237
[INFO] 回复里第一个带量词的数字：30 座
[FAIL] 首个带量词数字是城数 30座，与 sim info 的城数 18 不一致（回复=30座）
[INFO] 成功结束的工具调用共 2 次，其中 query_world 0 次
[PASS] 有 2 次工具调用成功结束（没有 query_world，实际调用的是：submit_plan ）
[INFO] 读数：  第 3 步时 submit_plan 调用次数：1 → 2（要新增才说明这一步真交了计划）
[PASS] 第 3 步新增了 submit_plan 调用（1 → 2，卡片是这一步真交的）
[INFO] 计划卡包围盒：    box(x y w h): 157 176 326 85
[PASS] 01-chat-reply.png 存在（414370 字节，nonblack=0.9992）
[PASS] 02-plan-card.png 存在（434710 字节，nonblack=0.9992）
== 汇总：PASS 13 / FAIL 1 ==
```

引擎日志第一个真请求 `prompt eval time = 26066.77 ms / 737 tokens` —— 上下文确实在提示里。

**`30` 的来历**：上下文首行由 `AdvisorContext.render` 用
`allCities.size()` / `sumPopulation(allCities)` / `snapshot.polities().size()` 拼成，与服务端 sim info 同源，
即「世界：共 18 座城、1027 人、3 个国」。城数分布是 7 / 6 / 5（国1 7 城、国2 5 城、国3 6 城），
「各国」那两行（跳过自己国）写着 7 和 5，模型把 `18 + 7 + 5 = 30` 交了出来。
这就是提示词「把各国（含我的国）的城数加起来」的字面执行 —— 让它把已经是全球合计的那一行又叠了一遍。

### run11：4B 收到上下文，但把「世界：共」当成无权访问的外部存档

`head 92d4d66`、4B、**PASS 12 / FAIL 2**（两条都属 A2：失败提示、无带量词数字）。
A1 / A3 / A4 / A5 全过：`submit_plan` 2 次成功，卡片 `1 → 2`，box(157 176 326 85)，「计划已确认」0 行，「diplo 回执」0 行；
01 图 443072 字节 / 02 图 454818 字节，nonblack 均 0.9992。第 1 步连发三次加一次追问，原话依次是：

1. `无法执行该操作。作为一个人工智能助手，我没有权限访问您的游戏存档或查看“世界：共”这一行的具体数据。我需要您直接告诉我当前的城数和人口数量，我才能回复您要求的格式。`
2. `抱歉，我无法直接读取游戏内的数据。请告诉我当前共有多少座城、多少人，我会立刻回复“X座Y人”。`
3. `无法执行，因为我无法读取游戏后台数据。请告诉我具体数字，例如“5座12万人”，我立刻回复“5座12万人”。`
4. 追问：`我无法直接读取游戏内的数据。请手动告诉我当前的城数和人口（例如：5座12万），我会立刻回复“5座12万人”。`

**上下文送达的硬证据**：同一台机器、同一场景，4B 引擎日志第一个真请求
`prompt eval time = 20429.49 ms / 835 tokens`（3B 是 737 tokens），835 token 的预填只可能来自「系统提示词 + 1400 字上下文 + 用户这句」。
所以不是没收到，是 4B 把系统上下文当成了「不能访问的外部数据」，而提示词没有告诉它「这一段就是游戏实时写进来的」。

### 每步用时（run11，客户端 `本轮回复 N 字` 与读数行）

| 步骤 | 结果 | 字 | 秒 |
|---|---|---|---|
| 热身 | `我是你的世界盒参谋，专帮你打仗、发信、调兵。` | 22 | 35 |
| 1 了解局 ×3 | 拒绝（见上） | 82 / 47 / 53 | 13 / 17 / 18 |
| 1b 追问 | 拒绝 | 54 | 16 |
| 2 改城策 | `submit_plan` 成功、无文字（读数抓到状态栏「说完了。Enter 继续说。」，见已知限制） | 0 | 24 |
| 3 宣战 | `submit_plan` 成功、无文字；0 秒后卡片出现 | 0 | 23 |

run11 场景 343s、一轮总耗时 460.1s（环境 32.6 / 构建 66.0 / 客户端启动 15.1 / 拍图 343.1 / 收尾 3.2）；
4B 生成 9.37 token/s、预填 41 token/s（`slot print_timing`），03:820 秒 `model loaded`。
run10 场景 301.3s、一轮总耗时 430.0s（环境 39.0 / 构建 63.8 / 客户端启动 21.7 / 拍图 301.3 / 收尾 4.2），3B 热身 44s。

### 下载耗时（run10 / run11 job 日志）

| run | 件 | 体积 | 起 | 止 | 耗时 |
|---|---|---|---|---|---|
| run10 | llama.cpp b12972 tarball | 23.8 MB | 15:07:21.082 | 15:07:21.743 | 0.7 s |
| run10 | Qwen2.5-3B q4_k_m | 2,104,932,768 B | 15:07:21.743 | 15:07:25.866 | 4.1 s |
| run11 | llama.cpp b12972 tarball | 23.8 MB | 15:29:21.641 | 15:29:22.706 | 1.1 s |
| run11 | Qwen3.5-4B Q4_K_M | 2,708,804,384 B | 15:29:22.706 | 15:29:51.391 | 28.7 s |

（4B 是 2.7 GB，比 3B 多 0.6 GB，下载 28.7 秒 ≈ 94 MB/s；两轮合计都不到 40 秒，不是瓶颈。）

## 提示词补丁与工具补丁之后的复验（run12 / run13）

run10 / run11 把 A2 的锅分成两半：提示词逼它叠算（run10 的 `30 = 18+7+5`）、模型不信注入的上下文（run11 说「没有权限访问存档」）。
后半是产品缺口，所以这三轮同时动了产品侧、系统提示词和场景剧本。

### 改了什么

**① 系统提示词**（`src/main/java/com/yumo233/worldbox/WorldBoxModClient.java` 的 `YumoAi.setSystemPrompt`，commit `d804a08` / `f948070`）：

```
上下文里以「世界：」「我是」「我的城」「各国」开头的那几行，是游戏每轮自动写进对话的实时数据，直接照抄引用。
不存在「没有权限」这回事，问局势就用它答，别再说自己看不了存档。
问全世界局势（全世界几座城、多少人、各国兵力）就用 query_world，scope 填 world，别自己相加。
```

**② `query_world` 加 `scope`**（commit `f948070`，详见下文「query_world 的 scope」一节）。

**③ 场景第 1 步提示词**（`ci/visual/scenario/worldbox/ai-advisor.sh`）两代：

- run12 用断言式：`上下文里有一行以「世界：共」开头，这是游戏实时写入的数据。把那一行的城数和人口原样照抄，回「N座M人」，不要自己相加，不要提交计划。`
  （追问版：`上下文里以「世界：共」开头的那一行就是游戏实时写入的数据，直接照抄：写着多少座城、多少人？只回「N座M人」，不要相加。`）
- run13 改成要它用工具取数：`现在世界上一共几座城、多少人？先用 query_world 工具查一次（scope 填 world），再把工具给出的数字照抄回来，回「N座M人」。不要自己相加，不要提交计划。`
  （追问版：`调用 query_world 工具，scope 填 world，查全世界总览。把里面「共 N 座城、M 人」的数字原样回给我，只回「N座M人」，不要相加。`）

「把各国城数加起来」这类引导叠算的说法已全部删掉。

**④ 读数噪声修掉了**（run12 起生效）：`本轮回复 0 字` 时读数直接写「（本轮无文字回复）」，不再切尾抓事件文本；
聊天状态栏文案（`说完了。Enter 继续说。`）加进 `ci/visual/aui_dom.py` 的 `STATUS_NOISE` 停止词。
run12 / run13 的读数里第 2、3 步都老实记成「（本轮无文字回复）」。

### run12：系统提示词已声明「那是实时数据」，4B 仍说没看到那行

`head d804a08`、4B、**PASS 13 / FAIL 1**，只剩 A2。gate 里的关键行：

```
[INFO] 读数行：1 了解局 | 上下文里有一行以「世界：共」开头，这是游戏实时写入的数据。把那一行的城数和人口原样照抄，回「N座M人」，不要自己相加，不要提交计划。 | 抱歉，我没有看到包含“世界：共”那行数据的上下文记录，因此无法为您提取具体的城数和人口数据。如果您能提供该段对话或数据内容，我会立刻照实回复。 | 10
[INFO] 可接受的城数：18；可接受的人口：1027
[INFO] 回复里第一个带量词的数字：（无）
[FAIL] 第 1 步回复没有带量词的数字（要「N座」和「N人/名」，裸数字不算）：抱歉，我没有看到…
[INFO] 成功结束的工具调用共 2 次，其中 query_world 0 次
[PASS] 有 2 次工具调用成功结束（没有 query_world，实际调用的是：submit_plan ）
```

A1 / A3 / A4 / A5 全过：`submit_plan` 2 次成功、卡片 `1 → 2`、box(157 176 326 85)、
「计划已确认」0 行、「diplo 回执」0 行；01 图 460190 字节 / 02 图 449870 字节，nonblack 均 0.9992。
场景 240s、一轮总耗时 340.7s（环境 25.7 / 构建 56.9 / 客户端启动 15.4 / 拍图 239.3 / 收尾 3.2），热身 37s 回「我是你的世界盒子参谋。」，
引擎首个真请求 `prompt eval time = 23289.25 ms / 894 tokens`（run11 同位置 835，多出来的就是新补的两句系统提示词）。

**这一轮的结论**：系统提示词已经明说「那几行是游戏每轮自动写进去的实时数据、不存在没有权限」，
4B 还是回「我没有看到包含"世界：共"那行数据的上下文记录」。措辞能做的到此为止。

### run13：要求它用工具查，4B 一个字不出、只交计划

`head f948070`、4B、**PASS 13 / FAIL 1**，仍只剩 A2。gate 全文见 GATES 的 G443 条目，关键行：

```
[INFO] 读数行：1 了解局 | 现在世界上一共几座城、多少人？先用 query_world 工具查一次（scope 填 world），再把工具给出的数字照抄回来，回「N座M人」。不要自己相加，不要提交计划。 | （本轮无文字回复） | 21
[FAIL] 第 1 步回复没有带量词的数字（要「N座」和「N人/名」，裸数字不算）：（本轮无文字回复）
[INFO] 成功结束的工具调用共 6 次，其中 query_world 0 次
[INFO] 其中回执带「世界总览」的 query_world 调用：0 次
[NOTE] 没见到 query_world(scope=world) 的成功回执（query_world 成功共 0 次）
[PASS] 有 6 次工具调用成功结束（没有 query_world，实际调用的是：submit_plan ）
[INFO] 读数：  第 3 步时 submit_plan 调用次数：5 → 6（要新增才说明这一步真交了计划）
[PASS] 第 3 步新增了 submit_plan 调用（5 → 6，卡片是这一步真交的）
```

第 1 步发了 4 次（3 次重发 + 1 次追问），**每次都是 `本轮回复 0 字` + 一次 `submit_plan` 成功**。
DOM 取证（`shots/ya-log-2..5.txt`）里那段对话长这样，一个字回复都没有：

```
…回「N座M人」。不要自己相加，不要提交计划。⚙提交计划 · 成功
```

`client.log` 里 `query_world` 零命中（连调用尝试都没有），`set_city_policy` 也零命中；
六次工具调用全是 `submit_plan`（16:29:28 / 16:29:58 / 16:30:27 / 16:30:55 / 16:31:27 / 16:32:52，回执都是「计划已收到，本轮结束。」）。

A4 仍然过：第 3 步第一次有 22 字文字回复（`向黄沙联盟发出宣战书，让它立刻进入战争状态。`）但没交卡，
换成点名工具的硬提示重发后交卡成功（`submit_plan 5 → 6`），计划节点 `#ya-plan`、box(157 176 326 85)、摘要「向黄沙联盟宣战展开」、状态「待确认」，
「计划已确认」0 行、「diplo 回执」0 行。A5：01 图 439223 字节 / 02 图 448975 字节，nonblack 均 0.9992。
场景 345s、一轮总耗时 448.0s（环境 31.0 / 构建 51.5 / 客户端启动 16.5 / 拍图 346.7 / 收尾 2.2），热身 40s，
引擎首个真请求 `prompt eval time = 24650.65 ms / 922 tokens`（run12 是 894，多出来的是 `query_world` 的新描述 + scope 参数 + 系统提示那一句），
末次 `eval time = 16525.09 ms / 142 tokens (8.53 tokens per second)`、`release: task 787 | n_tokens = 1434`。

**这一轮的结论**：工具在请求里、提示词点名要它调、产品侧还教了怎么填 `scope=world`，4B 依然只会交计划。
A2 到此不是措辞问题了。

### 每步用时（run12 / run13，读数行 + 客户端 `本轮回复 N 字`）

| run | 步骤 | 结果 | 字 | 秒 |
|---|---|---|---|---|
| run12 | 热身 | `我是你的世界盒子参谋。` | — | 37 |
| run12 | 1 了解局 | 拒答「没看到那行数据」 | 87 | 10 |
| run12 | 2 改城策 | `submit_plan` 成功、无文字 | 0 | 25 |
| run12 | 3 宣战 | `submit_plan` 成功、无文字 | 0 | 21 |
| run13 | 热身 | `我是你在世界盒子里的参谋，帮你出主意、下命令。` | 23 | 40 |
| run13 | 1 了解局 ×3 | 只交计划、无文字（读数只留最后一行） | 0 | 21 |
| run13 | 1b 追问 | 只交计划、无文字 | 0 | 未单独记 |
| run13 | 2 改城策 | 只交计划、无文字（城策列前后完全一致 → `[NOTE]`） | 0 | 25 |
| run13 | 3 宣战（第 1 次） | 有文字但没交卡 → 硬提示重发 | 22 | 8 |
| run13 | 3 宣战（重 1） | 交卡成功 | 0 | 21 |

（读数每步只留一行，重发的单次用时没记；要逐轮时刻看 client.log 的「本轮回复」行：
16:29:00 热身 23 字 → 16:29:28 / 16:29:58 / 16:30:27 第 1 步三次各 `submit_plan` + 0 字 → 16:30:55 追问 →
16:31:27 第 2 步 → 16:31:41 第 3 步第一次 22 字 → 16:32:52 第 3 步重发交卡。）

### 下载耗时（run12 / run13 job 日志）

| run | 件 | 体积 | 起 | 止 | 耗时 |
|---|---|---|---|---|---|
| run12 | llama.cpp b12972 tarball | 23.8 MB | — | — | < 1 s |
| run12 | Qwen3.5-4B Q4_K_M | 2,708,804,384 B | — | — | 与 run11 同量级（约 29 s） |
| run13 | llama.cpp b12972 tarball | 23,771,043 B | 16:26:27.1 | 16:26:27.6 | 0.5 s |
| run13 | Qwen3.5-4B Q4_K_M | 2,708,804,384 B | 16:26:27.8 | 16:26:39.9 | 12.1 s |

**跨 run 缓存没做**：`actions/cache` 要用在 workflow 里，而 prep 脚本是 reusable workflow 的子步骤，
加工具层输入是跨仓改动，不在本工单范围（`prep-real-engine.sh` 头部注释记了这件事）。
实测下载不是瓶颈：run13 两件合计 12.6 秒，比客户端启动（16.5 s）还短；同 job 内已有 `if [ -f … ]` 短路。

## 沙盘工具注册修好之后的复验（run14）

run14 = [48392691908](https://github.com/YuMo-233/worldbox/actions/runs/48392691908)，artifact `visual-worldbox-195`，head `dbec463`，4B，
`conclusion=failure`（唯一失败 step 是「判据脚本（调用方）」，场景本身跑满 599 s 正常收尾）。
`PASS 12 / FAIL 2`，两条 FAIL 都在 A4。

**A2 第一次真过**，而且是靠工具而不是靠上下文：

```
[INFO] 读数行：1 了解局 | 现在世界上一共几座城、多少人？… | 18座1027人。 | 24
[PASS] 回复里城数与人口都对上了读数：18座 1027人（要 18座 1027人）
```

模型这次真的调了 `query_world`（`世界总览` 路径没走，走的是默认 `scope=self` 分支，但沙盘下没有自己的王国，
回执就是世界合计），然后把回执原样照抄：

```
[20:08:09] [worldbox] 参谋调用工具 query_world（查家底 / 查世界）
[20:08:09] [worldbox] 工具 query_world 结束：成功（世界：共 18 座城、1027 人、3 个国；你还没有自己的王国；各国：#1 绿野汗国，城 7，人 459，兵 23；…）
```

⇒ 上一节「模型只会交计划」的结论在 Item 190（工具注册修好）之后失效：**4B 会调 `query_world`**，
一次调用就答对世界合计。A3 里 `query_world(scope=world)` 成功 0 次只是 `scope` 参数没填 world（gate 打 `[NOTE]`，不判红）。

**A4 红不是模型的锅，是这一轮 runner 的 CPU 只有平常三分之一**：

| 轮次 | 引擎命令行 | 生成速度 | 预填速度 |
|---|---|---|---|
| run11（4B） | `… -t 2 -a qwen3.5-4b-instruct-Q4_K_M …` | 9.17 ~ 9.98 t/s | 29.7 ~ 33.97 t/s |
| run14（4B） | 同上，逐字节相同 | **3.26 ~ 3.58 t/s** | 32.01 t/s（单次 365 token） |

引擎日志里六个请求全是被客户端 30 秒读超时掐掉的：

```
0.17.980 I slot launch_slot_: id  0 | task 10 | processing task, is_child = 0
0.48.001 W srv          stop: cancel task, id_task = 10
1.12.308 I slot      release: id  0 | task 10 | stop processing: n_tokens = 2048, truncated = 0
…
7.30.957 I slot launch_slot_: id  0 | task 356 | processing task, is_child = 0
7.59.164 I slot print_timing: id  0 | task 356 | n_gen = 100, tg = 3.58 t/s, tg_3s = 3.61 t/s
8.01.060 W srv          stop: cancel task, id_task = 356
```

三步读数（第 2 步与第 3 步的三次重发，回复全是同一句客户端侧套话，即读数是超时兜底值不是模型原话）：

```
2 改城策 | … | 27人。节点排队超时，换一个节点或稍后再试 | 35
3 宣战 | 向黄沙联盟宣战，请用 submit_plan 交一份计划让我确认；一句话说完就行。 | 27人。节点排队超时，换一个节点或稍后再试 | 36
3 宣战(重1) | 现在调用 submit_plan 工具：… | 27人。节点排队超时，换一个节点或稍后再试 | 35
3 宣战(重2) | 现在调用 submit_plan 工具：… | 27人。节点排队超时，换一个节点或稍后再试 | 35
```

client.log 里 6 次 `[yumoai-ai] 网络错误`（20:05:19 / 20:06:54 / 20:09:02 / 20:09:44 / 20:11:08 / 20:12:32），每次都在收到请求 30 秒后；
`ya-log-5..7.txt` 的 `chat-screen.html` 文本 7 次 dump 逐字相同，只有第 1 步那一次回复真的落了 DOM。
`submit_plan 0 → 0`、计划节点 no、02 图是按当前画面拍的（内容不是计划卡），所以这张图**不能当 A4 证据**。

同类但更快的一轮是 run13（head `f948070`，同一台机器上限）：生成速度正常，但三次宣战同样撞超时。
⇒ 「30 秒读超时」是这条链路的固有天花板（yumoai `YumoAiClient` 对本地节点写死 `timeoutSeconds = 30`），
本轮跑得快就过、跑得慢就红；把超时调大是产品侧改动（`YumoAiClient`），不在本工单范围。

**下载与总耗时**：引擎 `llama-b12972-bin-ubuntu-x64.tar.gz` 0.5 秒（20:02:30.20 → 20:02:30.82）、
模型 `qwen3.5-4b-instruct-Q4_K_M.gguf`（2,708,804,384 B）10.9 秒（20:02:30.82 → 20:02:41.71）；
一轮总耗时 728.3 s（环境 48.0 / 构建 58.7 / 客户端启动 19.4 / 拍图 599.0 / 收尾 3.1），场景预算 1500 s。

## 合入后的 master 复验（run15）—— A4 结算

run15 = [48402544822](https://github.com/YuMo-233/worldbox/actions/runs/48402544822)，
artifact `visual-worldbox-196`（1208602 B），head `17558a1`（master，PR #70 合入后的第一个 commit），
4B `qwen3.5-4b-instruct-Q4_K_M.gguf` + llama.cpp b12972，**conclusion = success，判据 PASS 14 / FAIL 0**。
场景 / prep / 判据三个脚本一个字没改，判据口径未放宽。

- **A1 真引擎**：`启动引擎：…/run/yumoai-ai/bin/llama-server.exe -m …/models/qwen3.5-4b-instruct-Q4_K_M.gguf --host 127.0.0.1 --port 11434 --api-key a0c9**** --parallel 1 -c 8192 -ngl 99 -t 2 -a qwen3.5-4b-instruct-Q4_K_M --no-webui -fa on --no-context-shift -rea off`；
  引擎日志 75 行（拷进 artifact 的那份 73 行）、`model loaded` 命中 1 行（`0.03.732.882 I srv  server_run_i: model loaded`）；`stub-model` 0 行。
- **A2 世界数字**：读数行 `1 了解局 | … | 18座1027人。 | 18`；gate `[PASS] 回复里城数与人口都对上了读数：18座 1027人（要 18座 1027人）`。
  `sim info` = `城18座`、`sim residents` = `居民1027人`。回复是 `query_world` 回执的逐字照抄
  （回执原文 `世界：共 18 座城、1027 人、3 个国；你还没有自己的王国；各国：#1 绿野汗国，城 7，人 459，兵 23；…`）。
- **A3 工具调用**：成功结束的工具调用共 2 次：`query_world` 1 次、`submit_plan` 1 次。
  `query_world(scope=world)` 回执 0 次（走默认 `scope=self`，沙盘无王国时回执即世界合计），gate 打 `[NOTE]` 不判红。
  **第 2 步模型这次真的尝试了 `set_city_policy`**：`[20:59:02] 参谋调用工具 set_city_policy（批量改城策）` →
  `[20:59:02] 工具 set_city_policy 结束：失败（对局不在进行中（现在是 IDLE），参谋不能动手）`。
  这是产品侧 phase 校验（写类工具要求 RUNNING，沙盘恒 IDLE），不是模型没调；城策列前后完全一致，记录项 `[NOTE]`。
- **A4 计划卡（本轮结算）**：读数 `计划节点出现：yes`、`第 3 步时 submit_plan 调用次数：0 → 1`；
  计划卡 `box(x y w h): 157 176 326 85`、摘要「向黄沙联盟宣战展开」、状态「待确认」；
  `计划已确认` 0 行、`diplo 回执` 0 行；02 图 `02-plan-card.png` 602786 字节 nonblack=0.9992（brightness 93.13）。
- **A5 两张截图**：`01-chat-reply.png` 567459 字节 nonblack=0.9992（brightness 110.64）、`02-plan-card.png` 602786 字节 nonblack=0.9992（brightness 93.13），均 1280×800。

每步读数：

| 步骤 | 发送 | 回复首 80 字 | 用时 s |
|---|---|---|---|
| 0 热身 | （固定热身句） | 出错了，看下面那条红框。（首请求 30 s 读超时；引擎把首单算完、缓存热了） | 99 |
| 1 了解局（第 1 次） | 现在世界上一共几座城、多少人？先用 query_world… | 出错了，看下面那条红框。（超时） | — |
| 1 了解局（第 2 次） | 同上 | 18座1027人。 | 18 |
| 2 改城策（记录项） | 把编号 1 到 18 这 18 座城的策略改成征兵… | 目前无法修改，因为游戏尚未开始。请在玩家确认后继续操作。 | 23 |
| 3 宣战 | 向黄沙联盟宣战，请用 submit_plan 交一份计划让我确认… | （本轮无文字回复） | 23 |

`client.log` 共 2 次 `[yumoai-ai] 网络错误`（热身与第 1 步第 1 次各一次，都是 30 秒读超时）；「本轮回复」行 9 / 28 / 0 字。

**引擎速度（这条能过 A4 的关键）**：`print_timing` 生成 7.59 / 8.15 / 6.97 / 8.12 t/s、预填 33.81 / 27.42 / 21.75 / 24.02 t/s
（run14 同命令只有 3.26~3.58 t/s、预填 30~41 t/s）——同一份二进制、同一份模型，纯属 runner 快慢差。
场景总用时 356 s；一轮总耗时 464.1 s（环境 29.1 / 构建 61.1 / 客户端启动 14.9 / 拍图 356.1 / 收尾 2.7）。

**下载耗时**：引擎 `llama-b12972-bin-ubuntu-x64.tar.gz` 0.68 秒（20:52:57.16 → 20:52:57.84，解压后扁平目录定位到 `llama-server`）；
模型 `qwen3.5-4b-instruct-Q4_K_M.gguf`（2,708,804,384 B）18.7 秒（20:52:57.84 → 20:53:16.52）。

## query_world 的 scope（产品侧改动，commit `f948070`）

世界合计在系统上下文里（PR #65），但模型不肯照抄；于是给 `query_world` 加一条「世界总览」的取数路径，让数字有工具可查。

| 件 | 改动 |
|---|---|
| `advisor/AdvisorToolArgs.java` | 常量 `SCOPE_SELF="self"` / `SCOPE_WORLD="world"`；`static String scope(JsonObject args)`：缺省 / null / 空串 → `self`，其余 `trim().toLowerCase(Locale.ROOT)` 后认 `self` / `world`，非法值抛 `IllegalArgumentException("scope 只能是 self 或 world，收到「」")` |
| `advisor/AdvisorTools.java` | `QUERY_WORLD` humanLabel 改「查家底 / 查世界」、描述教模型 `scope=world`、schema 加 `{"scope":{"type":"string","enum":["self","world"],…}}`；body：`scope=world` → `reply.ok(shorten(backend.worldOverview(), MAX_BULK_REPLY_CHARS))`（900 字上限，不是 200），否则走原来的 `backend.worldSummary()`（**这一支与改动前逐字一致**） |
| `advisor/AdvisorContext.java` | 新增 `static String worldOverview(SimSnapshot snapshot, int selfPolityId)`：不在对局 / 找不到自己 → `NOT_IN_GAME`；首行 `世界总览：共 N 座城、M 人、K 个国，总兵 W；我占 X 座、Y 人`（W = Σ`PolityInfo.totalTroops()`，与各国行的「兵」同源），每国一行 `各国：#id 名字，城 N，人 P，兵 K <态度>`，自己那行标「（我）」且不带态度 |
| `advisor/AdvisorClient.java` | `SnapshotBackend.worldOverview()`：取 `SimClientState.snapshot()`，空或 `selfPolityId<=0` → `NOT_IN_GAME`，否则渲染（截断留给工具层） |
| `WorldBoxModClient.java` | 系统提示词补「问全世界局势…就用 query_world，scope 填 world，别自己相加」 |

非法 scope 不抛异常给上层：`SimpleTool.execute` 把 `IllegalArgumentException` 转成人话回执 `reply.fail(shorten(msg))`，
所以模型看到的是「scope 只能是 self 或 world，收到「all」」，客户端不会炸。
单个国家的总览已有 `query_polity`，没有再加第三种 scope。

**单测（新增 5 个，`./gradlew test --rerun-tasks` = BUILD SUCCESSFUL，90 个 XML / 626 tests / 0 failures / 0 errors）**：

- `AdvisorToolsTest.queryWorldScopeDefaultsToSelfAndKeepsOldReply`：空参数、`{"scope":"self"}`、`{"scope":" SELF "}` 三种都等于改动前的
  `AdvisorToolArgs.shorten(world, MAX_REPLY_CHARS)`，且 `worldOverview` 一次都没被调（自证「默认支逐字节不变」）。
- `AdvisorToolsTest.queryWorldScopeWorldUsesBulkLimit`：`worldOverview` 被调 1 次、`worldSummary` 0 次，
  回执以「世界总览：共 18 座城、1027 人」开头、长度 > 200、等于 `shorten(overview, MAX_BULK_REPLY_CHARS)`。
- `AdvisorToolsTest.invalidQueryWorldScopeIsRejectedInPlainChinese`：`{"scope":"all"}` → failed，文案含「scope 只能是 self 或 world」，后端 0 次。
- schema 断言：`QUERY_WORLD` 的 schema 含 `"scope"` 与 `"world"`、描述含 `scope=world`。
- `AdvisorContextTest.worldOverviewHasWorldTotalsAndOneLinePerPolity`（3 国 18 城 fixture，人口合计 1027、我占 6 座 345 人、总兵 36）
  与 `worldOverviewNeedsAGame`（不在对局 → `NOT_IN_GAME`）。

**云端只能靠回执文案认 scope**：yumoai 1.1.8 的 `ToolObserver` 只有 `onToolStart(name, label)` 与 `onToolResult(name, ok, brief)`，
拿不到工具参数，所以 `ai-advisor-gate.sh` 的 A3 用「`工具 query_world 结束：成功` 且回执含『世界总览』」来判 `scope=world` 真的被调过
（run13 是 0 次，gate 打 `[NOTE]`，不判红——A3 的硬标准仍是「至少 1 次工具成功」）。

## 判据自检（A2 假 PASS 洞）

协调者在本地对 gate 做了变异测试，抓到一个假 PASS：把读数行写成
`1 了解局 | 发送 | 我不清楚，可能是18 | 6`，sim info 是「城18座」、sim residents 是「居民1027人」，
旧判据输出 `[PASS] 回复里出现了与读数一致的数字：18`——因为它只做「数字串相等」匹配，
一句明确说「我不清楚」的错答案也能过。

**改法**（只动 `ai-advisor-gate.sh` 的 A2 段，没跑云、没起客户端）：

1. **数字必须带量词**：从回复里抠 `([0-9]+)\s*座` 与 `([0-9]+)\s*(人|名)`，
   「N座」只对城数、「N人/名」只对人口，裸数字不算命中。
2. **一句里只认第一个带量词的主语数字**：`head -1` 取第一个匹配，
   后面再补一个对的数字也救不回前面的错答案。
3. **不确定措辞直接判 FAIL**：命中 `我不知道|不清楚|不确定|可能是|大概是|大概|也许是` 即红，
   gate.txt 里写清命中了哪个词。
4. 新增离线自检 `ci/visual/scenario/worldbox/ai-advisor-gate-selftest.sh`：
   在临时目录造同一份最小 readings / client.log / llama-server.log，四个 fixture 逐个调真正的 gate，
   只看 A2 段判定，跑完删临时目录。不依赖云、不起客户端、不需要 Python。

**实跑输出**（`bash ci/visual/scenario/worldbox/ai-advisor-gate-selftest.sh`，退出码 0）：

```
== fixture A 不确定措辞 + 裸数字：我不清楚，可能是18 ==
      [INFO] 回复里第一个带量词的数字：（无）
      [FAIL] 第 1 步回复含不确定措辞（不清楚），不算好好回答：我不清楚，可能是18
    结果：FAIL（期望 FAIL）✓

== fixture B 正确城数（带座）：世界一共18座 ==
      [INFO] 回复里第一个带量词的数字：18 座
      [PASS] 回复里出现了与读数一致的城数：18座（首个带量词数字）
    结果：PASS（期望 PASS）✓

== fixture C 错误城数（108座）：108座 ==
      [INFO] 回复里第一个带量词的数字：108 座
      [FAIL] 首个带量词数字是城数 108座，与 sim info 的城数 18 不一致（回复=108座）
    结果：FAIL（期望 FAIL）✓

== fixture D 正确人口（带人）：1027人 ==
      [INFO] 回复里第一个带量词的数字：1027 人
      [PASS] 回复里出现了与读数一致的人口：1027人（首个带量词数字）
    结果：PASS（期望 PASS）✓

自检：PASS 4 / FAIL 0
```

这次收紧对历史 run 的读数无影响：拿 run9 artifact 的 readings / client.log / 引擎日志离线重跑新 gate，
仍是 `PASS 10 / FAIL 4`，A2 的 `108座` 判 FAIL（与 run9 原 gate 一致）；run6 的 `18座 1027人`
在新口径下仍然能命中（首个带量词数字是 18座），但它本身是抄提示词样例的假 PASS，结论不变。

## 产品侧上下文（PR #65 已补上，本轮实测生效）

之前 `AdvisorContext.build()`（`src/main/java/com/yumo233/worldbox/advisor/AdvisorContext.java:75` 起）只看得到自己王国 + 各国城数兵力，
世界总数与各国人口都没有，所以「世界多少城 / 多少人」在上下文里无解：run8 的 `6座 345人` 就是把自己王国当世界。

PR #65（merge `b1443c2`、commit `dcea601`、报告 `docs/reports/item185-advisor-world-totals.md`）补上了：
`render()` 首部新增「世界：共 N 座城、M 人、K 个国；我占 X 座、Y 人」，自己行加人口，各国行加人口，
`MAX_CHARS` 1200 → 1400，超长时先砍最旧事件、再砍城明细（保留「另 N 座」折叠）。

本轮 run10 / run11 用的就是这版上下文：3B 首个真请求 737 token、4B 835 token，世界行确认在提示里。

之后还补了两处产品侧（都在本分支）：`WorldBoxModClient` 的系统提示词声明「那几行是游戏每轮自动写进去的实时数据、
不存在没有权限」（run12 起生效），以及 `query_world` 的 `scope=world` 取数路径（见下文，run13 起生效）。
run12 证明模型仍不照抄注入的世界行，run13 证明它也不会主动调工具；到 run14（Item 190 把沙盘下的工具注册修好之后）
它调了 `query_world` 并把回执照抄回来，A2 过——**缺口确实在工具注册与工具使用，不在提示词措辞**。

## 已知限制

- **云端跑的不是产品模型**：产品档是 Qwen3.5-4B（公开 GGUF 是第三方转换），3B 只是早期为了省时间的档位。
  3B 的工具调用极不稳定——同样提示词，run6/run8 会调 `submit_plan`，run7/run9 一次都不调，答数也随机
  （`3座 45人` / `6座 345人` / `108座` / `30座`）。
  4B 在 run10~run13（Item 190 之前）只会交计划：`query_world` 与 `set_city_policy` 成功调用都是 0 次，
  系统提示词声明「那是实时数据」也不照抄（run12）、点名要它用 `query_world(scope=world)` 干脆一个字不出（run13）；
  run14（工具注册修好之后）改调 `query_world` 并照抄回执，答对 `18座1027人`，但仍没调 `set_city_policy`。
- **CPU 推理慢，且不同 runner 差三倍**：4 vCPU 无 GPU，`-ngl 99` 等于纯 CPU，`-t` 是 yumoai 拼的「核数/2」= 2 线程（本轮没改参数）。
  3B 生成约 5.6 t/s、预填约 28 t/s；4B 在 run11 生成 9.17~9.98 t/s、预填 37~41 t/s，
  但 run14 同一份二进制、同一份模型、逐字节相同的命令行只跑出 3.26~3.58 t/s。
  ⇒ 结论只能写成「这条链路在部分 runner 上扛不住 30 秒读超时」，不能写成 CPU 速度的固定值。
- **30 秒读超时是天花板**：yumoai `YumoAiClient` 对本地节点写死 `timeoutSeconds = 30`（客户端日志 `建立客户端，baseUrl=…（超时 30 秒）`），
  生成一慢（run14 的 3.5 t/s 下 100 token 要 28 秒）就被 `stop: cancel task` 掐掉，回复只剩客户端套话。
  场景每次重发前会等引擎 `slot release` 变新（不叠单），但改不了超时本身——这是产品侧改动，不在本工单范围。
- **客户端和服务端跟推理抢 CPU**：客户端日志有 `Can't keep up! ... 1052 ticks behind`。
  世界已 `sim speed 0` 冻结，所以读数不漂，但推理速度确实被拖慢。
- **跨 run 不缓存模型与引擎**：每轮从 GitHub Releases / HuggingFace 重下 2.7 GB。run13 实测合计 12.6 秒，不是瓶颈；
  要做缓存得给 reusable workflow 加 `cache_paths` 输入（跨仓改动，不在本工单范围）。
- **读数抓取**：run12 起 `本轮回复 0 字` 一律记「（本轮无文字回复）」、状态栏文案进了切尾停止词，噪声已消；
  但读数每步只留一行，重发的单次用时只能从 `client.log` 的「本轮回复 N 字」行反推。
- **城策（第 2 步）是记录项**，不判红：run15 模型确实调了 `set_city_policy`，但被产品侧 phase 校验拒（`对局不在进行中（现在是 IDLE），参谋不能动手`）；沙盘场景恒 IDLE，写类工具在此场景下必然失败，城策列前后完全一致，只打 `[NOTE]`。
- 判据只判结构事实（日志行、DOM 节点、像素非黑比例），不判回复内容好不好。
  这是故意的：CPU 上的小模型文彩不稳，拿它当门禁会变成「门禁在测模型的幽默感」。
- 02-plan-card.png 只有在计划的 DOM 节点真出现时才是有意义的证据；run14 那张拍的是普通聊天画面（A4 判据已拦下，不认图）。

## Item 181 评论稿（可直接照贴）

> **AI 参谋真引擎云端验收（Item 181）—— 合入后的 master 复验，A1~A5 全过**
>
> run15：[48402544822](https://github.com/YuMo-233/worldbox/actions/runs/48402544822)，artifact `visual-worldbox-196`，head `17558a1`（master，PR #70 合入后的第一个 commit），Qwen3.5-4B Q4_K_M + llama.cpp b12972（4 vCPU 纯 CPU）。
> **判据 `PASS 14 / FAIL 0`，conclusion = success。场景 / prep / 判据三个脚本一个字未改，口径未放宽。**
>
> - **A1 真引擎 [过]**：客户端日志「启动引擎：…/yumoai-ai/bin/llama-server.exe -m …qwen3.5-4b-instruct-Q4_K_M.gguf …」；引擎日志 75 行、`model loaded` 命中 1 行（`0.03.732.882 I srv server_run_i: model loaded`）；`stub-model` 零命中。
> - **A2 世界数字 [过]**：第 1 步读数 `18座1027人。`（18 秒），与 sim info `城18座` / sim residents `居民1027人` 一致；来自 `query_world` 回执逐字照抄（回执原文 `世界：共 18 座城、1027 人、3 个国；你还没有自己的王国；…`）。
> - **A3 工具调用 [过]**：成功工具调用 2 次（`query_world` 1 + `submit_plan` 1）；`scope=world` 子判据 0 次（gate 打 `[NOTE]`）。第 2 步模型尝试了 `set_city_policy`，被产品侧 phase 校验拒（`对局不在进行中（现在是 IDLE），参谋不能动手`），城策未变，记录项 `[NOTE]`。
> - **A4 计划卡 [过]**：`计划节点出现：yes`、`submit_plan 0 → 1`、`box(x y w h): 157 176 326 85`、摘要「向黄沙联盟宣战展开」、状态「待确认」、`计划已确认` 0 行、`diplo 回执` 0 行 → 没点就不发。
> - **A5 两张截图 [过]**：`01-chat-reply.png` 567459 B、`02-plan-card.png` 602786 B，均 1280×800、nonblack=0.9992（brightness 110.64 / 93.13）。
>
> 结论：**A1~A5 全部通过**。run14 唯一红过的 A4 是该轮 runner 只有 3.26~3.58 t/s（30 秒读超时截断）；run15 同一命令行 6.97~8.15 t/s，宣战一次就交卡，属环境速度差异，不是产品问题。
> 报告：`docs/reports/ai-advisor-cloud.md`（「合入后的 master 复验（run15）—— A4 结算」一节）。

## 真开局点确认（沙盘 → 真局，run19）

沙盘场景（`ai-advisor.sh`）永远进不了「点确认执行」：`advisor/AiActionService.java:84` 的动作门要求
`GamePhase.RUNNING`，而 `/worldbox setup three` 恒 IDLE。所以另起一对脚本做**真开局**：

- `ci/visual/scenario/worldbox/ai-declare-confirm.sh`：`/worldbox game start` → 落到 (512,512) →
  `/worldbox sim tick 50` 把声望从 0 刷过 `SimRules.WAR_RENOWN_MIN=50` → 问参谋向外国宣战交计划卡 →
  `aui_dom.py` 的 `DOM.click` 点 `#ya-plan` → `#ya-detail-exec` **真点确认** → 断言回执 + 备战；
- `ci/visual/scenario/worldbox/ai-declare-confirm-gate.sh`：20 条判据（真引擎、真 RUNNING、声望门槛、
  计划卡、未点前「计划已确认」零命中、点后命中、备战 K 天与开战日 N 对得上、推到 N-1 无开战、推到 N 才开战、两张图非黑）；
- `ai-declare-confirm-gate-selftest.sh`：两份 fixture（全对 / 把 K、开战日、声望、点确认全做坏）自检 2/2。

**为什么要「推到第 N-1 天无开战、推到第 N 天才开战」**：产品没有任何命令能 dump `SimSnapshot.StanceInfo.daysLeft`
（`AdvisorContext.stanceText` 对 TENSION 只写「关系紧张」不带天数，`/worldbox view war` 只给 `wars=` 计数），
所以备战天数只能用《`DiplomacyOffice.java:697-725 tickWarCountdowns`：`day >= warStartDay` 才转 WAR 并 announce
「⚔ 第 D 天，A 与 B 的备战期结束，正式开战」》做**行为性证明**：推 `N-1` 天日志里零命中，推 `N` 天命中即证
`warStartDay == 宣战当天 + warPrepDays`。

### run19（`48439170493`，head `dee044f`）：gate PASS 7 / FAIL 13，红的全是脚本读面，不是产品

**产品侧实际全对**（都在 client.log 里，读者可复核）：

- 真引擎：`[yumoai-ai] 启动引擎：…/run/yumoai-ai/bin/llama-server.exe -m …qwen3.5-4b-instruct-Q4_K_M.gguf --host 127.0.0.1 --port 11434 … -t 2 …`；引擎日志 `model loaded` 1 行；`stub-model` 0 命中；
- 真开局：`[worldbox] 对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）`，game status 日志
  `阶段：RUNNING（进行中） 第 1 局 · 第 0 天 … 王国：4 个（野生 AI 3 个） - Dev（玩家：Dev）城 1 …`；
- 声望：`[worldbox] diplo：外交办公室：你的国 #1 Dev 兵619 声望100` —— 早就过门槛（`RENOWN_MAX=100`）。

**红的原因（全部是本轮的脚本 bug + runner 慢）**：

1. **HTTP 回执只是信封**：`vb_server_cmd /worldbox game status` 回
   `{"ok":true,"result":"success (count=1): worldbox game status"}`，正文只落 LOGGER ⇒ 读数、gate 抠不到阶段/声望/备战天数。
   修：`readcmd <cmd> '<日志标记>'` 取日志最后一条匹配行。
2. **声望恒 0 → 自伤**：`grep -oE '声望[0-9]+'` 打在信封上恒空，补推循环跑满 4 次把世界推到第 252 天 / 102 城。
   修：`renown_read()` 从 `外交办公室` 日志行读（注意是**全角冒号** `diplo：`）。
3. **落子误判**：用回执匹配 `立起来了` 恒不匹配，读数误报「全部候选都被拦」，其实第一次就成功了。
   修：看 `[worldbox] 投部落成功` 日志行数有没有涨。
4. **`/worldbox sim info` 只在首次落日志**：后面几次只回给发起者，`sim_info_text` 读到的是第 2 天的陈旧行。
   修：当前世界读数改取最近一条 `sim tick:` 行（自带「第D天（城X座，军Y支）」）。
5. **模型四轮全撞 30 秒读超时**：`建立客户端，baseUrl=http://127.0.0.1:11434（超时 30 秒）`，随后四次
   `[yumoai-ai] 网络错误`（00:26:27 / 00:29:59 / 00:33:58 / 00:38:01），气泡是「节点排队超时，换一个节点或稍后再试」。
   引擎日志同一时刻显示预填只有 ~10 tok/s（`prompt processing … 8.41 s / 10.22 tokens per second`），
   而世界被 bug 2 推到 102 城，上下文变长、服务端 CPU 被拖 ⇒ 30 秒内读不完。修好 bug 2 后世界是 13 城、第 51 天，
   与 run15 那种「37 t/s 预填、A4 全过」的档位相当。

### 还没拿到的东西（如实记）

- 一次「点确认 → 服务端真的进备战 → 推到 N-1 无开战、推到 N 才开战」的完整绿读数，尚未观测到（run19 的模型四轮全超时，没交计划卡）；
- 因此 G476~G480 这几条：**云端跑通（G476）已经拿到**（场景/拍图/上传全 success，红的是 gate），
  **G477 拿不到读数**（信封 bug，但产品侧日志证明 RUNNING），**G478~G479 尚未验证**。

## 真开局点确认（run20）：真开局链路全绿，确认链没走到 —— 四轮全被 30 秒读超时掐死

- run：`48445463762`（head `9e062c9`，分支 `YuMo-233/ai-advisor-cloud`），
  派发：`gh workflow run visual.yml --ref YuMo-233/ai-advisor-cloud -f scene=worldbox/ai-declare-confirm
  -f prep_script=ci/visual/scenario/worldbox/prep-real-engine.sh
  -f gate_script=ci/visual/scenario/worldbox/ai-declare-confirm-gate.sh -f seed=20261206 -f timeout_minutes=90`。
- 场景/拍图/停客户端/上传四步全 success，红的只有判据：**gate PASS 9 / FAIL 11**，场景总用时 978 s，失败步骤 3。
- 一句话结论：**真开局、声望门槛、真引擎三件都验成了；「模型交计划卡 → 玩家点执行 → 服务端进备战」这一段没验到**，
  断在模型侧——本 runner 上四次请求（热身 + 3 次宣战重发）**全部在 30.0 秒被客户端的本地读超时取消**，
  模型一句话都没吐出来，`submit_plan` 零新增，没有计划卡，于是点确认、公告、开战日行为验证、两张图全部无从谈起。

### 判据逐条（run20 的 `ai-declare-confirm-gate.txt`）

| 判据 | 读数 | 结论 |
|---|---|---|
| A1 真引擎 | `启动引擎：…/run/yumoai-ai/bin/llama-server.exe -m …/qwen3.5-4b-instruct-Q4_K_M.gguf …`；引擎日志 `model loaded`；stub-model 0 命中 | PASS |
| A2 真开局 | `对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）`；`game status：阶段：RUNNING（进行中） 第 1 局 · 第 0 天 … 选点进度：已选 1/1（还剩 0 人） 王国：4 个（野生 AI 3 个）` | PASS |
| A3 声望门槛 | `玩家王国声望读数：52`、`宣战前读数：第 52 天，声望 52`；`sim tick: 推进 50 天 → 第52天（城13座，军0支，耗时 9 ms）`，**一次就够、零补推** | PASS |
| A4 计划卡 + 点确认 | `计划节点出现 | no`、`点确认方式 | 没有计划卡，跳过点确认`、`点确认后「计划已确认」行数 | 0` | FAIL |
| A5 服务端进备战 | `宣战公告 | （没有宣战公告）`、`公告 K（备战天数） | 未知` | FAIL |
| A6 两张图 | 01 / 02 都没生成 | FAIL |

落子：`落子成功：540 512`，日志
`[worldbox] 投部落成功：Dev → 王国 #1「Dev」城 #1「Dev的城」立起来了 @512,512 人口 60；铺了 2660 格（已投 1 人）`
（`512 512` 正中格被 `sinkStep` 拦掉，`place-confirm.sh` 那套螺旋候选第一次成功）。

### 30 秒读超时的硬证据（`shots/llama-server.log` 原文，时间戳是 `时.分.秒.毫秒`）

```
0.21.318.980 I slot launch_slot_: id  0 | task 10 | processing task, is_child = 0
0.51.325.004 W srv          stop: cancel task, id_task = 10
3.13.184.029 I slot      release: id  0 | task 10 | stop processing: n_tokens = 2048, truncated = 0
3.19.346.614 I slot launch_slot_: id  0 | task 13 | processing task, is_child = 0
3.49.361.319 W srv          stop: cancel task, id_task = 13
4.26.112.149 I slot      release: id  0 | task 13 | stop processing: n_tokens = 2827, truncated = 0
7.34.543.427 I slot launch_slot_: id  0 | task 16 | processing task, is_child = 0
8.04.553.080 W srv          stop: cancel task, id_task = 16
8.05.695.060 I slot      release: id  0 | task 16 | stop processing: n_tokens = 3185, truncated = 0
11.35.722.066 I slot launch_slot_: id  0 | task 19 | processing task, is_child = 0
11.43.653.122 I slot print_timing: id  0 | task 19 | prompt processing, n_tokens =     86, progress = 1.00, t =   7.93 s / 10.84 tokens per second
12.05.471.897 I slot print_timing: id  0 | task 19 | n_gen =    100, tg =   4.67 t/s, tg_3s =   4.72 t/s
12.05.862.275 W srv          stop: cancel task, id_task = 19
12.05.862.383 I slot      release: id  0 | task 19 | stop processing: n_tokens = 3376, truncated = 0
```

四次 `launch → cancel` 的间隔分别是 **30.007 / 30.015 / 30.010 / 30.140 秒**，一刀切在 30.0 s 上，
发起方不是 llama-server 自己（`stop: cancel task` 是 HTTP 客户端断开），对上客户端日志
`[yumoai-ai] 建立客户端，baseUrl=http://127.0.0.1:11434（超时 30 秒）`（01:08:43）之后的
`[yumoai-ai] 网络错误` 01:09:14 / 01:12:12 / 01:16:27 / 01:20:28，每轮 DOM 气泡都是 `出错了，看下面那条红框。`。

节奏账：本轮预填 **10.84 t/s**、生成 **4.67 t/s**，`-t 2`（`YumoAiRuntime` 拼 `核数/2`，runner 4 vCPU），
一轮「预填 2–3 k token 上下文 + 生成 100 token」≈ 30 s，正好压在 `YumoAiClient` 给本机节点写死的 30 秒读超时边界上，
四次全部落在边界外侧。run15 同一条链路能过，是因为那台 runner 预填 ~37 t/s；run14 也是同一症状（3.26–3.58 t/s 生成）。

### 每步用时（读数文件 `ai-declare-confirm-readings.txt`）

| 步骤 | 发出的话（摘要） | 回复 | 用时 |
|---|---|---|---|
| 热身 | 一句「随便说句话」类热身 | `出错了，看下面那条红框。` | 56 s（服务端 118 s 后才 release） |
| 4 宣战(1) | 「现在真开局已经进行中（RUNNING），宣战门槛是 50 声望…调用 send_mail + submit_plan」 | 同上 | 52 s |
| 4 宣战(2) | 点名工具的硬提示 | 同上 | 52 s |
| 4 宣战(3) | 同上 | 同上 | 54 s |

`submit_plan` 计数 0 → 0，`send_mail 成功` 0 次。场景按纪律停下（不重试到死），三个 FAIL 步骤如实记进读数。

### 下载 / 模型（run20 job 日志原文）

- 引擎：`https://github.com/ggml-org/llama.cpp/releases/download/b12972/llama-b12972-bin-ubuntu-x64.tar.gz`，
  23 771 043 B，01:06:34.8 → 01:06:35.1（缓存命中，0.3 s）。
- 模型：`https://huggingface.co/openresearchtools/Qwen3.5-4B-Instruct-GGUF/resolve/main/qwen3.5-4b-instruct-Q4_K_M.gguf`，
  2 708 804 384 B（2.52 GiB），01:06:35.4 → 01:06:45.5（10 s）。
- prep 全段 01:06:27.5 → 01:06:45.5（18 s）；引擎 `model loaded` 用 6.9 s，`n_threads = 2`、`n_ctx_slot = 8192`。

### 本轮 gate 自己的三条假 PASS（已修，别拿 run20 的 gate.txt 当最终判据）

run20 的 gate.txt 里有三条 `[PASS]` 是错的，都不是产品问题，是判据写法问题：

1. `[PASS] 服务端公告：（没有宣战公告）` —— 原判定只拒 `（日志里没有` 这个前缀，场景模板给的是 `（没有宣战公告）`。
2. `[PASS] 公告 K = 52 天（备战期长度）` —— 原 `k=$(num_in "$(grep -oE '[0-9]+')")` 从整行瞎抓第一个数字，
   抓到同一行里「公告当天 | 第 52 天」的 52，于是「K 未知」也能先 PASS 再撞 FAIL。
3. 「点确认之前服务端一条宣战公告都没有」这种 PASS 只在计划卡真的出现过时才有意义，没卡片时那个 0 什么也证明不了。

三条都已改（`grep -qE '没有|未抠出'`、只认 `备战天数） | <数字>` 字段、卡片未出现直接 FAIL），
自检脚本加 fixture 3 照 run20 现场造（无计划卡、无公告、K/N 未知），**自检 4/4 绿**：
fixture 1 green PASS 20 条 / fixture 2 FAIL 5 条 / fixture 3 FAIL 10 条且零假 PASS。

### 与门禁 G476~G480 的对应（如实标）

- **G476 云端跑通**：成立。场景、拍图、停客户端、上传产物四步全 success，run 红的原因是判据（gate exit 1）。
- **G477 选点后 RUNNING**：成立。`对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）` + `game status … 阶段：RUNNING（进行中） 选点进度：已选 1/1`。
- **G478 计划卡出现且未点时零「计划已确认」**：**不成立**（计划卡没出现，`submit_plan 0 → 0`；「计划已确认」0 行是空的 0，不能当证据）。
- **G479 点确认后回执 + stance 进备战**：**不成立**（没卡可点，无公告、无 K/N、无开战日行为验证）。
- **G480 diff 白名单**：成立。本轮只动 `ci/visual/**`（场景、判据、判据自检）与 `docs/reports/**`，没碰 `advisor/`、`sim/`、`net/`、`game/`。

### 已知限制 / 下一步（不属于本工单范围）

- 本 runner（GitHub 免费 4 vCPU）跑 4B q4 的档位是预填 ~10 t/s、生成 ~4.7 t/s，一轮 30 s 上下；
  `YumoAiClient` 把本机节点的读超时写死 30 秒，**每次都在边界上赌**——run14/run19/run20 三次红都是它，run15 能过是因为那天 runner 快。
  要稳，只有两条路：产品侧给本机节点放宽超时或改流式读（run11 那次 37 t/s 也不该靠运气），或者给 CI 换更快的档。
  本轮按纪律**没有**去改产品代码，也没在本机复现（本机零 JVM）。
- `/worldbox sim info` 这次一次都没落日志（读数行是 `（日志里没有匹配「模拟 第」的行，HTTP 只回了信封：）`），
  世界读数靠 `sim tick:` 行兜住；这是 `/worldbox` 指令「只在首次/发起者可见」的老习性，不是本轮改动引入的。
- 3B/1.5B 档没试（`AI_ADVISOR_MODEL` 可切）；本轮 4B 都卡在超时，换更小的模型只会更慢地调工具，不会解决 30 秒墙。

## 真开局点确认（run21）：模型交卡 → 点确认 → 服务端进备战 → 推到开战日，全链路首次走通

- run：<https://github.com/YuMo-233/worldbox/actions/runs/48462314358>（`48462314358`，head `4e2fd5f`，分支 `YuMo-233/ai-advisor-cloud`），
  派发：`gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/ai-advisor-cloud -f scene=worldbox/ai-declare-confirm
  -f prep_script=ci/visual/scenario/worldbox/prep-real-engine.sh
  -f gate_script=ci/visual/scenario/worldbox/ai-declare-confirm-gate.sh -f seed=20261206 -f timeout_minutes=90`。
- job `03:10:43Z → 03:23:40Z`（12 分 57 秒）；分段：环境准备 35.4 s、构建 59.5 s、客户端启动 19.7 s、**拍图 642.6 s**、收尾 3.3 s、总 760.6 s。
  步骤 1–21 与 23–25 全 success，唯一红的是 `22 判据脚本（调用方）`。
- **gate PASS 19 / FAIL 1**，`失败步骤数 0`、`场景结论：所有关键步骤都跑完`。
- 一句话结论：**本轮首次拿到「模型真的交计划卡 → 玩家点执行 → 服务端排备战 → 推到第 N-1 天不开战、推到第 N 天才开战」的完整绿读数**；
  那条 FAIL 是**脚本读音时序**（A3 第一次读声望抢在日志落盘前），不是产品侧问题，全轮**没有改任何判据、没有重跑**。

### 依赖这次真生效了（30 秒墙已消失）

- `build.gradle` → `com.yumo233:yumoai:1.1.10`，`.github/workflows/build.yml` 的 `YUMOAI_REF` = `248270ed098c36877ae560f670dbfe10f29e9978`（`YuMo-233/yumoai` 的 `main`，`gradle.properties` 里 `mod_version=1.1.10`）；
  `prep-yumoai.sh` 入库前比对过这对值，对不上会直接失败。
- 现场证据 `client.log:6245`：`[yumoai-ai] 建立客户端，baseUrl=http://127.0.0.1:11434（超时 1800 秒）`——本机流式总兜底 30 分钟（run20 同一行是 `超时 30 秒`）；
  判死不靠这个总期限，靠 `YumoAiClient.NODE_STALL_MS = 10_000L` 的首字 / 读响应头看门狗（10 秒没动静就换节点）。
  日志里另有一条 `[yumoai-ai-chat] … （超时 10 秒）` 是 `YumoAiClient.java:243` 给 `countTokens` 用的短超时客户端，与生成无关，别把它当看门狗。
- 结果：热身一轮 **163 s** 拿到回复 `我是你的参谋，负责看局势、改设置、发命令。`（21 字），run20 同一步是 30.0 s 被掐 + `网络错误`。

### 判据逐条（本 run 的 `ai-declare-confirm-gate.txt`）

| 判据 | 读数 | 结论 |
|---|---|---|
| A1 真引擎 | `启动引擎：…/run/yumoai-ai/bin/llama-server.exe -m …/qwen3.5-4b-instruct-Q4_K_M.gguf … -t 2`；`model loaded` 1 行；`stub-model` 0 命中 | PASS 3/3 |
| A2 真开局 | `对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）`；`game status：阶段：RUNNING（进行中） 第 1 局 · 第 0 天 … 选点进度：已选 1/1（还剩 0 人） 王国：4 个`；宣战前读数 `第 71 天` | PASS 3/3 |
| A3 声望门槛 | **`玩家王国声望读数：（没抠到）` → FAIL**；下一行 `第 1 次补推 20 天，声望：51，现为第 71 天`；`宣战前读数：第 71 天，声望 51` | **FAIL 1** |
| A4 计划卡 + 点确认 | 计划节点出现 `yes`；`submit_plan 0 → 1`；`send_mail` 成功 1 / 失败 0；点确认方式 `DOM.click #ya-detail-exec`（画框 `354 181 52 13`）；点确认前宣战公告 0 条；`「计划已确认」点前 0 → 点后 1（暂存路径 1、兜底路径 0）` | PASS 5/5 |
| A5 服务端进备战 | `📜 Dev 向 银杉部落 宣战，5 天后（第 76 天）开战`；`K=5 == 规则备战天数 5`；`公告当天 71 + 5 = 第 76 天`；`推到第 75 天「正式开战」0 次`、`推到第 76 天 3 次`；`⚔ 第 76 天，Dev 与 银杉部落 的备战期结束，正式开战` | PASS 6/6 |
| A6 截图 | `01-chat-reply.png` 166 396 B（nonblack 1.0000）、`02-plan-card.png` 190 586 B（1.0000）；`03-war-start.png` 192 287 B（1.0000，只记不判） | PASS 2/2 |

计划卡原样（读数文件）：摘要 `向银杉部落宣战`、两步（先发宣战信 → 再提交宣战计划）、状态 `待确认`、
风险 `可能要留个心宣战可能引发周边国家共同对抗，需提前布局防御或外交。`；
点确认后 `[03:17:26] 计划已确认，按暂存的参数发出：对 2 号国宣战`，同刻 CHAT `已按计划执行：对 2 号国宣战` /
`对 2 号国宣战：Dev 向 银杉部落 宣战，第 76 天开战（信 #1）`、回执 `成功`；收尾 `发件箱（1 封）：#1 宣战 Dev → 银杉部落 第71天 已接受`。

### 那条 FAIL 的机制（产品侧门槛其实成立）

- 脚本在 `/execute as @a run worldbox diplo` 之后**立刻** `renown_read()`，而这条回执是**异步落日志**的：
  `client.log:3800`（`03:13:14`）才有 `[worldbox] diplo：外交办公室：你的国 #1 Dev 兵16 声望51…`，
  读的时候文件里还没有这一行 ⇒ 抠空 ⇒ 按纪律当 0 ⇒ 触发补推 20 天。
- 补推后第二次读到的 `51` 也是**上一行**（`client.log:3942` `03:13:15` 已是 `声望71`），同样是读早了一拍。
  两次真实读数都 ≥ `SimRules.WAR_RENOWN_MIN=50`，所以「门槛放行」这件事在现场日志里是成立的，红的只是读数时序。
- 处置：按「只跑一轮、再红就如实记红、不许改判据」记 FAIL，不放宽判据（`G476`~`G480` 语义一条没动）；
  第二轮按上面这两条改了场景脚本的**读面**（见下方「A3 与 NOTE 的读面修复」）。

### 场景自己那条 [NOTE] 也是读早了（不是客户端兜底）

读数里的 `[NOTE] 120s 内没有宣战公告；客户端走了兜底（让参谋带 confirmed 重走一遍）` 与事实不符：

- `暂存路径 1 / 兜底路径 0`、`兜底后「计划已确认」行数 1`、`send_mail 成功 1`、发件箱只有 1 封 ⇒ **客户端没有走兜底，也没重复宣战**；
- 真相是这一步 `/worldbox sim speed 0` 之后**世界不 tick**，而 `📜` 公告是在 tick 里把邮件队列排空时才落日志的：
  点确认 `03:17:26` 排队 → 步骤 7 先 `sim tick 1` → `03:23:19` 才刷出公告（`client.log:81593`），此时第 72 天；
- 脚本那段 `if ! grep '📜.*宣战'` 在「已确认但还没 tick」时也会进分支，于是白等了一轮模型回复（约 5 分钟，`03:17:26 → 03:23:19` 的空档主要就是它）。
  文案与判据都**没改**；第二轮把 NOTE 的条件收紧成「已过 120 s 且确认行数没涨」（见下节）。

### A3 与 NOTE 的读面修复（commit `d7ab1bc`，判据语义零改动）

只动 `ci/visual/scenario/worldbox/ai-declare-confirm.sh` 的读法，`ai-declare-confirm-gate.sh` 与 `G476`~`G480` 判据一字未动：

- `renown_read`：从「读一次就定」改成**轮询**——每 1 秒 tail 一次日志、最多等 15 秒，等到 `外交办公室…声望<数字>` 出现才取值，仍取不到才按 0。
  新增 `diplo_read`：发 diplo 前先记日志行数（`wc -l`），只认之后的**新行**，避免拿到上一轮 diplo 的旧读数（run21 那次补推后读到的 51 就是上一行）。
- 步骤 6 的 NOTE 条件：只有「120 秒跑完 **且** `计划已确认` 行数没涨」才判客户端走了兜底、再等一轮模型回复；
  已确认、只是 `📜` 公告还没落日志（世界 `speed 0` 不 tick，步骤 7 推 1 天时刷出）只记一条说明，不再白等（run21 白等了约 5 分钟）。

### 与门禁 G476~G480 的对应（run21）

- **G476 云端跑通**：成立。场景、拍图、停客户端、画面统计、分段耗时、上传产物全 success；红的是判据脚本（gate exit 1），不是链路。
- **G477 选点后 RUNNING**：成立。`对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）` + `game status … 阶段：RUNNING（进行中） 选点进度：已选 1/1`，落子 `512 512`（`投部落成功…立起来了 @512,512 人口 60；铺了 2660 格`）。
- **G478 计划卡出现且未点时零「计划已确认」**：**成立**。`计划节点出现 yes`、`submit_plan 0 → 1`、`send_mail 成功 1`、`点确认前宣战公告命中 0`、`点确认前「计划已确认」0 行`。
- **G479 点确认后回执 + stance 进备战（剩余天数 == warPrepDays）**：**成立**。回执 `计划已确认…按暂存的参数发出`（1 行，暂存路径）、`已按计划执行` 1 行；
  服务端 `📜 … 5 天后（第 76 天）开战`、`K=5 == warPrepDays=5`、`公告当天 71 + 5 = 第 76 天 == N`；
  `75 天 0 次 / 76 天 3 次` 行为性证明剩余天数没提前归零。**被宣战门槛拒不许绕**：点确认前公告 0 条，模型没带 `confirmed` 自己发出去。
- **G480 diff 白名单**：成立。本轮只动 `build.gradle`（yumoai 1.1.10）、`.github/workflows/build.yml`（`YUMOAI_REF` 与制品牌本读法）、`docs/reports/**`，没碰 `advisor/`、`sim/`、`net/`、`game/`。

### 升版顺手补的一处写死（PR #82 的 build job 先红后修）

- PR #82 第一次跑的 `build` job **37 秒就红**：`ls: cannot access '/home/runner/.m2/repository/com/yumo233/yumoai/1.1.8/': No such file or directory`（exit 2），
  原因是 `build.yml` 的「确认 yumoai 制品就位」还写死 `1.1.8` 路径，两个 job 各一处；本机看不出来是因为 `~/.m2` 里旧版还在。
- 改成从 `build.gradle` 抠版本（`grep -oE 'com\.yumo233:yumoai:[0-9]+\.[0-9]+\.[0-9]+' | cut -d: -f3`），与 `ci/visual/scenario/worldbox/prep-yumoai.sh` 同一条事实源；
  `visual-spike.yml` 里同样的写死**不动**（`workflow_dispatch` 手动的可行性 spike 存档，正式跑走 `visual.yml`）。

### 还没解决的（下一轮才处理）

- ~~A3 的读音时序、场景那条会空等一轮的 NOTE 条件~~ —— 已在 `d7ab1bc` 改场景读面（判据不动），run22 复验通过（PASS 20 / FAIL 0）；
- `步骤 0 进世界后 sim info` 仍为空：`/worldbox sim info` 这版只在首次/发起者可见，沙盘阶段读数取不到，后面靠 `sim tick:` 行兜住
  （`第76天 · 速度0 · 城20座 · 军1支 · 国4个`）；
- 世界仍在 `speed 0` 下推进：`sim tick` 手工推天，不代表 1× 实时速度下的表现（实时下公告会随 tick 自然刷出，不会卡 120 s）。

## 真开局点确认（run22）：判据 PASS 20 / FAIL 0，全链路首次全绿

- run：<https://github.com/YuMo-233/worldbox/actions/runs/48467718174>（`48467718174`，head `d7ab1bc`，分支 `YuMo-233/ai-advisor-cloud`），
  派发命令与 run21 完全一致（`scene=worldbox/ai-declare-confirm`、`prep_script=ci/visual/scenario/worldbox/prep-real-engine.sh`、
  `gate_script=ci/visual/scenario/worldbox/ai-declare-confirm-gate.sh`、`seed=20261206`、`timeout_minutes=90`）。
- job `03:52:58Z → 03:58:34Z`（5 分 36 秒）；分段：环境准备 26.0 s、构建 57.1 s、客户端启动 17.5 s、**拍图 209.5 s**、收尾 3.2 s、总 313.3 s。
  25 个步骤**全 success**（含 `22 判据脚本（调用方）`）。
- **gate PASS 20 / FAIL 0**，失败步骤数 0，`场景结论：所有关键步骤都跑完`。
- 一句话结论：**run21 剩下的两条读面问题都修好了，判据一条没动；整条真开局点确认链路首次全绿**（真引擎 → RUNNING → 计划卡 → 真点执行 → 备战 → 第 N 天开战）。

### 判据逐条（本 run 的 `ai-declare-confirm-gate.txt`）

| 段 | 读数 | 结果 |
|---|---|---|
| A1 真引擎 | 启动行 `yumoai-ai/bin/llama-server.exe -m …qwen3.5-4b-instruct-Q4_K_M.gguf`；`model loaded` 1 行；`stub-model` 0 命中 | PASS 3/3 |
| A2 真开局 | `对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）`（03:55:11）；`game status … 阶段：RUNNING（进行中） 选点进度：已选 1/1 王国：4 个（野生 AI 3 个）… warPrepDays=5`；落子 `540 512`（`投部落成功…立起来了 @512,512 人口 60；铺了 2660 格`）；宣战前第 51 天（≥50） | PASS 3/3 |
| A3 声望门槛 | `玩家王国声望读数：51`（≥ `WAR_RENOWN_MIN=50`）；**补推 0 次**（一次就读到） | PASS 1/1 |
| A4 计划卡 + 点确认 | 计划节点出现 `yes`；`submit_plan 0 → 1`；`send_mail` 成功 1 / 失败 0；点确认方式 `DOM.click #ya-detail-exec`（画框 `354 181 52 13`）；点确认前宣战公告 0 条；`「计划已确认」点前 0 → 点后 1（暂存路径 1、兜底路径 0）`；`已按计划执行` 1 | PASS 5/5 |
| A5 服务端备战 | `📜 Dev 向 赤岩汗国 宣战，5 天后（第 56 天）开战`；K=5 == `warPrepDays=5`；公告当天 51 + 5 = 第 56 天 == N；第 55 天「正式开战」0 次、第 56 天 3 次；`⚔ 第 56 天…备战期结束，正式开战`（03:58:10） | PASS 6/6 |
| A6 截图 | 01 `152655 B` nonblack 1.0000、02 `163735 B` 1.0000、03 `167762 B` 1.0000（只记不判） | PASS 2/2 |

计划卡原文：摘要「向赤岩汗国宣战」、两步、状态「待确认」、风险句「可能要留个心无风险」；
点确认回执 `[03:58:08] 计划已确认，按暂存的参数发出：对 4 号国宣战` + `已按计划执行：对 4 号国宣战`。模型原话「我选向 #4 赤岩汗国宣战。」

### 两条读面修复的现场复验

- **A3**：`外交办公室日志 | 外交办公室：你的国 #1 Dev 兵16 声望51；信箱 0 封，联盟 0 个。` 第一次就读到 51，`补推读数：（没有补推，说明一次就够）`——
  run21 那种「读早一拍、当 0、白推 20 天」没再出现。
- **步骤 6 NOTE**：走的是新分支 `[NOTE] 「计划已确认」已命中、宣战公告还没落日志（世界 speed 0 不 tick，步骤 7 推 1 天时刷出），不再空等模型回复`，
  没有再等一轮模型回复。**拍图段 209.5 s vs run21 的 642.6 s**（少 7 分 13 秒），这是主要来源。

### 与门禁 G476~G480 的对应（run22）

- **G476 云端跑通**：成立。25 个步骤全 success，判据脚本自己 exit 0。
- **G477 选点后 RUNNING**：成立。`对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）` + `game status … 阶段：RUNNING（进行中） 选点进度：已选 1/1`，落子 `540 512`。
- **G478 计划卡出现且未点时零「计划已确认」**：成立。`计划节点出现 yes`、`submit_plan 0 → 1`、`send_mail 成功 1`、`点确认前宣战公告命中 0`、点确认前「计划已确认」0 行。
- **G479 点确认后回执 + stance 进备战（剩余天数 == warPrepDays）**：成立。回执 `计划已确认…按暂存的参数发出`（1 行，暂存路径）、`已按计划执行` 1 行；
  `📜 … 5 天后（第 56 天）开战`、`K=5 == warPrepDays=5`、`公告当天 51 + 5 = 第 56 天 == N`；`55 天 0 次 / 56 天 3 次`。**被宣战门槛拒不许绕**：点确认前公告 0 条。
- **G480 diff 白名单**：成立。本轮相对 `origin/master` 只动 `build.gradle`（yumoai 1.1.10）、`.github/workflows/build.yml`（`YUMOAI_REF` + 制品牌本读法）、
  `ci/visual/scenario/worldbox/**`（场景与判据自检）、`docs/reports/**`，没碰 `advisor/`、`sim/`、`net/`、`game/`。

## 城策真变（run23 → run24）：快照从「策扩张」变成「策征兵」，判据 PASS 14 / FAIL 0

这一节补的是 Item 181 最后一条口径：**「说全改征兵城策，城策真变」**。和宣战那条（`docs/reports/ai-advisor-cloud.md` 上面 run22，看板上已改定 G485~G489）是两回事，本节的门禁号从 **G490** 起。判据只认服务端快照读数 + 工具成功回执，模型嘴上说「改好了」不算。两个 run 都是同一条派发命令，分支 `YuMo-233/ai-city-policy`，从 master `e0a9b14` 拉出：

```
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/ai-city-policy \
  -f scene=worldbox/ai-city-policy \
  -f prep_script=ci/visual/scenario/worldbox/prep-real-engine.sh \
  -f gate_script=ci/visual/scenario/worldbox/ai-city-policy-gate.sh \
  -f seed=20261206 -f timeout_minutes=90
```

- **run23**（首跑，如实记红）：<https://github.com/YuMo-233/worldbox/actions/runs/48520489414>（head `8e684e3`，10:00:42Z → 10:16:13Z，15 分 31 秒）。
  25 步里 24 success，唯一红 `22 判据脚本（调用方）`，gate **PASS 13 / FAIL 1**。红的只有 A2「没有 `/worldbox game status` 读数」——
  **我新判据自己的读数键没对上**（场景只 `log_reply`，没写 `[/worldbox game status]` 读数键），不是产品问题；`对局阶段 -> RUNNING` 那条已 PASS。
  产品结论在 run23 其实已经成立：快照 `#1 … 策扩张` → `#1 … 策征兵`，`set_city_policy 成功回执 1 条`。
- **run24**（修读面后复跑，全绿）：<https://github.com/YuMo-233/worldbox/actions/runs/48563296530>（head `6e51516`，14:03:48Z → 14:12:32Z，8 分 44 秒）。
  分段：环境准备 34.1 s、构建 58.3 s、客户端启动 16.5 s、**拍图 387.4 s**、收尾 3.2 s、总 499.5 s；场景自己记 `总用时 388s`。
  25 步**全 success**（含 `22 判据脚本（调用方）`），**gate PASS 14 / FAIL 0**，失败步骤数 0，`场景结论：所有关键步骤都跑完`。

### 判据逐条（run24 的 `ai-city-policy-gate.txt`）

| 段 | 读数 | 结果 |
|---|---|---|
| A1 真引擎（G490） | `[14:06:10] … [yumoai-ai] 启动引擎：…/yumoai-ai/bin/llama-server.exe -m …/qwen3.5-4b-instruct-Q4_K_M.gguf --host 127.0.0.1 --port 11434 … -c 8192 -ngl 99 -t 2 …`；`model loaded` 1 行；`stub-model` 0 命中 | PASS 3/3 |
| A2 真开局（G491） | `对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）`（14:06:07）；客户端日志 `game status：阶段：RUNNING（进行中） 第 1 局 · 第 1 天 … 选点进度：已选 1/1 王国：4 个（野生 AI 3 个）… warPrepDays=5`；落子 `512 512`（`投部落成功：Dev → 王国 #1「Dev」城 #1「Dev的城」立起来了 @512,512 人口 60；铺了 2660 格`）；目标城号 `#1` | PASS 3/3 |
| A3 快照真变（G492） | 改前 `#1 Dev的城 国1 @512,512 人口62 等级2 粮325 幸福52 科技4 兵6 墙1 策扩张`；改后 `#1 Dev的城 国1 @512,512 人口266 等级3 粮5538 幸福100 科技813 兵39 墙2 策征兵`；前后不同，两行原文都能在 `client.log` 里 `grep -aF` 找到 | PASS 4/4 |
| A4 参谋真动手（G493） | `参谋调用工具 set_city_policy` 1 次；`工具 set_city_policy 结束：成功（已把 1 座城改成征兵：#1）` 1 条、失败 0；`计划节点出现 no`（没交卡，直接调工具）；模型另调 `query_polity` 自查，回执原文里也带 `城策 征兵` | PASS 2/2 |
| A5 截图 | `01-chat-reply.png` 115675 B nonblack 1.0000；`03-city-policy.png` 115671 B nonblack 1.0000；`02-plan-card.png` 没生成（没交卡，只记不判） | PASS 2/2 |
| A6 场景没替模型改（G494） | 场景脚本剔除整行注释后零命中 `/worldbox city policy`；改城策只能出自参谋工具 | PASS 1/1 |

模型那轮原话：`#1 城策已改成征兵。当前确认：#1 Dev的城，兵 15，城策 征兵。`（用时 113 s）。
热身 81 s 回复「我是你的参谋，帮你打江山。」。模型自己补查的第二条独立佐证：
`[14:08:57] … 工具 query_polity 结束：成功（#1 Dev：城 11，总兵 44，首都 #1；城：#1 Dev的城 人口 101 兵 15 城策 征兵 墙 1；城：…）`。
**走的是直接调 `set_city_policy` 路线，没交计划卡**——和「PlanConfirm.Stashed 只 permits SendMail/ReplyMail、城策没有暂存态」的产品事实吻合，
所以 A4 认的是工具成功回执，不拿「已按计划执行」硬凑。

### run23 为什么红、改了什么（判据一条没放水）

1. **A2 读键**：新判据从读数文件找 `[/worldbox game status]`，run23 场景只写 `log_reply`、没写这个键 → `[FAIL] 没有「/worldbox game status」读数`。
   修复（`6e51516`）：阶段判定改读**客户端日志里服务端自己那条** `[worldbox] game status：阶段：RUNNING（进行中）…`，来源比场景转述更硬；场景也补了一条机读读数键。语义不变（仍必须是真开局 RUNNING），源从「场景转述」换成「服务端原文」。
2. **落子检测抢读**：run23 读数写「全部候选都被拦」，但 `client.log` 明明白白有第一点 `512 512` 的 `投部落成功`。同 run21 A3 的服务端异步落盘时序：
   `before=$(count_log …)` 紧跟比较，读早了一拍。改成每个候选后轮询 12 秒等日志出现；run24 一次命中 `落子点 512 512`，`失败步骤数 0`。
3. **两处 cosmetic**：步骤 3 标题原用单引号，`#${TARGET_ID}` 被打成字面量，改双引号；run23 步骤 3 因模型气泡收尾慢记过一次 `[FAIL] 260s 没等到本轮收尾`（工具其实已成功），run24 113 s 一次收尾，场景自记 `失败步骤数 0`。这个数不进 gate，判据从未看它。

改完本机 `bash -n` 双脚本通过，`ai-city-policy-gate-selftest.sh` 五套 fixture 复跑 **PASS 7 / FAIL 0**（green / plan 期望 exit 0；nomutate / stuboridle / fabricated 期望 exit 1 且分别 ≥4 / ≥4 / 2 条 FAIL）；
本机零 JVM，所有构建与视觉都在 GitHub Actions 上跑。

### 与门禁 G490~G494 的对应

- **G490 真引擎**：成立。`llama-server.exe` + 真 GGUF `qwen3.5-4b-instruct-Q4_K_M.gguf`，`model loaded` 1 行，全日志 `stub-model` 0 命中。
- **G491 真开局**：成立。真 `game start` + 单人落子 `512 512` → `对局阶段 -> RUNNING`，`game status` 服务端原文阶段 `RUNNING（进行中）`、选点 `已选 1/1`、目标城号 `#1`。
- **G492 城策快照真变**：成立。`sim city list` 服务端快照 `策扩张` → `策征兵`，前后两行原文都能在 `client.log` 里找到，不是模型自述。
- **G493 参谋真动手**：成立。`set_city_policy` 调用 1 次、成功回执 1 条且写明「已把 1 座城改成征兵：#1」、失败回执 0；模型另用 `query_polity` 自查回执也带「城策 征兵」。
- **G494 不许场景自己改**：成立。场景脚本零命中 `/worldbox city policy`；城策只由参谋工具改。

### 产物与还没解决的

- 两轮产物只存盘、没 Read 回看图片：`.tmp-run23/art/worldbox/ai-city-policy/`、`.tmp-run24/art/worldbox/ai-city-policy/`
  （`ai-city-policy-gate.txt`、`ai-city-policy-readings.txt`、`client.log`、`timing.txt`、`png-stats.txt`、`shots/`）。这些是云端 artifact 的本地下载，不入库。
- `02-plan-card.png` 两轮都没有：模型直接调工具，不交计划卡；按判据只记不判，不强行要求它交卡。
- `步骤 0 进世界后 sim info` 仍为空（同 run22 的已知限制，沙盘阶段这版读数取不到，后面靠 `sim tick:` / `game status` 行兜住）。
- 场景 diff 白名单（`git diff --stat origin/master...HEAD` 当时基于 `e0a9b14`）：只新增 `ci/visual/scenario/worldbox/ai-city-policy.sh`、
  `ai-city-policy-gate.sh`、`ai-city-policy-gate-selftest.sh` 三个文件，没碰 `advisor/`、`sim/`、`net/`、`game/`；加上本节报告后 `docs/reports/**`。
