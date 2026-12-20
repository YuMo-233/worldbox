package com.yumo233.worldbox.god;

import java.util.Locale;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 上帝工具「放移民建城」：在玩家指的地儿建一座城，归玩家自己的王国；没有王国就新开一个。
 *
 * <p>工单 §2.2：</p>
 * <ul>
 *   <li>城必须归<b>玩家自己的王国</b>（{@code sim.playerPolityId()}）；没有就
 *       {@code foundPolity("&lt;玩家名&gt;的国", 下一色)} 再 {@code setPlayerPolity}；</li>
 *   <li>位置非法时把 {@link IllegalArgumentException} 的原文翻成一行大白话，原文进日志；</li>
 *   <li>建完<b>立刻</b>踢一脚 {@link CityBuilder}，把第一版房屋铺出来，回话报铺了多少格。</li>
 * </ul>
 */
public final class SettleService {

    /** 新城的开局人口（和世界开局一个口径）。 */
    public static final int SETTLE_POPULATION = 20;
    /** 建完立刻铺第一版房屋最多铺几轮（每轮是一整份建造预算）。 */
    private static final int FIRST_BUILD_ROUNDS = 512;

    private static final Logger LOGGER = LogUtils.getLogger();

    private SettleService() {}

    /** 一次建城的回执。 */
    public record Outcome(boolean ok, String message, int cityId, int polityId, int placedBlocks) {}

    /**
     * 建城。
     *
     * @param polityId 指定王国；{@code null} 表示用玩家自己的（没有就新开）
     */
    public static Outcome settle(CommandSourceStack source, int x, int z, String name, Integer polityId) {
        if (!GodPermissions.allowed(source, GodActionKind.SETTLE)) {
            return fail(GodPermissions.denyMessage(source, GodActionKind.SETTLE));
        }
        MinecraftServer server = source.getServer();
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return fail("沙盘维度没加载，放不了移民（服务端还没准备好，稍后重试）");
        }
        SimControl sim = SimHost.get(server);
        if (sim == null) {
            return fail("模拟核心没起来，放不了移民（服务端还没准备好，稍后重试）");
        }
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
            targetPolity = ensurePlayerPolity(sim, source.getTextName());
            // Item 65：把王国和玩家 UUID 绑上，名牌拿它去拉皮肤。只写字段，不影响模拟。
            ServerPlayer player = source.getPlayer();
            if (player != null) {
                sim.bindPlayerPolity(player.getUUID().toString(), targetPolity);
            }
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
        // 建完立刻推一把建造器，把第一版房屋铺出来（工单要求，不等自然 tick）。
        CityBuilder.tick(server, sandbox, sim);
        CityBuilder.flush(server, FIRST_BUILD_ROUNDS);
        int blocks = CityBuilder.placedOf(server, cityId);

        String text = String.format(Locale.ROOT,
                "城 #%d「%s」建好了 @%d,%d 人口%d，归属 %s（#%d）；建造器立刻铺了 %d 格",
                cityId, cityName, city.x, city.z, city.population,
                polity == null ? "王国" + targetPolity : polity.name, targetPolity, blocks);
        LOGGER.info("[worldbox] settle 成功：{}（模拟城 {} 座）", text, sim.cities().size());
        return new Outcome(true, text, cityId, targetPolity, blocks);
    }

    /**
     * 纯模拟层建城（AI 工具 / 长线计划 / GameTest 用）：不碰服务器和建造器，由调用方决定何时铺房。
     * 文案带「城 #id」和建城坐标，计划执行器靠它把城 id 填进后续步骤。
     */
    public static Outcome settleSim(SimControl sim, int polityId, int x, int z, String name) {
        if (sim == null) {
            return new Outcome(false, "模拟核心没起来，建不了城。", 0, 0, 0);
        }
        Polity polity = sim.polity(polityId);
        if (polity == null) {
            return new Outcome(false, "找不到归属王国 #" + polityId + "。", 0, 0, 0);
        }
        String cityName = name == null ? "" : name.trim();
        if (cityName.isEmpty()) {
            cityName = "新移民城";
        }
        if (cityName.length() > 24) {
            cityName = cityName.substring(0, 24);
        }
        int cityId;
        try {
            cityId = sim.foundCity(polityId, x, z, SETTLE_POPULATION, cityName);
        } catch (IllegalArgumentException e) {
            LOGGER.info("[worldbox] settle(模拟层) 失败：王国#{} @{},{}「{}」—— {}", polityId, x, z, cityName,
                    e.getMessage());
            return new Outcome(false, "这儿建不了城：" + humanize(e.getMessage()), 0, polityId, 0);
        }
        City city = sim.city(cityId);
        String text = String.format(Locale.ROOT,
                "城 #%d「%s」建好了 @%d,%d 人口%d，归属 %s（#%d）；下一 tick 开始铺房",
                cityId, cityName, city.x, city.z, city.population, polity.name, polityId);
        LOGGER.info("[worldbox] settle(模拟层) 成功：{}（模拟城 {} 座）", text, sim.cities().size());
        return new Outcome(true, text, cityId, polityId, 0);
    }

    /** 玩家自己的王国；没有就新开一个并记成玩家的。 */
    private static int ensurePlayerPolity(SimControl sim, String playerName) {
        int existing = sim.playerPolityId();
        if (existing > 0 && sim.polity(existing) != null) {
            return existing;
        }
        String owner = playerName == null || playerName.isBlank() ? "玩家" : playerName;
        int polityId = sim.foundPolity(owner + "的国", GodTools.nextPolityColor(sim));
        sim.setPlayerPolity(polityId);
        LOGGER.info("[worldbox] 玩家还没有王国，新开一个：#{}「{}」（旗色 #{}）",
                polityId, sim.polity(polityId).name,
                Integer.toHexString(sim.polity(polityId).colorArgb));
        return polityId;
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
        return new Outcome(false, message, 0, 0, 0);
    }
}
