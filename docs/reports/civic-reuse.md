# 文明沙盘能复用哪些现成项目

**结论**　先试用 Village Colony 的任务队列，保留沙盘的居民名册、地图坐标和库存账。先证明一个居民能去点选的矿点，采完带回并只交一次，再决定是否采用它的分工系统。没有证据表明换一个聊天模型或安装一整套殖民地模组就能接管沙盘里的城市。

核验日期为 2027-01-01。比较对象是 Minecraft 1.21.1、NeoForge 21.1 和 Java 21 上的单人试玩。下列结论基于作者仓库的固定版本、发行清单和本机独立编译。没有启动游戏，没有安装模组，也没有把上游代码加入工程。

## 已验证能拆出的部分

[Village Colony 0.4.352 alpha](https://github.com/LucasRiboldi/MOD-village-1.21.1/releases/tag/v0.4.352-alpha) 于 2026-12-30 发布，采用 [MIT 许可](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/LICENSE)。整包依赖 Fabric。作者在[版本说明](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/README.md#L7-L30)中仍将实机试玩列为待验证事项。[上游 CI](https://github.com/LucasRiboldi/MOD-village-1.21.1/actions/runs/52774678103) 成功，不能据此认定实际游玩稳定。

本机用 JDK 21.0.12 单独编译三个逐步扩大的源码集合。编译路径中只有 JSpecify 1.0.0 注解，没有 Minecraft、Fabric、NeoForge 或本项目代码。各组使用独立输出目录，均未运行上游类。

| 试验范围 | Java 源文件数 | 生成的类数 | 编译退出码 |
| --- | ---: | ---: | ---: |
| 任务排队、预留、执行、释放和取消 | 11 | 13 | 0 |
| 再加入职业匹配、空闲居民分配和失败后的重试控制 | 31 | 39 | 0 |
| 再加入绕路、需求、调度预算、工作轨迹和粮食记录 | 47 | 64 | 0 |

复核取自 [固定提交 b7fadf72a9](https://github.com/LucasRiboldi/MOD-village-1.21.1/tree/b7fadf72a9cd45d09468fa76486e3610d240867d)。由[任务服务](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/src/main/java/com/villagecolony/core/task/service/TaskService.java#L89-L150)及其类型开始，第二组扩大到[居民分工](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/src/main/java/com/villagecolony/core/coordination/WorkAssignment.java#L279-L341)和[重复失败处理](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/src/main/java/com/villagecolony/core/coordination/TaskLoopGuard.java#L14-L83)，第三组包括[绕路](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/src/main/java/com/villagecolony/core/movement/DetourPlanner.java#L32-L93)、[调度预算](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/src/main/java/com/villagecolony/core/coordination/PlanningBudget.java#L24-L57)和[工作记录](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/src/main/java/com/villagecolony/core/telemetry/model/ActivityTrace.java)等。文件数是这三组实测范围，未证明是最少的依赖数。复核命令形式为 `javac -encoding UTF-8 --release 21 -proc:none -implicit:none -classpath <注解包> -d <空目录> <所选源码>`。

**值得借用的规则**　同等紧急的事按创建顺序办。没人能做的工作先搁置，反复失败后延长重试间隔。临时中断时留下原因。这样城里没熟麦时，军师可以把人让给能做的活，保留原来的农业需求。

**需要沙盘自己掌握的事**　上游[任务记录](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/src/main/java/com/villagecolony/core/task/model/Task.java#L29-L106)按资源、数量和执行人记事。目标格、王国权限、在途货物和断线续办仍须绑定到本局。上游[作息](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/src/main/java/com/villagecolony/core/coordination/WorkClock.java#L22-L64)按原版 24,000 tick 一日计算。沙盘试玩一日 480 tick，正常 20 TPS 下十个游戏日约四分钟。直接套作息会把时间尺度放大 50 倍。

## 相似体验背后的实现差异

- **采矿和搬运。** Village Colony 的[矿工采掘](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/src/main/java/com/villagecolony/fabric/work/MinerHands.java#L166-L207)在采矿时直接调用[箱子入库](https://github.com/LucasRiboldi/MOD-village-1.21.1/blob/b7fadf72a9cd45d09468fa76486e3610d240867d/src/main/java/com/villagecolony/fabric/work/MinerHaul.java#L177-L199)。工人返程与货物交付是两件事。[Village Labor](https://github.com/itani-jr-404/village-labor/blob/22558870e212db2f30e83d61bf07635fbc0b9e13/README.md#L10-L30)（2026-12-22，NeoForge 26.2、Java 25，[MIT](https://github.com/itani-jr-404/village-labor/blob/22558870e212db2f30e83d61bf07635fbc0b9e13/LICENSE)）则把货带到箱子附近再卸货，并保存携带物。其[交货处理](https://github.com/itani-jr-404/village-labor/blob/22558870e212db2f30e83d61bf07635fbc0b9e13/MDK-26.1.2-NeoGradle-main/src/main/java/com/villagelabor/mod/MinerWorkerEntity.java#L355-L457)有个风险，若一组货只有部分能叠进箱子，成功标记可能让背包整组移除。应按实收数量扣除货物。该风险来自静态阅读，未在游戏中复现。
- **城市经营。** [MineColonies 的请求系统](https://github.com/ldtteam/minecolonies/blob/ad0a60b30c82d189f50a05a4c109d7625b73ec8f/src/main/java/com/minecolonies/api/colony/requestsystem/manager/IRequestManager.java#L55-L96)支持派单与重新分派，[配送员](https://github.com/ldtteam/minecolonies/blob/ad0a60b30c82d189f50a05a4c109d7625b73ec8f/src/main/java/com/minecolonies/core/entity/ai/workers/service/EntityAIWorkDeliveryman.java#L139-L166)负责取货。[Colony Autopilot](https://github.com/Back-wards/ColonyAutopilot/blob/b3d67e14161aa51b14557e0a6e4e37ca1662b0e6/README.md#L3-L18)（2026-12-23）在相同的 Minecraft 和 NeoForge 系列上管理建设、招工、研究和补给。它要求完整的殖民地系统，其[部分建材供应](https://github.com/Back-wards/ColonyAutopilot/blob/b3d67e14161aa51b14557e0a6e4e37ca1662b0e6/src/main/java/com/backwards/colonyautopilot/MaterialTrickle.java#L335-L407)可由国库支付并直接装架。适合作为“关掉窗口后还会经营”的体验参照。两者均采用 GPLv3，拟合入源码前需独立评估当前发行许可，单独安装体验与合并源码应分开判断。
- **玩家指代。** Meta 的 [Droidlet 指令解释器](https://github.com/facebookresearch/fairo/blob/0a01a7fa7a7c65b2f9a3aebf5e79040940daf9d2/droidlet/interpreter/interpreter.py#L94-L116)和 [CraftAssist 的动作处理](https://github.com/facebookresearch/fairo/blob/0a01a7fa7a7c65b2f9a3aebf5e79040940daf9d2/droidlet/interpreter/craftassist/mc_interpreter.py#L68-L119)（2023-02-01，[MIT](https://github.com/facebookresearch/fairo/blob/0a01a7fa7a7c65b2f9a3aebf5e79040940daf9d2/LICENSE)）将动作、对象、位置分别解析，支持停止和恢复。值得借鉴的是“过去砍树”保留动作，“这个地方”向本轮取景点要坐标。它是 Python 研究系统，未证明能直接识别中文或接入本项目。
- **规划库。** [AzureCortex 0.1.8 作者仓库](https://maven.azuredoom.com/mods/com/azure/azurecortex/azurecortex-neoforge-1.21.1/0.1.8/) 在 2026-11-26 有匹配 NeoForge 1.21.1 的发布件，采用 [MIT](https://github.com/AzureDoom/AzureCortex/blob/4690b35ca164f1d3d2570208a49ad12438b7909f/LICENSE)。[目标选择接口](https://github.com/AzureDoom/AzureCortex/blob/4690b35ca164f1d3d2570208a49ad12438b7909f/common/src/main/java/com/azure/azurecortex/goap/GoalPlanner.java#L8-L23)由宿主提供评分且依赖 Minecraft 实体。可用于居民中断、冷却和行为管理，不能替国家制定产业策略。[JGOAP 的 Java 搜索器](https://github.com/fdefelici/jgoap/blob/1e9fec3591216130520766948d16e3c5a8430d0d/src/main/java/it/fdf/goap/astar/planner/ASGPlanner.java#L41-L81)（2021-10-23，[MIT](https://github.com/fdefelici/jgoap/blob/1e9fec3591216130520766948d16e3c5a8430d0d/LICENSE)）确有多步搜索，但仍须定义消耗、前置条件和搜索上限，未做性能验证。
- **版本合适，源码授权不合适。** [Villager Tasks](https://github.com/Nonobeam/minecraft-villager-tasks/blob/fb9d057ca8d99548b64f9e4da12c22fbcca788c2/gradle.properties#L9-L16)（2026-08-09）和 [Workers](https://github.com/talhanation/workers/blob/9fe5fe8674a344bb386ea9a38c9e57b85d4db611/LICENSE.txt)（2026-11-05）虽有同版实现，但声明保留全部权利，不能仅凭源码公开就复制进项目。采用 MIT 源码时须保留相应版权与许可声明。

## 最小验证建议

用玩家原话“来我点击的那个地方挖矿”，只接任务队列，沿用原有居民与地形。记录点击格、居民编号、目标方块、携带量和入库量。到场前矿块不变，回城前库存不增，中途改令或读档后不重复扣矿或发货。缺粮让出人手，粮情恢复再续办。出现跨国目标或新授权需求时停下请示，禁止把民用采矿改成出兵占矿。

通过这一项再测试关掉问策十天后的煤铁收支与人口口粮。若接入要平行维护两份居民或库存账，放弃整套分工，保留任务优先级、释放原因、重试间隔等规则。当前尚无本机游戏内兼容性、真实性能或节省工时的结论。
