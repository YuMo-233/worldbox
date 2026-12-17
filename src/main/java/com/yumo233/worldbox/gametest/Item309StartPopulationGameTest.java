package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SetupSites;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.Polity;

/**
 * Item 309 的验收用例：开局人口（{@code startPopulation}）要同时管住「玩家投部落建的那座城」
 * 与「开跑时按规则撒的野生 AI 王国城」，两处都读 {@code rules.startPopulation()}。
 *
 * <p>修之前：玩家城固定 60（{@code SetupService.SETUP_POPULATION}），AI 城读 Config 默认 20，
 * 界面上的「开局人口」卡又是 20 —— 三处三样。修完之后两处都跟着规则走，界面写的数就是实际开城人口。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class Item309StartPopulationGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    // ------------------------------------------------------------ 20 人

    /** 规则写 20：玩家城与 AI 城开城人口都是 20。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "item309_pop20")
    public static void start_population_20_applies_to_player_and_ai(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);

        ServerPlayer a = detachedPlayer(server, sandbox, "item309-a");
        GameService.setParticipantsForTesting(server, List.of(a));
        GameService.setRule(server, "startPopulation", "20");
        GameService.setRule(server, "wildAiPolities", "2");
        run(server, fakeSource(server, sandbox, 4, false), "worldbox game start");

        SimControl sim = SimHost.control(server);
        int[] spot = settleableSpot(server, sim, sim.size() / 4, sim.size() / 4, null);
        GameService.Outcome placed = GameService.placePlayer(a, spot[0], spot[1]);
        check(placed.ok(), "玩家落子应成功，实际：" + placed.message());
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "全员落定后应自动 RUNNING，实际阶段：" + GameService.state(server).phase());

        check(sim.city(playerCity(sim, a.getUUID().toString())).population == 20,
                "玩家城开城人口应是规则值 20");
        int aiCount = 0;
        for (Polity polity : sim.polities()) {
            if (polity.id == sim.playerPolityId(a.getUUID().toString())) {
                continue;
            }
            for (int cityId : polity.cityIds) {
                aiCount++;
                check(sim.city(cityId).population == 20,
                        "AI 城 #" + cityId + " 开城人口应是规则值 20，实际：" + sim.city(cityId).population);
            }
        }
        check(aiCount >= 1, "至少应有一座 AI 城，实际 0");

        cleanup(server);
        pass("start_population_20_applies_to_player_and_ai");
        helper.succeed();
    }

    // ------------------------------------------------------------ 60 人

    /** 规则写 60：玩家城与 AI 城开城人口都是 60（旧实现玩家城恒 60 是巧合，这里连 AI 一起钉住）。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "item309_pop60")
    public static void start_population_60_applies_to_player_and_ai(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);

        ServerPlayer a = detachedPlayer(server, sandbox, "item309-b");
        GameService.setParticipantsForTesting(server, List.of(a));
        GameService.setRule(server, "startPopulation", "60");
        GameService.setRule(server, "wildAiPolities", "2");
        run(server, fakeSource(server, sandbox, 4, false), "worldbox game start");

        SimControl sim = SimHost.control(server);
        int[] spot = settleableSpot(server, sim, sim.size() / 4, sim.size() / 4, null);
        GameService.Outcome placed = GameService.placePlayer(a, spot[0], spot[1]);
        check(placed.ok(), "玩家落子应成功，实际：" + placed.message());
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "全员落定后应自动 RUNNING，实际阶段：" + GameService.state(server).phase());

        check(sim.city(playerCity(sim, a.getUUID().toString())).population == 60,
                "玩家城开城人口应是规则值 60");
        int aiCount = 0;
        for (Polity polity : sim.polities()) {
            if (polity.id == sim.playerPolityId(a.getUUID().toString())) {
                continue;
            }
            for (int cityId : polity.cityIds) {
                aiCount++;
                check(sim.city(cityId).population == 60,
                        "AI 城 #" + cityId + " 开城人口应是规则值 60，实际：" + sim.city(cityId).population);
            }
        }
        check(aiCount >= 1, "至少应有一座 AI 城，实际 0");

        cleanup(server);
        pass("start_population_60_applies_to_player_and_ai");
        helper.succeed();
    }

    // ------------------------------------------------------------ 工具

    /** 玩家名下那座城（{@code placePlayer} 只建一座）。 */
    private static int playerCity(SimControl sim, String playerUuid) {
        int polityId = sim.playerPolityId(playerUuid);
        if (polityId == 0) {
            throw new AssertionError("玩家名下没有王国");
        }
        Polity polity = sim.polity(polityId);
        if (polity.cityIds.size() != 1) {
            throw new AssertionError("玩家名下应正好一座城，实际 " + polity.cityIds.size() + " 座");
        }
        return polity.cityIds.iterator().next();
    }

    /** 造一个「脱离玩家列表」的真 ServerPlayer：只挂内存连接，不调 placeNewPlayer。 */
    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }

    /** 从 (cx,cz) 往外螺旋找第一个可建点（同 GameFramework2GameTest#settleableSpot 的口径）。 */
    private static int[] settleableSpot(MinecraftServer server, SimControl sim, int cx, int cz, int[] avoid) {
        int size = sim.size();
        int minDistance = sim.settleMinDistance();
        SetupSites.Grid grid = com.yumo233.worldbox.sandbox.SetupService.gridOf(server, sim);
        if (grid == null) {
            throw new AssertionError("真实沙盘高度图不可用，算不出可建栅格");
        }
        for (int radius = 0; radius < size / 2; radius += 4) {
            for (int dx = -radius; dx <= radius; dx += 4) {
                for (int dz = -radius; dz <= radius; dz += 4) {
                    int x = cx + dx;
                    int z = cz + dz;
                    if (x < 4 || z < 4 || x >= size - 4 || z >= size - 4) {
                        continue;
                    }
                    if (grid.reasonAt(x, z) != SetupSites.Reason.OK) {
                        continue;
                    }
                    if (!sim.isSettleable(x, z)) {
                        continue;
                    }
                    if (avoid != null && distanceSq(avoid[0], avoid[1], x, z) < (long) minDistance * minDistance) {
                        continue;
                    }
                    return new int[] { x, z };
                }
            }
        }
        throw new AssertionError("棋盘上找不到可建点，size=" + size);
    }

    private static long distanceSq(int ax, int az, int bx, int bz) {
        long dx = ax - bx;
        long dz = az - bz;
        return dx * dx + dz * dz;
    }

    /** 清空沙盘、重置对局状态，并让 CityBuilder 的测试模式就位。 */
    private static void freshGame(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.startEmpty(server);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        if (SimHost.control(server) == null) {
            throw new AssertionError("沙盘维度没准备好，SimHost.get 返回 null");
        }
    }

    /** 把棋盘恢复成自动开局 + IDLE，避免影响同一服务器上后面的既有 GameTest。 */
    private static void cleanup(MinecraftServer server) {
        CityBuilder.clearAll(server);
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            throw new AssertionError("沙盘维度 " + com.yumo233.worldbox.sandbox.SandboxDimension.ID + " 没注册出来");
        }
        return sandbox;
    }

    private static FakeSource fakeSource(MinecraftServer server, ServerLevel level,
                                          int permission, boolean godTag) {
        Recorder recorder = new Recorder();
        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
        stand.setPos(0.0, 100.0, 0.0);
        if (godTag) {
            stand.addTag("god");
        }
        CommandSourceStack stack = new CommandSourceStack(recorder, Vec3.ZERO, Vec2.ZERO, level, permission,
                "gametest", Component.literal("gametest"), server, stand);
        return new FakeSource(stack, recorder);
    }

    private static String run(MinecraftServer server, FakeSource source, String command) {
        source.recorder.messages.clear();
        server.getCommands().performPrefixedCommand(source.stack, command);
        return String.join("\n", source.recorder.messages);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    /** 打一行门禁能 grep 到的 PASS（NeoForge 的 GameTestRunner 本身不逐条打印用例名）。 */
    private static void pass(String name) {
        LOGGER.info("[worldbox-gametest] PASS {}", name);
    }

    private record FakeSource(CommandSourceStack stack, Recorder recorder) {
    }

    /** 把 sendSuccess / sendFailure 都收进列表的 CommandSource。 */
    private static final class Recorder implements CommandSource {
        private final List<String> messages = new ArrayList<>();

        @Override
        public void sendSystemMessage(Component component) {
            messages.add(component.getString());
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }
    }
}
