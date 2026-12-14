# Item 255 命令回执：沙盘里敲指令看得见结果

## 1. 问题

沙盘里 `/worldbox …` 的结果走的是原版 `sendSuccess` / `sendFailure`，落点是原版聊天栏；
而进沙盘后聊天栏被藏起来、画面交给沙盘 HUD，于是玩家敲完指令等于**没反应**：

- `worldbox god on` 到底开没开——看不见；
- `worldbox territory height bogus` 报错说哪个取值可用——看不见；
- 参数写错了没有，只能靠"画面好像没变"去猜。

本条把这条反馈补成玩家真能看见的一叠回执，并把"第一次进沙盘该按什么"的一句引导收进同一处文案。

## 2. 交付物

| 类型 | 路径 | 说明 |
| --- | --- | --- |
| 新增 | `src/main/java/com/yumo233/worldbox/mixin/CommandSourceStackMixin.java` | 在 `sendSuccess(Supplier;Z)` / `sendFailure(Component)` 的 HEAD 抓原文，只转发沙盘内玩家 |
| 新增 | `src/main/java/com/yumo233/worldbox/net/CommandReceiptPayload.java` | `command_receipt` 载荷（一条一行、≤512 字节）+ 客户端收件队列 |
| 新增 | `src/main/java/com/yumo233/worldbox/net/CommandReceiptNetwork.java` | playToClient 注册（`VERSION = "1"`） |
| 新增 | `src/main/java/com/yumo233/worldbox/client/ui/CommandReceipts.java` | 左下角渲染：3 行 × 10px、6px 边距、深色底衬 |
| 新增 | `src/main/java/com/yumo233/worldbox/client/ui/CommandReceiptLines.java` | 纯逻辑：寿命 6s、尾 800ms 淡出、最多 3 条、丢弃空行 |
| 新增 | `src/main/java/com/yumo233/worldbox/command/SandboxHints.java` | 沙盘提示文案收敛到一处（按键行 + 时间速度行） |
| 新增 | `src/main/java/com/yumo233/worldbox/client/ui/SelectionHintState.java` | 选中面板一次性引导的状态 |
| 改动 | `src/main/java/com/yumo233/worldbox/client/ui/SandboxHud.java` | tick / render 挂上回执；重进沙盘时 reset 引导 |
| 改动 | `src/main/java/com/yumo233/worldbox/client/ui/SelectionPanel.java` | 面板标题下的一行引导（选过一次就消失） |
| 改动 | `src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java` | 提示文案改用 `SandboxHints`；`god` 的成功/失败文案写清楚 |
| 改动 | `src/main/resources/worldbox.mixins.json` | 加 `CommandSourceStackMixin` |
| 改动 | `src/main/resources/worldbox/pages/hud/{hud.css,panel.html,selection.html}` | 引导行样式与挂点 |
| 新增 | `ci/visual/scenario/worldbox/item255-receipt.sh` | 场景：冻结世界 + 同机位连拍，成功 / 失败 / 过期各取样 |
| 新增 | `ci/visual/scenario/worldbox/item255-receipt-gate.sh` | 门禁薄壳：备齐帧、落盘读数、出判决 |
| 新增 | `tools/item255_receipt.py` | 判据本体（7 条检查，阈值全部在文件顶部） |
| 新增 | `src/test/java/com/yumo233/worldbox/client/ui/CommandReceiptLinesTest.java` | 回执行逻辑单测（6 条） |
| 新增 | `src/test/java/com/yumo233/worldbox/client/ui/SelectionHintStateTest.java` | 一次性引导单测（5 条） |
| 新增 | `src/test/java/com/yumo233/worldbox/command/SandboxHintsTest.java` | 文案与真实按键对齐（4 条） |
| 门禁 | 见 §5 | 条目正文留档（`GATES.md` 已移出 git，本机无此文件） |

## 3. 实现要点

**为什么要有服务端那一跳。** 命令的成败只有服务端知道（`SandboxDimension` 判定、参数解析、
旁观者模式切换全在服务端），而沙盘的画面全在客户端，所以回执必须过网络。抓点是
`CommandSourceStack` 的两个出口，比在每条命令里手写一遍可靠得多——新增命令自动带上回执。

**只对沙盘里的玩家转发。** 判据是 `player != null && SandboxDimension.isSandbox(player.level())`；
主世界、别的维度、控制台执行都不发，不会把别处的回执塞进沙盘 HUD。

**收件箱必须是队列，不能是单槽位。** `worldbox god on` 一个 tick 里连发三条 `sendSuccess`
（状态行 + 按键行 + 时间速度行），单槽位会只剩最后一条。客户端用
`ConcurrentLinkedQueue` + `ctx.enqueueWork` 回主线程取，一 tick 取一次，多行按 `\n` 拆开逐行算独立回执。

**回执不受"沙盘 HUD 开关"管。** 渲染排在"没进沙盘 / 玩家在开界面"的早退之后、而在
`snapshot == null || !snapshot.hud() || AuiHud.available()` 这一串早退**之前**：
关掉 HUD、或者 AUI HUD 不可用的时候，命令的回执照样看得见——回执是"命令的结果"，
不是沙盘常驻 HUD 的一部分。玩家按 F1 或关 HUD 时更要能看见自己刚敲的指令有没有生效。

**配色只有两种。** 成功白 `0xFFFFFFFF`、失败红 `0xFFFF9090`，底衬 `0xC0000000`；
颜色是唯一区分成败的手段（回执行里不带前缀字符），所以它同时也是判据的抓手（见 §4）。

## 4. 云端视觉门禁

命令（正式路径，本机不跑 gradle）：

```
gh workflow run visual.yml --ref YuMo-233/item255-command-feedback \
  -f scene=worldbox/item255-receipt \
  -f gate_script=ci/visual/scenario/worldbox/item255-receipt-gate.sh \
  -f seed=20261206 -f lang=zh_cn
```

**场景设计（为什么这么拍）。** 回执会自己消失（寿命 6 秒），截图又是异步回包、云端软件渲染还可能
读到半帧，所以：

1. 先把世界冻死：`gamemode spectator`、停昼夜与天气、`time set 6000`、`worldbox sim speed 0`、
   `ui hud/panel/labels off`，机位钉在 `tp 512 136 562 180 55`，等 25 s 后拍两张热身帧；
2. 每个状态**连拍三张**（间隔 1 s），取"变化量最大"的那张当代表帧——不放松判据，只保证拍到的是那个瞬间；
3. 成功 / 失败各拍一组，各再等 9 秒拍一张"该没了"的过期帧。

**判据（`tools/item255_receipt.py`，7 条全过才 GREEN）。** 取样窗口固定为左下角回执带
（横向 0~55%、纵向 88~100%，1280×720 与 854×480 都盖得住），一律跟同批基线帧比：

| # | 检查 | 实测 |
| --- | --- | --- |
| 1 | 成功回执看得见（三行） | 回执带变化 `0.607117 >= 0.002000`（噪声地板 ×3） |
| 2 | 成功回执不是红字 | 红墨 `0.000000 <= 0.001000` |
| 3 | 失败回执看得见（一行） | 回执带变化 `0.339178 >= 0.000800` |
| 4 | 失败回执是红字（成功 / 失败可分） | 失败红墨 `0.045525 >= 0.004000`（须为成功的 10 倍） |
| 5 | 三行堆叠（不只是最后一条） | 成功帧文本行 `46 >= 43.2`（= 1.8 × 失败帧 24 行） |
| 6 | 成功回执到点消失 | 过期帧变化 `0.000000 <= 0.151779` |
| 7 | 失败回执到点消失 | 过期帧变化 `0.000000 <= 0.084795` |

基线帧非黑比例 `1.0000`；同状态噪声（基线三张两两差分最大值）`0.000037`，
噪声地板取 `0.000050`，所有相对阈值都以它为基准。

**"红墨"这个口径（本条最有用的结论）。** 一开始拿"整条回执带的红色占比"当红字指标，
结果失败帧反而比基线更"不红"（`0.217` vs 基线 `0.287`）——因为底色是黄绿色地形，回执的深色底衬
先把一大片区域压暗压掉，红色像素净减。换成**只数"既偏红（`r - max(g,b) >= 40` 且 `r >= 100`）
又相对基线变了"的像素**之后，两者干净分开：成功白字 `0.000000`，失败红字 `0.045525`。
教训写成一句话：**判据要量"画上去的东西"，别量"整块区域的属性"**，否则底衬、地形颜色一变就翻车。

**落盘证据。** 门禁把读数写进两张文件，都随 artifact 上传，不看图也能复核：

- `item255-receipt-gate.txt`（人类可读，末尾 `verdict=GREEN`）
- `item255-receipt-readings.json`（每条检查的阈值 / 实测值 / 通过与否）

最近一次实跑：run `49197087597`（`https://github.com/YuMo-233/worldbox/actions/runs/49197087597`），
job `shot / visual-shot` `success`，`verdict=GREEN`，7/7 通过，产物 13 张 PNG 全在
（`warmup-a/b` + 三组连拍 + 两张过期帧）。取证帧存盘路径（不入库）：
`build/tmp255-run4/visual-worldbox-*/worldbox/item255-receipt/shots/`。

## 5. 门禁登记

`GATES.md` 自 `79a23018`（"GATES.md 移出 git"）起只在各机器本地维护、已被 `.gitignore` 掉，
本工作树与主检出目录都没有这份文件，因此条目正文记在这里，由持有该文件的机器追加到末尾（编号取当时最大号 +1：

```
G179 沙盘命令回执（item255）
命令：gh workflow run visual.yml --ref YuMo-233/item255-command-feedback \
        -f scene=worldbox/item255-receipt \
        -f gate_script=ci/visual/scenario/worldbox/item255-receipt-gate.sh \
        -f seed=20261206 -f lang=zh_cn
判决：verdict=GREEN（7/7）
读数：成功帧 变化 0.607117 / 文本行 46 / 红墨 0.000000；
      失败帧 变化 0.339178 / 文本行 24 / 红墨 0.045525；
      过期帧 变化 0.000000；噪声地板 0.000050
证据：artifact 内 item255-receipt-gate.txt、item255-receipt-readings.json、13 张 PNG
口径：红墨 = 回执带里"既偏红又相对基线变了"的像素占比（整带红色占比会被深色底衬与地形颜色带偏）
```

## 6. 单测

| 测试 | 条数 | 钉的是什么 |
| --- | --- | --- |
| `CommandReceiptLinesTest` | 6 | 只留最新 3 条、顺序按出生时间、过期剪枝、只有尾部淡出、空串丢弃、成败只影响颜色 |
| `SelectionHintStateTest` | 5 | 没选过才露、选中时不露、选过一次就不再回来、重进沙盘 reset、不是每次空着都引导 |
| `SandboxHintsTest` | 4 | 按键行只写真的按得出来的（滚轮是升降视角不是调速）、旧的三处错文案不许回来、时间速度单独一行、两行各管一件事 |

## 7. 已知坑（踩过的）

- **`worldbox.mixins.json` 是启动期读的**：写坏一个逗号就是 `MixinInitialisationError` /
  `MalformedJsonException`，客户端在跑到任何 mod 代码之前就退出，而且**没有 crash report**，
  `:runClient` 直接 exit 1。修这种 JSON 要整份重写并用 `JSON.parse` 先过一遍，别正则打补丁。
- **`Util` 在 `net.minecraft.Util`**（顶层），不是 `net.minecraft.util.Util`。
- **1.21.1 的 `sendSuccess` 有两个重载**（2 参与 1.20.5+ 的 3 参 `mention` 版），
  mixin 里用 JVM 描述符 `sendSuccess(Ljava/util/function/Supplier;Z)V` 钉死，别只写方法名。
- **`worldbox enter` 不吃参数**：带了参数不报错、静默按裸命令跑。
- 云端 `client.log` 里的 `UnsupportedClassVersionError: c2me…`、`Unable to load library 'flite'`、
  以及若干可选 mod 的 `ClassNotFoundException` 都是这个环境的噪声，与画面无关；判据只看 PNG。

## 8. 没覆盖的

- **本机真机观感未做人眼验收**（字距、行距、底衬透明度在真实客户端里的手感）。云端是 Xvfb + llvmpipe，
  只能证明"画出来了、颜色对、会消失"，证明不了"好看"。
- 回执的多语言只有中文；`en_us` 未加。
- 超长回执（> 512 字节）会被 `writeUtf` 截断，目前没有"续行"机制——现有命令的文案都远小于上限。
