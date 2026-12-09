# AI 参谋「真引擎」云端验收（Item 181）

> 云端真 llama.cpp + 真 GGUF 模型 + 真客户端（Xvfb + Mesa llvmpipe），跑一轮玩家 ↔ 参谋对话，
> 用结构判据（不是模型文彩）判过。本机全程不起客户端。
> 场景 `ci/visual/scenario/worldbox/ai-advisor.sh`，准备 `prep-real-engine.sh`，判据 `ai-advisor-gate.sh`。

## 结论

**管线六轮全通；结构判据里 A1 / A5 六轮全过，A3 / A4 从上下文补丁之后稳定过，A2 两种模型都没过，原因已定位到提示词，不是管线问题。**

| 判据 | 结果 | 依据 |
|---|---|---|
| A1 真引擎 | 6/6 过 | run6~run11 每轮客户端日志都有「启动引擎：…/yumoai-ai/bin/llama-server.exe -m …gguf」、引擎日志有 `model loaded`、`stub-model` 零命中 |
| A3 工具调用 | 4/6 过 | run6、run8、run10、run11 有 `submit_plan 结束：成功`；run7、run9 一次都没调 |
| A4 计划卡 | run6 / run10 / run11 过 | 卡片 DOM 出现 + `submit_plan` 计数新增 + 「计划已确认」「diplo 回执」各 0 行；run8 是残影卡（判据正确拦下），run9 没卡 |
| A5 两张截图 | 6/6 过 | 每轮两张 1280×800 PNG，nonblack 都是 0.9992 |
| A2 世界数字 | 0/6 过 | 3B 四轮依次 `18座 1027人`（抄提示词样例，假 PASS，已修判据）→ `3座 45人` → `6座 345人` → `108座` → `30座`；4B 一轮直接拒绝回答 |

最后两轮是上下文补丁（PR #65）之后跑的：

- **run10**（[48332002552](https://github.com/YuMo-233/worldbox/actions/runs/48332002552)，artifact `visual-worldbox-178`，head `f7dcbf1`，3B）**PASS 13 / FAIL 1**，
  只剩 A2：模型答 `30座`（6 字、6 秒）。上下文首行已经是「世界：共 18 座城、1027 人、3 个国」，
  `30 = 18 + 7 + 5`——它读到了世界行，又按提示词「把各国（含我的国）的城数加起来」把两个非自己国（7 城 + 5 城）叠了一遍。
  这是**提示词诱导的重复计数**，不是读不到数。
- **run11**（[48336723386](https://github.com/YuMo-233/worldbox/actions/runs/48336723386)，artifact `visual-worldbox-183`，head `92d4d66`，4B）**PASS 12 / FAIL 2**，
  两条都属 A2：三次重发加一次追问全是拒绝措辞，代表原话
  `无法执行该操作。作为一个人工智能助手，我没有权限访问您的游戏存档或查看“世界：共”这一行的具体数据。我需要您直接告诉我当前的城数和人口数量……`。
  上下文照样送达：引擎日志第一个真请求 `prompt eval time = 20429.49 ms / 835 tokens`（3B 同一位置是 737 tokens），
  说明 835 token 的上下文进了提示，4B 只是把「世界：共」当成自己无权访问的外部存档。

**结论口径（二选一：3B 能力限制 / 场景提示不够）→ 场景提示不够**，三条证据：

1. run10 的 `30` 是上下文里 18 + 两个非自己国的 7 + 5，恰好是提示词要求的「把各国城数加起来」的机械执行——
   提示词让模型把已经是全世界合计的那一行再加一遍。
2. run11 4B 收到同一份上下文（835 token 预填），却回「我没有权限访问您的游戏存档」——
   提示词没有声明「系统上下文最后一段是游戏实时写入的，直接照抄」，模型于是拒答。
3. A3 / A4 在 4B 上都过（2 次 `submit_plan 成功`、卡片 `1 → 2`），工具链和计划卡不依赖 A2 的口径，A2 是单点措辞问题。

**下一轮只需要改一处措辞**（断言式声明数据来源：上下文最后一段由游戏实时写入，直接照抄其中世界行，不要说没有权限），
再修读数抓取两处噪声（见「已知限制」），就能验；本轮按协调者「最多两轮云端」的额度收尾，没跑第三轮。

**判据口径**：A1 / A5 稳定，可作门禁；A3 有 run10 / run11 连续两次硬证据；A4 过；A2 仍不勾。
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

A1 真引擎 / A2 回复带局势数字（必须带量词：N座 / N人/名）/ A3 工具调用成功过 / A4 计划卡且没执行 / A5 两张图非黑。
任一 FAIL 退出 1。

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
**所以剩下的缺口不在产品侧**——是 A2 的提示词没声明数据来源、又让 3B 重复相加（见结论）。

## 已知限制

- **云端跑的不是产品模型**：产品档是 Qwen3.5-4B（公开 GGUF 是第三方转换），3B 只是早期为了省时间的档位。
  3B 的工具调用极不稳定——同样提示词，run6/run8 会调 `submit_plan`，run7/run9 一次都不调，答数也随机
  （`3座 45人` / `6座 345人` / `108座` / `30座`）。4B 稳定性好（连续 2 次 `submit_plan`），但拒答注入的上下文。
- **CPU 推理慢**：4 vCPU 无 GPU，`-ngl 99` 等于纯 CPU，`-t` 是 yumoai 拼的「核数/2」= 2 线程（本轮没改参数）。
  3B 生成约 5.6 t/s、预填约 28 t/s；4B 生成 9.37 t/s、预填 41 t/s。
- **客户端和服务端跟推理抢 CPU**：客户端日志有 `Can't keep up! ... 1052 ticks behind`。
  世界已 `sim speed 0` 冻结，所以读数不漂，但推理速度确实被拖慢。
- **读数抓取有噪声（未修，留给下一轮）**：模型调 `submit_plan` 后 `本轮回复 0 字`，切尾兜底会抓到相邻文本——
  run10 第 3 步抓到系统事件「玩家刚才在世界里标了个点，是第 1 天…」，第 2 步抓到带前缀的「功把编号 1 到 18…」；
  run11 第 2 / 3 步抓到聊天界面状态栏「说完了。Enter 继续说。」。
  这些只影响读数可读性，不影响 A1~A5 判定（判据读的是 submit 计数、DOM、日志行）；修法是 0 字时显式写「（本轮无文字回复）」并把状态栏文案加进切尾停止词。
- **城策（第 2 步）是记录项**，不判红：两轮模型都只 `submit_plan`、没调 `set_city_policy`，城策列前后完全一致，只打 `[NOTE]`。
- 判据只判结构事实（日志行、DOM 节点、像素非黑比例），不判回复内容好不好。
  这是故意的：CPU 上的小模型文彩不稳，拿它当门禁会变成「门禁在测模型的幽默感」。
