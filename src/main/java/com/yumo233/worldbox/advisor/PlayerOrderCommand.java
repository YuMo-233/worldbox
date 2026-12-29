package com.yumo233.worldbox.advisor;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.chat.WorldInfoSource;
import com.yumo233.worldbox.client.ui.HudText;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.order.Aim;
import com.yumo233.worldbox.order.OrderInterpreter;
import com.yumo233.worldbox.order.OrderOutcome;
import com.yumo233.worldbox.order.PlanGate;
import com.yumo233.yumoai.PhotoAim;
import com.yumo233.yumoai.api.ApiPlan;
import com.yumo233.yumoai.core.YumoAiSession;

import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/**
 * 玩家一句话下令的入口（Item 373 Phase 1 活 C）：{@code /worldbox edict <原话>}。
 *
 * <p>没往「玩家对 AI 说话」那条通道里硬插钩子（yumoai 的会话是它自己管的，插进去要改它的库）：
 * 这里开一条最简客户端命令，把玩家原话原封不动交给 {@link OrderInterpreter#handle}，
 * 编排层自己跑「解析 → 定位 → 闸门 → 下发 → 回报」。命令只负责：拿快照 / 自己国家 / 取景，
 * 丢到<b>后台线程</b>（编排层会阻塞等模型、等客户端发出去的动作回执，不能占客户端线程），
 * 办完把一句人话打回聊天框。</p>
 *
 * <p>挂法照 {@code EndingCommands} / {@code ViewCommands}：只往已有的 {@code worldbox} 根上加一支，
 * 别整棵 register 把同名根顶掉。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class PlayerOrderCommand {

    private static final Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /** 下令的子命令名（{@code /worldbox <edict> 原话}）。 */
    public static final String LITERAL = "edict";

    /** 圈选区域的子命令名（{@code /worldbox area ...}）。 */
    public static final String AREA = "area";

    /** 一条一条办：同时只跑一句，别让两句抢模型那一轮。 */
    private static final ExecutorService ORDERS = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "worldbox-order");
        thread.setDaemon(true);
        return thread;
    });

    private PlayerOrderCommand() {}

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> edict = Commands.literal(LITERAL)
                .then(Commands.argument("text", StringArgumentType.greedyString())
                        .executes(context -> say(context.getSource(),
                                StringArgumentType.getString(context, "text"))));
        LiteralArgumentBuilder<CommandSourceStack> area = Commands.literal(AREA)
                .then(Commands.literal("info").executes(context -> areaInfo(context.getSource())))
                .then(Commands.literal("clear").executes(context -> {
                    WorldInfoSource.clearArea();
                    report(context.getSource(), "已取消圈选区域。");
                    return 1;
                }))
                .then(Commands.argument("x0", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                        .then(Commands.argument("z0", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                .then(Commands.argument("x1", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                        .then(Commands.argument("z1", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                .executes(context -> {
                                                    int x0 = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "x0");
                                                    int z0 = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "z0");
                                                    int x1 = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "x1");
                                                    int z1 = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "z1");
                                                    WorldInfoSource.setArea(x0, z0, x1, z1);
                                                    int[] a = WorldInfoSource.area();
                                                    report(context.getSource(), "已圈定这片地：(" + a[0] + "," + a[1]
                                                            + ") 到 (" + a[2] + "," + a[3]
                                                            + ")。说「把这片地发展起来」就按这里办。");
                                                    return 1;
                                                })))));
        CommandNode<CommandSourceStack> worldbox = event.getDispatcher().getRoot().getChild("worldbox");
        if (worldbox == null) {
            // 客户端命令先于服务端命令树合并：照 ViewCommands / EndingCommands 先注册一棵同名根
            event.getDispatcher().register(Commands.literal("worldbox").then(edict).then(area));
            return;
        }
        if (worldbox.getChild(LITERAL) == null) {
            worldbox.addChild(edict.build());
        }
        if (worldbox.getChild(AREA) == null) {
            worldbox.addChild(area.build());
        }
    }

    /** {@code /worldbox area info}：调试读数（云端视觉门禁做数值断言用）。 */
    private static int areaInfo(CommandSourceStack source) {
        int[] a = WorldInfoSource.area();
        String line;
        if (a == null) {
            line = "圈选 读数 area=- 上下文=-";
        } else {
            line = String.format(java.util.Locale.ROOT,
                    "圈选 读数 area=(%d,%d)-(%d,%d) 尺寸=%dx%d 上下文=\"%s\"",
                    a[0], a[1], a[2], a[3], a[2] - a[0] + 1, a[3] - a[1] + 1,
                    WorldInfoSource.areaContextLine());
        }
        LOGGER.info("[worldbox] {}", line);
        report(source, line);
        return 1;
    }

    /** 一次请求只收自己的计划。解析在后台进行，回到客户端线程后再绑定和展示。 */
    private static OrderInterpreter interpreter(PlanGate gate) {
        return new OrderInterpreter(new AdvisorOrderLlm(AdvisorOrderLlm.PARSE_TIMEOUT_MILLIS,
                AdvisorOrderLlm.POLISH_TIMEOUT_MILLIS, PlayerOrderCommand::runOnClientThread),
                AdvisorClient.orderBackend(), gate);
    }

    private static boolean present(PlanGate.PlanRequest request, SimSnapshot snapshot) {
        if (request.commands().isEmpty()) return false;
        ApiPlan plan = new ApiPlan();
        plan.summary = request.summary();
        plan.risk = request.risk();
        for (String text : request.steps()) plan.steps.add(new ApiPlan.Step(text, ""));
        var specs = request.commands().stream()
                .map(cmd -> new PlanConfirm.Orders.Spec(cmd.kind(), cmd.args())).toList();
        return AdvisorClient.showOrderPlan(plan, PlanConfirm.Orders.atSnapshot(specs, plan.summary, snapshot));
    }

    private static void runOnClientThread(Runnable task) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null) {
            minecraft.execute(task);
        } else {
            task.run();
        }
    }

    // ------------------------------------------------------------------ 命令

    private static int say(CommandSourceStack source, String text) {
        String what = text == null ? "" : text.trim();
        if (what.isEmpty()) {
            report(source, "说一句想干什么，比如：/worldbox " + LITERAL + " 打下东南那个城");
            return 0;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            report(source, "还没进对局，下不了令。");
            return 0;
        }
        int selfPolityId = AdvisorClient.selfPolityId();
        if (selfPolityId <= 0) {
            report(source, "还没找到你自己的王国，下不了令。");
            return 0;
        }
        Aim aim = currentAim();
        int selectedArmyId = SimClientState.selectedKind() == SimSnapshot.SELECT_ARMY ? SimClientState.selectedId() : 0;
        // 先把话接住：模型那一段要好几秒
        report(source, "收到，我去办：「" + what + "」");
        final SimSnapshot shot = snapshot;
        final Aim theAim = aim;
        var originalLevel = Minecraft.getInstance().level;
        long generation = YumoAiSession.generation();
        ORDERS.submit(() -> {
            var requests = new java.util.ArrayList<PlanGate.PlanRequest>(1);
            OrderOutcome outcome;
            try {
                outcome = interpreter(requests::add).handle(shot, selfPolityId, what, theAim, selectedArmyId);
            } catch (RuntimeException e) {
                LOGGER.warn("[worldbox] 一句话下令炸了：{}", e.toString(), e);
                outcome = null;
            }
            OrderOutcome result = outcome;
            Runnable back = () -> {
                if (Minecraft.getInstance().level != originalLevel || YumoAiSession.generation() != generation
                        || AdvisorClient.selfPolityId() != selfPolityId) return;
                if (result != null && result.status() == OrderOutcome.Status.NEED_CONFIRM) {
                    if (requests.size() != 1 || !requests.getFirst().commands().equals(result.commands())
                            || !present(requests.getFirst(), shot)) {
                        report(source, "未能生成确认卡，本次没有下令。");
                        return;
                    }
                    report(source, "计划待确认，按 V 查看具体命令。");
                }
                show(source, what, result);
            };
            try {
                runOnClientThread(back);
            } catch (RuntimeException e) {
                LOGGER.warn("[worldbox] 一句话下令的回话发不出去：{}", e.toString());
            }
        });
        return 1;
    }

    /** 玩家刚拍的格子（没有就是 {@link Aim#none()}）；取景跟上下文来源用的是同一份读数。 */
    static Aim currentAim() {
        int[] area = WorldInfoSource.area();
        if (area != null) {
            return Aim.box(area[0], area[1], area[2], area[3]);
        }
        PhotoAim photo = WorldInfoSource.lastAim();
        if (photo == null || !photo.hasPoint()) {
            return Aim.none();
        }
        return Aim.point(photo.x(), photo.z());
    }

    private static void show(CommandSourceStack source, String what, OrderOutcome outcome) {
        if (outcome == null) {
            report(source, "臣这边出了点岔子，这句没办成。");
            LOGGER.info("[worldbox] 一句话下令「{}」→ 出错", what);
            return;
        }
        // 降级原因要分开说：模型没开 / 引擎不可用跟「模型在但没听懂」是两件事，
        // 玩家才知道该等模型启动还是换句说法。文案全部走语言文件，不写死、不留裸键。
        if (outcome.degradation() == OrderOutcome.Degradation.ENGINE_UNAVAILABLE) {
            report(source, HudText.tr("worldbox.hud.order.llm_engine_unavailable"));
        } else if (outcome.degradation() == OrderOutcome.Degradation.MODEL_UNANSWERED) {
            report(source, HudText.tr("worldbox.hud.order.llm_unanswered"));
        } else {
            report(source, outcome.message());
        }
        if (outcome.acted() && outcome.status() != OrderOutcome.Status.NEED_CONFIRM) {
            report(source, "已提交：" + String.join("；", outcome.actionLines()));
        }
        LOGGER.info("[worldbox] 一句话下令「{}」→ {} / {} / {}", what, outcome.status(),
                String.join(";", outcome.actionLines()), outcome.message());
    }

    private static void report(CommandSourceStack source, String line) {
        try {
            source.sendSuccess(() -> Component.literal(line), false);
        } catch (RuntimeException e) {
            LOGGER.info("[worldbox] 一句话下令：{}", line);
        }
    }
}
