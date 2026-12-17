package com.yumo233.worldbox.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.god.GodPermissions;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import java.util.Locale;

/**
 * {@code /worldbox city policy <城号> <城策>}：给一座城换城策（征兵 / 扩张 / 守城）。
 *
 * <pre>
 * /worldbox city policy 7 muster
 * /worldbox city policy 7 expand
 * /worldbox city policy 7 defend
 * </pre>
 *
 * <p>权限跟 {@code /worldbox order}、{@code /worldbox sculpt} 那一套一模一样：节点上挂
 * {@code opOrGod} 门槛，执行器里再用 {@link GodPermissions#allowed(CommandSourceStack)} 显式过一遍，
 * 所以「带 god 标签但没 op」的玩家会拿到一句拒绝回执，而不是被 Brigadier 直接吞成「未知命令」。
 * 回执文案走 {@link GodPermissions#denyMessage(CommandSourceStack)}：规则卡开着回「只有房主能动这个世界」，
 * 卡关着维持老的 op 口径文案。</p>
 *
 * <p>为什么这个类在 {@code command/} 而不是 {@code god/}：城策这一批的改动范围只许落在
 * {@code sim/}、{@code command/}、{@code net/SimStateRecord.java} 和测试里（见 GATES.md 的 G149），
 * {@code god/} 那几个文件一行都不动；指令层本来就只是解析 + 回话，放在这里不欠任何东西。</p>
 */
public final class CityPolicyCommands {

    private CityPolicyCommands() {}

    /** 挂在 {@code /worldbox} 根下的 {@code city} 子节点。 */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("city")
                .then(Commands.literal("policy")
                        .then(Commands.argument("cityId", IntegerArgumentType.integer(1))
                                .then(Commands.argument("policy", StringArgumentType.word())
                                        .executes(CityPolicyCommands::policy))));
    }

    /** 一次改城策的回执。 */
    public record Outcome(boolean ok, String message, int cityId, CityPolicy policy, int troopsBefore,
                          int troopsAfter) {}

    private static int policy(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        int cityId = IntegerArgumentType.getInteger(context, "cityId");
        String raw = StringArgumentType.getString(context, "policy");
        Outcome outcome = apply(source, cityId, raw);
        if (outcome.ok()) {
            source.sendSuccess(() -> Component.literal(outcome.message()), false);
            return 1;
        }
        source.sendFailure(Component.literal(outcome.message()));
        return 0;
    }

    /**
     * 指令与 GameTest 共用的那一步：判权限 → 找城 → 认政策词 → 改 → 回一句话。
     *
     * <p>不抛异常：所有失败都以 {@code ok=false} + 一行大白话回来，指令层直接照着回。</p>
     */
    public static Outcome apply(CommandSourceStack source, int cityId, String rawPolicy) {
        if (!GodPermissions.allowed(source)) {
            return fail(GodPermissions.denyMessage(source), cityId);
        }
        SimControl sim = SimHost.get(source.getServer());
        if (sim == null) {
            return fail("模拟核心没起来，改不了城策（服务端还没准备好，稍后重试）", cityId);
        }
        City city = sim.city(cityId);
        if (city == null) {
            return fail("没有 " + cityId + " 号城（先 /worldbox sim city list 看看）", cityId);
        }
        CityPolicy policy = CityPolicy.fromId(rawPolicy);
        if (policy == null) {
            return fail("城策只认 " + CityPolicy.idList() + "，收到「" + rawPolicy + "」", cityId);
        }
        int before = city.troops;
        try {
            sim.setCityPolicy(cityId, policy);
        } catch (IllegalArgumentException e) {
            WorldBoxMod.LOGGER.info("[worldbox] city policy #{} → {} 失败：{}", cityId, policy.id(), e.getMessage());
            return fail("改不了：" + e.getMessage(), cityId);
        }
        int after = city.troops;
        String text = String.format(Locale.ROOT, "城 #%d「%s」城策改成 %s（兵 %d → %d）",
                city.id, city.name, policy.displayName(), before, after);
        WorldBoxMod.LOGGER.info("[worldbox] city policy: {}", text);
        return new Outcome(true, text, cityId, policy, before, after);
    }

    private static Outcome fail(String message, int cityId) {
        return new Outcome(false, message, cityId, null, 0, 0);
    }
}
