# Item 123：外交面板 + AI 参谋读信箱代笔

- 分支：`YuMo-233/feat-diplomacy-panel`
- 范围：只把既有 `sim/DiplomacyOffice` 的能力接到客户端与参谋，不改 sim 数值规则，`MailType` 顺序不动（存档按 ordinal）。

## 一、网络层

- `net/DiplomacyActionPayload`：C→S，动作 `list / send / respond / alliances`。
  - `send` 带 `toPolityId + typeOrdinal + note`；`respond` 带 `mailId + option + counterTypeOrdinal`，
    `option` 只有 `accept / reject / counter`。
  - `typeAt(ordinal)` 越界返回 null，服务端按「不认识」拒，不靠客户端枚举对齐。
- `net/DiplomacyViewPayload`：S→C，一份视图带 `inbox / outbox / alliances / targets / truces / pendingInbox`
  与 `day / canControl / message`；`daysLeft`、停战句、联盟成员名都在服务端算好，客户端不做日期算术。
  各列表读侧有上限（`MAIL_LIMIT=24`、`ALLIANCE_LIMIT=8`、`TARGET_LIMIT=8`、`TRUCE_LIMIT=8`），
  构造侧同步截断，超长包在读取时抛 `DecoderException` 而不是截成半条。
- `net/DiplomacyService`：服务端动作分派 + 每 20 tick 推一次视图，动作回执后立即补推一份。
  **发信人 / 答复人永远是 `ServerPlayer` 自己绑定的王国**（`SandboxSim.playerPolityId`），
  客户端包里没有「我是谁」这个字段，所以任何玩家都动不了别人的信；
  「这封信是不是寄给你的」由 `DiplomacyOffice.respond` 拦。
  `HostCheck.isHostOrGod` 只决定界面上那句身份提示怎么显示。
- 面板没有开也能收：`net/DiplomacyInbox` 只留最新一份，`client/ui/DiplomacyClientState` 给面板和参谋共用。

## 二、外交面板（真 Screen）

- 页面 `worldbox/pages/hud/diplomacy.html`（`HudResources.UI_VERSION` 升到 `10`，`UI_FILES` 同步加页）；
  `client/ui/DiplomacyScreen` 与 `client/DiplomacyKeys`（默认 **L**，键名走 `worldbox.key.diplomacy`）。
- 左栏「别人对我做的事」、右栏「我对别人做的事」，每条是「第 N 天 · 谁对谁 · 事项 · 状态」，
  待答复的带「接受 / 拒绝 / 反提」三个小按钮；反提 = 回一封同类型的信给对方。
- 下方有联盟 / 停战清单与可寄信对象行（点对象行直接把编号填进输入框）。
- **宣战与背叛二次确认**：第一下只把按钮变红并提示「再点一次」，5 秒（100 tick）内第二下才真发；
  换事项会清掉确认态。
- 所有界面文字走 `worldbox.diplomacy.*` 语言键（中英各一份），页面里不写死中文、不出现
  `polityId / mailType / warPrepDays` 这类键名，也没有 `key = value` 写法。
- 沿用本仓固定行池 + `display` 显隐 + 指纹跳过重复写 DOM，不动态建 DOM、不新建渲染体系。

## 三、AI 参谋

- 读：`AdvisorClient.contextText()` 在既有世界摘要后追加 `MailDigest.digest(...)`，
  只列「未回复的 + 近 3 天新到的」，最多 6 行、300 字封顶；**不写进 systemPrompt**。
- 主动汇报：`MailWatch` 按 `pendingInbox` 增量说一句，冷却 `COOLDOWN_TICKS = 1200`（60 秒）。
  比较基准是「上次真说出口时的封数」，冷却期里涨上去的信到期后补说，不会永久漏报。
- 工具（`AdvisorTools`，共 8 个）新增：
  - `read_mail`：信箱全文（`MailDigest.full`，900 字封顶）；
  - `list_alliances`：联盟与停战清单；
  - `draft_mail`：按 `mailId + option + kind? + text` 起草回信，**只暂存、不执行**，
    必须再交一份 `submit_plan`，玩家在计划卡上点「就这么干」才真答复。
    反提没写 `kind` 时沿用收到那封信的类型；收不到 / 不是可起草类别就明确返回失败。
- `PlanConfirm.Stashed` 拆成 `SendMail` 与 `ReplyMail` 两个 record，确认后按原参数直接发，
  不靠模型复述；回信走新动作 `AiActionService.KIND_RESPOND_MAIL = "respond_mail"`，
  与玩家命令同一套「寄给谁、只能回自己的信」校验。
- 工具返回的 `content` 都是中文短句，不是 JSON dump。

## 四、公告

宣战 / 背叛 / 结盟的关系变化仍由 `SandboxSim.setStance` 派生 `SimEvent`（事件日志七类），
全服聊天公告由 `DiplomacyOffice.announce` + `SimHost.flushAnnouncements` 游标式广播。
面板与参谋只读信箱，不额外发公告，同一条不会重复出现。

## 五、验证入口

- 单测：`MailDigestTest`、`MailWatchTest`、`AdvisorToolsTest`（8 工具 + 回信入参校验）、
  `ToolRegistryTest`（没工具时 `YumoAiTools.snapshot()` 是空表 → 请求不带 `tools` 字段；八个工具注册后能按名字找回、注销后不留残渣）、
  `DiplomacyPageTest`（页面 id / 语言键 / 无英文键名 / 页面入包）、
  `DiplomacyPayloadTest`（只钉 `MailType` ordinal 冻结）。
- GameTest：`DiplomacyPayloadGameTest`（视图与动作包编解码往返、超限列表截断、恶意长度拒收）；
  `AdvisorMailGameTest`（非收信人不能答复、新信汇报节流、AI 改城策后 `SimStateRecord` 真变）。
  宣战后 `warPrepDays` 倒计时进战争态仍由 `AdvisorActionGameTest`（G255）覆盖。
- **单测源集看不到 `net.minecraft` / `io.netty`**（`build.gradle` 只给 test 加了 junit/joml/gson），
  所以凡是引用实现 `CustomPacketPayload` 的 record 的测试都会在运行期 `NoClassDefFoundError`。
  解法是 `MailboxView` 这层纯 Java 接口 + `FakeMailbox` 夹具：纯逻辑测试只认接口，
  编解码这类真需要 `FriendlyByteBuf` 的用例一律下放到 GameTest。别再试 `unitTest { enable() }`，
  那条路会让两个模组导出同一个包而 `ResolutionException`。
  越权答复的单测因此删掉（`AiActionRespondMailTest`），覆盖由 `AdvisorMailGameTest` 的
  `only_receiver_can_answer_mail` 顶替。
- 门禁：`GATES.md` G317~G323 已写（G316 被 yumoai 1.1.6 那条占用），每条都带真实命令与实测读数。
  整条线的云端读数（PR #42，CI run 48134343873）：`build pass 1m9s`、单测 531 例全过、
  `game-test pass 5m33s`、512 与 1024 两档各 `All 98 required tests passed :)`，
  新四条 GameTest 在两档都 ok；rebase 到 master `9bfd91e` 后终态 run 48137894944 同样双绿
  （`build pass 1m20s`、`game-test pass 5m47s`）。本轮不拍真机截图（视觉槽被 item 122 占用）。
