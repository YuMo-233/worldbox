package com.yumo233.worldbox.god;

import java.util.Locale;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ColonyOrderResult;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 上帝工具「对城下令」：扩张 / 出兵，一律走 {@code SimControl}，不碰 sim 包的数学。
 *
 * <p>工单 §2.3：非法输入回一行大白话，原因原文进日志；attack 的回话至少带兵力数字。</p>
 */
public final class OrderService {

    private static final Logger LOGGER = LogUtils.getLogger();

    private OrderService() {}

    /** 一次下令的回执。 */
    public record Outcome(boolean ok, String message, int cityId, int troops) {}

    /** {@code /worldbox order expand <cityId>}。 */
    public static Outcome expand(CommandSourceStack source, int cityId) {
        if (!GodPermissions.allowed(source, GodActionKind.ORDER_EXPAND)) {
            return fail(GodPermissions.denyMessage(source, GodActionKind.ORDER_EXPAND));
        }
        SimControl sim = SimHost.get(source.getServer());
        if (sim == null) {
            return fail("模拟核心没起来，下不了令（服务端还没准备好，稍后重试）");
        }
        City city = sim.city(cityId);
        if (city == null) {
            return fail("没有 #" + cityId + " 这座城，先 /worldbox sim city list 看看");
        }
        String problem = sourceProblem(source, sim, city);
        if (problem != null) {
            return fail(problem);
        }
        ColonyOrderResult result = sim.orderCityExpansion(cityId);
        if (!result.success()) {
            LOGGER.info("[worldbox] order expand #{} 失败：{}", cityId, result.reason());
            return fail("扩不了：" + result.reason());
        }
        String text = SettleService.expeditionMessage(result);
        LOGGER.info("[worldbox] order expand: {}", text);
        return new Outcome(true, text, cityId, result.escortStrength());
    }

    /** {@code /worldbox order attack <cityId> <targetCityId>}。 */
    public static Outcome attack(CommandSourceStack source, int cityId, int targetCityId) {
        if (!GodPermissions.allowed(source, GodActionKind.ORDER_ATTACK)) {
            return fail(GodPermissions.denyMessage(source, GodActionKind.ORDER_ATTACK));
        }
        SimControl sim = SimHost.get(source.getServer());
        if (sim == null) {
            return fail("模拟核心没起来，下不了令（服务端还没准备好，稍后重试）");
        }
        City city = sim.city(cityId);
        if (city == null) {
            return fail("没有 #" + cityId + " 这座城，先 /worldbox sim city list 看看");
        }
        String problem = sourceProblem(source, sim, city);
        if (problem != null) {
            return fail(problem);
        }
        City target = sim.city(targetCityId);
        if (target == null) {
            return fail("没有 #" + targetCityId + " 这个目标城，先 /worldbox sim city list 看看");
        }
        int troops = city.troops;
        try {
            sim.orderAttack(cityId, targetCityId);
        } catch (IllegalArgumentException e) {
            LOGGER.info("[worldbox] order attack #{} → #{} 失败：{}", cityId, targetCityId, e.getMessage());
            return fail("打不了：" + e.getMessage());
        }
        Army army = null;
        for (Army candidate : sim.armies()) {
            if (candidate.homeCityId == cityId && candidate.targetCityId == targetCityId) {
                army = candidate;
                break;
            }
        }
        String text = String.format(Locale.ROOT,
                "城 #%d「%s」出兵 %d 打城 #%d「%s」（军 #%s，城里还剩 %d 兵）",
                city.id, city.name, troops, target.id, target.name,
                army == null ? "?" : Integer.toString(army.id), city.troops);
        LOGGER.info("[worldbox] order attack: {}", text);
        return new Outcome(true, text, cityId, troops);
    }

    private static Outcome fail(String message) {
        return new Outcome(false, message, 0, 0);
    }

    private static String sourceProblem(CommandSourceStack source, SimControl sim, City city) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return source.getEntity() == null && source.hasPermission(4) ? null : "这条军令需要玩家身份。";
        }
        int polityId = sim.playerPolityId(player.getUUID().toString());
        if (polityId <= 0 || sim.polity(polityId) == null) {
            return "请先入局选定自己的王国，再下令。";
        }
        return polityId == city.polityId ? null : "只能给自己王国的城下令。";
    }
}
