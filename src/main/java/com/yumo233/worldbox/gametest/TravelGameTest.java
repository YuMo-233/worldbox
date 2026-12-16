package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TravelTargets;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * {@code /worldbox travel ...}（城与城之间瞬移）的端到端 GameTest。
 *
 * <p>这里第一次用 mock ServerPlayer：{@code helper.makeMockServerPlayerInLevel()} 造一个真玩家
 * （带 connection），再 {@code teleportTo} 进沙盘，指令树里 {@code source.getPlayer()} 才拿得到人。
 * 同一维度内传送走 {@code connection.teleport → absMoveTo}，是同步的，指令返回后立刻能断言坐标。</p>
 */
@SuppressWarnings({"deprecation", "removal"})
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class TravelGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    // ------------------------------------------------------------ 五个门禁

    /** 传到某座城：水平坐标正好落在城中心列，Y 是那列地面顶上 +1（非旁观者站地）。 */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void travel_city_lands_in_city(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = requireSandbox(helper);
        if (sandbox == null) {
            return;
        }
        ensureCities(server, 2);
        List<TravelTargets.CityRef> cities = refs(server);
        helper.assertTrue(cities.size() >= 2, "沙盘里的城不够（" + cities.size() + " 座），测不了 city");
        TravelTargets.CityRef target = cities.get(cities.size() - 1);

        ServerPlayer player = spawnInSandbox(helper, sandbox);
        try {
            int result = run(player, "/worldbox travel city " + target.id());
            helper.assertTrue(result > 0, "travel city " + target.id() + " 没成功（返回 " + result + "）");

            double expectedX = target.x() + 0.5;
            double expectedZ = target.z() + 0.5;
            int topY = sandbox.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, target.x(), target.z()) - 1;
            double expectedY = Math.min(TravelTargets.landingY(topY, false), sandbox.getMaxBuildHeight() - 2.0);

            helper.assertTrue(Math.abs(player.getX() - expectedX) < 1e-4,
                    "X 不对：期望 " + expectedX + "，实际 " + player.getX());
            helper.assertTrue(Math.abs(player.getZ() - expectedZ) < 1e-4,
                    "Z 不对：期望 " + expectedZ + "，实际 " + player.getZ());
            helper.assertTrue(Math.abs(player.getY() - expectedY) < 1e-4,
                    "Y 不对：期望 " + expectedY + "（列顶 " + topY + " 再 +1），实际 " + player.getY());
            helper.assertTrue(expectedY > sandbox.getMinBuildHeight() + 32,
                    "落点 Y 太低（" + expectedY + "），像是区块没加载、高度图返回了最低点");
            BlockPos below = BlockPos.containing(player.getX(), player.getY() - 1.0, player.getZ());
            helper.assertTrue(!sandbox.getBlockState(below).isAir(),
                    "站地落点下面是空气，人等于掉进地底：" + below);

            int radius = CityPlots.platformRadius(target.tier());
            double dx = player.getX() - expectedX;
            double dz = player.getZ() - expectedZ;
            helper.assertTrue(Math.sqrt(dx * dx + dz * dz) <= radius,
                    "落点跑到城的平台半径（" + radius + "）外面去了");

            LOGGER.info("[worldbox-gametest] PASS {}（#{} {} → {},{},{}）", "travel_city_lands_in_city",
                    target.id(), target.name(), fmt(player.getX()), fmt(player.getY()), fmt(player.getZ()));
            helper.succeed();
        } finally {
            release(player);
        }
    }

    /** next 按 id 顺序往下走，末尾回到第一座。 */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void travel_next_cycles(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = requireSandbox(helper);
        if (sandbox == null) {
            return;
        }
        ensureCities(server, 3);
        List<TravelTargets.CityRef> cities = refs(server);
        helper.assertTrue(cities.size() >= 3, "沙盘里的城不够（" + cities.size() + " 座），测不了 next");

        List<Integer> ids = TravelTargets.sortedIds(cities);
        TravelTargets.CityRef last = byId(cities, ids.get(ids.size() - 1));
        TravelTargets.CityRef first = byId(cities, ids.get(0));
        TravelTargets.CityRef second = byId(cities, ids.get(1));

        ServerPlayer player = spawnInSandbox(helper, sandbox);
        try {
            int result = run(player, "/worldbox travel city " + last.id());
            helper.assertTrue(result > 0, "先传到最后一城 #" + last.id() + " 没成功");
            assertAt(player, last, sandbox, helper, "先落到最后一城");

            result = run(player, "/worldbox travel next");
            helper.assertTrue(result > 0, "从最后一城 next 没成功（返回 " + result + "）");
            assertAt(player, first, sandbox, helper, "末尾 next 应回到第一城");

            result = run(player, "/worldbox travel next");
            helper.assertTrue(result > 0, "从第一城 next 没成功（返回 " + result + "）");
            assertAt(player, second, sandbox, helper, "第一城 next 应到第二城");

            LOGGER.info("[worldbox-gametest] PASS {}（{} 座城，{} → {} → {}）", "travel_next_cycles",
                    ids.size(), last.id(), first.id(), second.id());
            helper.succeed();
        } finally {
            release(player);
        }
    }

    /** nearest 排除脚下这座，选真正最近的那座。 */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void travel_nearest_picks_closest(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = requireSandbox(helper);
        if (sandbox == null) {
            return;
        }
        ensureCities(server, 3);
        List<TravelTargets.CityRef> cities = refs(server);
        helper.assertTrue(cities.size() >= 3, "沙盘里的城不够（" + cities.size() + " 座），测不了 nearest");

        TravelTargets.CityRef from = cities.get(0);
        // 期望值直接问纯逻辑（它自己有单测），这里只验「指令真的把人送过去了」。
        TravelTargets.CityRef expected = TravelTargets.nearest(cities, from.x() + 0.5, from.z() + 0.5, from.id());
        helper.assertTrue(expected != null, "站在 #" + from.id() + " 中心，nearest 竟然是 null");

        ServerPlayer player = spawnInSandbox(helper, sandbox);
        try {
            int result = run(player, "/worldbox travel city " + from.id());
            helper.assertTrue(result > 0, "先传到 #" + from.id() + " 没成功");
            assertAt(player, from, sandbox, helper, "先落到起点城");

            result = run(player, "/worldbox travel nearest");
            helper.assertTrue(result > 0, "travel nearest 没成功（返回 " + result + "）");
            assertAt(player, expected, sandbox, helper, "nearest 应去 #" + expected.id());

            LOGGER.info("[worldbox-gametest] PASS {}（从 #{} 到 #{}）", "travel_nearest_picks_closest",
                    from.id(), expected.id());
            helper.succeed();
        } finally {
            release(player);
        }
    }

    /** 不在沙盘维度的玩家：礼貌失败，一个人都不动。 */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void travel_outside_sandbox_refused(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = SandboxLevelFixture.get(server);
        if (sandbox == null) {
            helper.fail("沙盘维度 worldbox:sandbox 没建出来");
            return;
        }
        ensureCities(server, 1);
        List<TravelTargets.CityRef> cities = refs(server);
        helper.assertTrue(!cities.isEmpty(), "沙盘里一座城都没有，测不了拒绝路径");

        ServerPlayer player = detachedPlayer(server, server.overworld());
        try {
            ServerLevel before = (ServerLevel) player.level();
            double x = player.getX();
            double y = player.getY();
            double z = player.getZ();
            helper.assertTrue(before.dimension().equals(Level.OVERWORLD),
                    "测试玩家没落在主世界，而是 " + before.dimension().location());

            int result = run(player, "/worldbox travel city " + cities.get(0).id());
            helper.assertTrue(result == 0, "沙盘外执行 travel 竟然返回 " + result + "（应为 0）");
            helper.assertTrue(player.level() == before, "玩家被挪到别的维度了：" + player.level().dimension().location());
            helper.assertTrue(Math.abs(player.getX() - x) < 1e-6
                            && Math.abs(player.getY() - y) < 1e-6
                            && Math.abs(player.getZ() - z) < 1e-6,
                    "沙盘外执行 travel 竟然动了玩家：" + fmt(player.getX()) + "," + fmt(player.getY()) + "," + fmt(player.getZ()));

            LOGGER.info("[worldbox-gametest] PASS {}（主世界 {},{},{} 没动）", "travel_outside_sandbox_refused",
                    fmt(x), fmt(y), fmt(z));
            helper.succeed();
        } finally {
            release(player);
        }
    }

    /** 悬空落点（旁观者 +30）传完不带速度、不记下落距离。 */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void travel_no_fall_damage(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = requireSandbox(helper);
        if (sandbox == null) {
            return;
        }
        ensureCities(server, 2);
        List<TravelTargets.CityRef> cities = refs(server);
        helper.assertTrue(cities.size() >= 2, "沙盘里的城不够（" + cities.size() + " 座），测不了落体");
        TravelTargets.CityRef target = cities.get(1);

        ServerPlayer player = spawnInSandbox(helper, sandbox);
        try {
            player.setGameMode(GameType.SPECTATOR);
            helper.assertTrue(player.isSpectator(), "切成旁观者没生效，测不了俯瞰落点");

            int result = run(player, "/worldbox travel city " + target.id());
            helper.assertTrue(result > 0, "旁观者 travel 没成功（返回 " + result + "）");

            int topY = sandbox.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, target.x(), target.z()) - 1;
            double expectedY = Math.min(TravelTargets.landingY(topY, true), sandbox.getMaxBuildHeight() - 2.0);
            helper.assertTrue(Math.abs(player.getY() - expectedY) < 1e-4,
                    "旁观者 Y 不对：期望 " + expectedY + "（列顶 " + topY + " 再 +30），实际 " + player.getY());
            helper.assertTrue(player.getY() > topY + 1.0, "旁观者没悬空：" + player.getY() + " vs 列顶 " + topY);

            Vec3 motion = player.getDeltaMovement();
            helper.assertTrue(motion.length() < 1e-9, "传完还带着速度：" + motion);
            helper.assertTrue(player.fallDistance == 0.0F, "传完 fallDistance 不是 0：" + player.fallDistance);

            LOGGER.info("[worldbox-gametest] PASS {}（#{} 悬空 y={}，速度 0，fallDistance 0）", "travel_no_fall_damage",
                    target.id(), fmt(player.getY()));
            helper.succeed();
        } finally {
            release(player);
        }
    }

    // ------------------------------------------------------------ 辅助

    private static ServerLevel requireSandbox(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            helper.fail("沙盘维度 worldbox:sandbox 没建出来");
        }
        return sandbox;
    }

    /**
     * 造一个「脱离玩家列表」的真 ServerPlayer：只挂一个内存连接，不调 placeNewPlayer。
     *
     * <p>不能走 {@code helper.makeMockServerPlayerInLevel()}：它进 placeNewPlayer 会触发
     * PlayerLoggedInEvent，而 dev 环境里的其它模组（yumoai）会借这个事件给玩家推自定义 payload；
     * 伪造连接的协议协商没做过，NeoForge 直接抛
     * {@code UnsupportedOperationException: Payload yumoai:node_query may not be sent to the client!}，
     * 测试还没开跑就挂了。这里只建对象、挂 listener，不碰事件、不进玩家列表 —— travel 指令要的
     * 只是「level 对、拿得到 connection」的 ServerPlayer。</p>
     */
    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), "travel-test");
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }

    /** 造一个真玩家直接放进沙盘（同维度传送走 connection.teleport，同步生效），再切成创造（非旁观者、站地）。 */
    private static ServerPlayer spawnInSandbox(GameTestHelper helper, ServerLevel sandbox) {
        ServerPlayer player = detachedPlayer(helper.getLevel().getServer(), sandbox);
        SandboxParams params = SandboxParams.get();
        double y = Math.min(sandbox.getMaxBuildHeight() - 4.0, 200.0);
        player.teleportTo(sandbox, params.centerX(), y, params.centerZ(), 0.0F, 0.0F);
        player.setGameMode(GameType.CREATIVE);
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0.0F;
        if (player.level() != sandbox) {
            throw new IllegalStateException("测试玩家没进沙盘，而是 "
                    + player.level().dimension().location());
        }
        return player;
    }

    /** 指令走玩家身份（控制台 4 级权限，withEntity 后 getPlayer() 才拿得到人）。 */
    private static int run(ServerPlayer player, String command) {
        MinecraftServer server = player.server;
        // Brigadier 的 parse(String) 不认开头的斜杠（Commands.performPrefixedCommand 是自己剥的），这里也剥一下。
        String bare = command.startsWith("/") ? command.substring(1) : command;
        try {
            return server.getCommands().getDispatcher().execute(
                    bare, server.createCommandSourceStack().withEntity(player));
        } catch (Exception problem) {
            LOGGER.error("[worldbox-gametest] 指令 {} 执行失败", command, problem);
            return -1;
        }
    }

    /** 玩家当前坐标是不是正好站在城里（水平到城中心 0、Y 按站立口径算）。 */
    private static void assertAt(ServerPlayer player, TravelTargets.CityRef city, ServerLevel sandbox,
            GameTestHelper helper, String what) {
        double expectedX = city.x() + 0.5;
        double expectedZ = city.z() + 0.5;
        int topY = sandbox.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, city.x(), city.z()) - 1;
        helper.assertTrue(topY > sandbox.getMinBuildHeight() + 32,
                what + "：城那列的高度只有 " + topY + "，像区块没加载（沙盘最低点 "
                        + sandbox.getMinBuildHeight() + "）");
        double expectedY = Math.min(TravelTargets.landingY(topY, player.isSpectator()),
                sandbox.getMaxBuildHeight() - 2.0);
        helper.assertTrue(Math.abs(player.getX() - expectedX) < 1e-4
                        && Math.abs(player.getZ() - expectedZ) < 1e-4,
                what + "：水平坐标不对，期望 " + expectedX + "," + expectedZ
                        + "，实际 " + fmt(player.getX()) + "," + fmt(player.getZ()));
        helper.assertTrue(Math.abs(player.getY() - expectedY) < 1e-4,
                what + "：Y 不对，期望 " + expectedY + "，实际 " + fmt(player.getY()));
    }

    private static List<TravelTargets.CityRef> refs(MinecraftServer server) {
        List<TravelTargets.CityRef> out = new ArrayList<>();
        SimControl sim = SimHost.control(server);
        if (sim == null) {
            return out;
        }
        for (City city : sim.cities()) {
            out.add(new TravelTargets.CityRef(city.id, city.name, city.x, city.z, city.tier, city.population));
        }
        out.sort(Comparator.comparingInt(TravelTargets.CityRef::id));
        return out;
    }

    private static TravelTargets.CityRef byId(List<TravelTargets.CityRef> cities, int id) {
        for (TravelTargets.CityRef city : cities) {
            if (city.id() == id) {
                return city;
            }
        }
        throw new IllegalStateException("城表里没有 #" + id);
    }

    /**
     * 保证至少有 {@code need} 座城。
     *
     * <p>开局城数取决于配置（AI 王国数可以是 0），门禁不能假设；不够就往棋盘上按固定环位补。
     * 位置全由边长算出来，换 512 / 1024 都对得上，绝不写死坐标。</p>
     */
    private static void ensureCities(MinecraftServer server, int need) {
        SimControl sim = SimHost.control(server);
        if (sim == null || sim.cities().size() >= need) {
            return;
        }
        SandboxParams params = SandboxParams.get();
        int center = params.size() / 2;
        int step = Math.max(48, params.size() / 8);
        int polity = sim.playerPolityId();
        if (polity == 0 && !sim.polities().isEmpty()) {
            polity = sim.polities().iterator().next().id;
        }
        int[][] dirs = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}, {1, 1}, {-1, 1}, {1, -1}, {-1, -1}};
        int tries = 0;
        for (int ring = 1; ring <= 3 && sim.cities().size() < need; ring++) {
            for (int[] dir : dirs) {
                if (sim.cities().size() >= need || tries++ > 24) {
                    break;
                }
                int x = center + dir[0] * step * ring;
                int z = center + dir[1] * step * ring;
                if (x <= 8 || z <= 8 || x >= params.size() - 8 || z >= params.size() - 8) {
                    continue;
                }
                int id = sim.foundCityForce(polity, x, z, 120, "补城" + ring + (dir[0] + 2) + (dir[1] + 2));
                if (id > 0) {
                    LOGGER.info("[worldbox-gametest] 补城 #{} @{},{}（原来不足 {} 座）", id, x, z, need);
                }
            }
        }
        LOGGER.info("[worldbox-gametest] 城表就绪：{} 座（要 {} 座）", sim.cities().size(), need);
    }

    /** 收尾：这玩家从没进过 PlayerList、也没有实体挂在世界里，记一行落点（报告要用）就够。 */
    private static void release(ServerPlayer player) {
        LOGGER.info("[worldbox-gametest] 测试玩家收尾：{} 停在 {},{},{}（维度 {}）",
                player.getName().getString(),
                fmt(player.getX()), fmt(player.getY()), fmt(player.getZ()),
                player.level().dimension().location());
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
