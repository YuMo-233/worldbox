# 试玩自治与军师验证

## 如何判断居民能自立

自动出发与持续自给应分开核对。[旧分城样本](resident-initiative-27.md)有额外粮食和行军加速，适合查路线和身份。[实粮样本](survival-25.md)说明收获有间隔，沙漠也可能连续零产。评估口粮要覆盖几个完整收获周期，分开记本地生产、开局粮、携带粮和调拨。选址时水土好也不代表首季一定成功。

[居民研究的官方补丁部分](units-research.md#9-官方更新日志补查繁育成长与职业)支持再育等待、城市安全和按需派工。[社区行为资料](npc-behaviour-research.md#23-工作村庄分配给个人的具体活儿)可供理解优先顺序，但旧版殖民名额、亲缘算法、精确生育公式和冷却单位均不作为本项目判据。

## 试验复用条件

游戏对照取自 civic-jobs 的 74 份改动，聊天框架取自配套的 3 份改动。两个独立的对照提交保留来源文件和许可，不含运行目录及导出物。已有 23 项民生单测通过记录只涉及口语、分配规则、账本和编解码，不能证明真实地图自给。

最小复用判据是同一名册居民到达指定矿格后再采出、回到城内后只入库一次。必须查出发前后、到场前后、返仓前后及途中重载。驻军占矿不等于民用采矿。还要确认第一座城没有收到命令就开始派工，城市离开镜头仍能交货。

## 军师和训练

[既有盲玩](player-goals-28.md)中快速回执由游戏处理，不能计作模型工具成功。[口语选拔](counsel-selection.md)和[原有盲玩](counsel-blind-25.md)只作回归，计分区分模型首选、参数、游戏授权、世界结果和口头汇报。

2027-01-01 查阅 [Google 发布说明](https://blog.google/innovation-and-ai/technology/developers-tools/functiongemma/)、[模型卡](https://gemma.ai/models/functiongemma/model-card/)、[专用格式](https://gemma.ai/models/functiongemma/formatting/)和[微调示例](https://github.com/google-gemma/cookbook/blob/main/docs/functiongemma/finetuning-with-functiongemma.ipynb)。发布于 2025-12-18，模型卡与格式页未标更新日。基础模型为纯文字工具调用模型，不能假定能记住跨轮目标或连续办妥互相依赖的事。官方移动应用结果不能外推到中文试玩。

本机 RTX 4050 Laptop 约 6 GiB 显存，系统约 16 GB 内存。只在本机微调工具模型。先确认合法权重、原生模板和引擎控制符往返，再测小样保存、独立重载和导出。参考 [PEFT LoRA](https://github.com/huggingface/peft/blob/ffbece50fa9bb146853a28e92e5cc4cb9f4a31af/docs/source/package_reference/lora.md)和 [Gemma 转换](https://github.com/ggml-org/llama.cpp/blob/7f5d6806daf908a21f9ce87afc5ef23eb6e5086e/conversion/gemma.py)。当前未实测中文准确率或双模型耗时。

## 验收证据

待采集同图对照、定点采矿、零指令长局、荒地与读档、模型留出题和真实盲玩。未取得游戏回执的操作不计成功。
