package com.yumo233.worldbox.god;

import java.util.Locale;
import java.util.UUID;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ColonyOrderResult;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/** 玩家定居令与管理员造景入口。玩家定居由开拓队护送移民，抵达后才建城。 */
public final class SettleService {

    /** 新城的开局人口（和世界开局一个口径）。 */
    public static final int SETTLE_POPULATION = 20;
    /** 管理员造景的快铺轮数上限。 */
    private static final int SCENE_BUILD_ROUNDS = 512;

    private static final Logger LOGGER = LogUtils.getLogger();

    private SettleService() {}

    /** 玩家派遣回执带开拓队，管理员造景回执带建好的城和铺设格数。 */
    public record Outcome(boolean ok, String message, int cityId, int polityId, int placedBlocks,
                          ColonyOrderResult expedition) {}

    /**
     * 玩家只能从自己绑定的王国派遣。无实体的四级指令来源可直接布置场景。
     *
     * @param polityId 可选的归属王国；玩家传入时必须与绑定王国一致
     */
    public static Outcome settle(CommandSourceStack source, int x, int z, String name, Integer polityId) {
        if (!GodPermissions.allowed(source, GodActionKind.SETTLE)) {
            return fail(GodPermissions.denyMessage(source, GodActionKind.SETTLE));
        }
        MinecraftServer server = source.getServer();
        ServerPlayer player = source.getPlayer();
        if (player == null && (source.getEntity() != null || !source.hasPermission(4))) {
            return fail("定居需要玩家身份。管理员可通过控制台布置场景。");
        }
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return fail("沙盘维度没加载，放不了移民（服务端还没准备好，稍后重试）");
        }
        SimControl sim = SimHost.get(server);
        if (sim == null) {
            return fail("模拟核心没起来，放不了移民（服务端还没准备好，稍后重试）");
        }
        if (player != null) {
            UUID playerId = player.getUUID();
            int selfPolityId = sim.playerPolityId(playerId.toString());
            if (selfPolityId <= 0 || sim.polity(selfPolityId) == null) {
                return fail("请先入局选定自己的王国，再派开拓队。");
            }
            if (polityId != null && polityId != selfPolityId) {
                return fail("只能派自己王国的开拓队。");
            }
            return settleSim(sim, playerId, selfPolityId, x, z, name);
        }
        if (sim.polities().isEmpty() && !GameService.developmentOpening(server)) {
            return fail(GameService.SELECT_PRESET);
        }
        return buildScene(server, sandbox, sim, x, z, name, polityId);
    }

    private static Outcome buildScene(MinecraftServer server, ServerLevel sandbox, SimControl sim,
            int x, int z, String name, Integer polityId) {
        String cityName = name == null ? "" : name.trim();
        if (cityName.isEmpty()) {
            cityName = "新移民城";
        }
        if (cityName.length() > 24) {
            cityName = cityName.substring(0, 24);
        }

        int targetPolity;
        if (polityId != null) {
            Polity polity = sim.polity(polityId);
            if (polity == null) {
                return fail("没有 #" + polityId + " 这个王国，先 /worldbox sim info 看看");
            }
            targetPolity = polity.id;
        } else {
            targetPolity = ensureScenePolity(sim);
        }

        int cityId;
        try {
            cityId = sim.foundCity(targetPolity, x, z, SETTLE_POPULATION, cityName);
        } catch (IllegalArgumentException e) {
            LOGGER.info("[worldbox] settle 失败：王国#{} @{},{}「{}」—— {}", targetPolity, x, z, cityName,
                    e.getMessage());
            return fail("这儿建不了城：" + humanize(e.getMessage()));
        }

        City city = sim.city(cityId);
        Polity polity = sim.polity(targetPolity);
        // 管理员造景立即摆好。玩家开拓队抵达后由正常施工 tick 建造。
        CityBuilder.tick(server, sandbox, sim);
        CityBuilder.flush(server, SCENE_BUILD_ROUNDS);
        int blocks = CityBuilder.placedOf(server, cityId);

        String text = String.format(Locale.ROOT,
                "管理员造景：城 #%d「%s」建好了 @%d,%d 人口%d，归属 %s（#%d）；已铺设 %d 格",
                cityId, cityName, city.x, city.z, city.population,
                polity == null ? "王国" + targetPolity : polity.name, targetPolity, blocks);
        LOGGER.info("[worldbox] settle 成功：{}（模拟城 {} 座）", text, sim.cities().size());
        return new Outcome(true, text, cityId, targetPolity, blocks, null);
    }

    /** AI、长线计划与上帝玩家共用的开拓令。 */
    public static Outcome settleSim(SimControl sim, UUID playerId, int polityId, int x, int z, String name) {
        if (sim == null) {
            return fail("模拟核心没起来，派不了开拓队。");
        }
        if (playerId == null || polityId <= 0 || sim.playerPolityId(playerId.toString()) != polityId
                || sim.polity(polityId) == null) {
            return fail("请先入局选定自己的王国。只能派自己王国的开拓队。");
        }
        ColonyOrderResult result = sim.orderColony(polityId, x, z);
        if (!result.success()) {
            return fail("开拓队派不出去：" + result.reason());
        }
        String text = expeditionMessage(result);
        if (name != null && !name.isBlank()) {
            text += " 城名将在建城时自动分配。";
        }
        LOGGER.info("[worldbox] 王国 #{} 开拓令：{}", polityId, text);
        return new Outcome(true, text, 0, polityId, 0, result);
    }

    private static int ensureScenePolity(SimControl sim) {
        int existing = sim.playerPolityId();
        if (existing > 0 && sim.polity(existing) != null) {
            return existing;
        }
        return sim.foundPolity("造景王国", GodTools.nextPolityColor(sim));
    }

    static String expeditionMessage(ColonyOrderResult result) {
        return String.format(Locale.ROOT,
                "「%s」已派开拓队 #%d 前往 (%d, %d)，路程 %d 格。从城里调出 %d 名移民、%d 名护卫，带走 %d 单位粮食。开拓队安全抵达后才会建城。",
                result.sourceCityName(), result.armyId(), result.x(), result.z(), result.distance(),
                result.population(), result.escortStrength(), result.food());
    }

    /** 把模拟层抛出来的英文/半中英文原因翻成一行大白话。 */
    private static String humanize(String reason) {
        if (reason == null || reason.isBlank()) {
            return "位置不合法（没给原因）";
        }
        if (reason.contains("too close") || reason.contains("距离")) {
            return "离别的城太近，挪远一点（" + reason + "）";
        }
        if (reason.contains("settleable") || reason.contains("水面") || reason.contains("不能建")) {
            return "这儿站不住脚（水里/斜坡上/没陆地），换块平地（" + reason + "）";
        }
        if (reason.contains("polity") || reason.contains("王国")) {
            return "王国不对（" + reason + "）";
        }
        if (reason.contains("outside") || reason.contains("board") || reason.contains("棋盘")) {
            return "跑到沙盘外面了（" + reason + "）";
        }
        return reason;
    }

    private static Outcome fail(String message) {
        return new Outcome(false, message, 0, 0, 0, null);
    }
}
