package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 殖民落点（item 210，A 落点式）的 GameTest。
 *
 * <p>三件事：给了合法落点就在那儿建城、落点非法就退回自动选点（不卡住分城）、
 * 落点用掉即清空并且诊断指令读得出来。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ColonySiteGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;

    /** 母城在正中，人口 200 → 3 级城（疆域 90、分城半径 270）；间距钉 60。 */
    private static final int HOME_X = 128;
    private static final int HOME_Z = 128;
    private static final int MIN_DISTANCE = 60;

    /** 合法落点：距母城 80 格。 */
    private static final int SITE_X = 208;
    private static final int SITE_Z = 128;

    // ------------------------------------------------------------ G514

    /** G514：玩家指定一个合法落点，下一座新城就长在那个点上（自动分城的触发条件一个没动）。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g514")
    public static void colony_target_founds_city_there(GameTestHelper helper) {
        SandboxSim sim = oneCityWorld();
        int polity = sim.polities().iterator().next().id;
        int home = sim.cities().iterator().next().id;
        sim.orderExpand(home);
        sim.setColonyTarget(polity, SITE_X, SITE_Z);

        check(sim.colonyTarget() != null, "落点应该记下来");
        sim.tick();

        check(sim.cities().size() == 2, "落点合法时应当照常分出一座新城，实际 " + sim.cities().size() + " 座");
        City founded = cityAt(sim, SITE_X, SITE_Z);
        check(founded != null, "新城必须正好长在落点 (" + SITE_X + "," + SITE_Z + ") 上，实际城：" + describeAll(sim));
        check(founded.polityId == polity, "新城归属母城所在王国");
        check(sim.lastExpansionChoice() == SandboxSim.ColonyChoice.COLONY,
                "上次分城的来源应记为「按落点」，实际 " + sim.lastExpansionChoice());
        check(sim.lastColonyReject().isEmpty(), "合法落点不该留拒绝原因，实际：" + sim.lastColonyReject());
        check(sim.colonyTarget() == null, "落点是一次性的，用掉后必须清空");

        done(helper, "colony_target_founds_city_there");
    }

    // ------------------------------------------------------------ G515

    /** G515：落点非法（离已有城太近 / 地形不可建）不卡住分城，退回自动选点并把原因记进诊断读数。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g515")
    public static void colony_illegal_target_falls_back_to_auto(GameTestHelper helper) {
        // (a) 离已有城太近：距母城 10 格 < 间距 60
        SandboxSim tooClose = oneCityWorld();
        int polity = tooClose.polities().iterator().next().id;
        int home = tooClose.cities().iterator().next().id;
        tooClose.orderExpand(home);
        int badX = HOME_X + 10;
        tooClose.setColonyTarget(polity, badX, HOME_Z);
        tooClose.tick();

        check(tooClose.cities().size() == 2,
                "落点非法也不许卡住分城，自动选点该照样分出一座，实际 " + tooClose.cities().size() + " 座");
        check(cityAt(tooClose, badX, HOME_Z) == null, "城不该建在被拒绝的落点上");
        check(tooClose.lastExpansionChoice() == SandboxSim.ColonyChoice.AUTO,
                "退回自动选点时来源应记为「自动」，实际 " + tooClose.lastExpansionChoice());
        check(tooClose.lastColonyReject().contains("太近"),
                "拒绝原因应写清「太近」，实际：" + tooClose.lastColonyReject());
        check(tooClose.colonyTarget() != null, "被拒的落点不算用掉，仍留着等下次机会");

        // (b) 地形不可建：整个盘只有落点那一格是水
        SandboxSim onWater = oneCityWorld((x, z) -> !(x == SITE_X && z == SITE_Z));
        int polity2 = onWater.polities().iterator().next().id;
        int home2 = onWater.cities().iterator().next().id;
        onWater.orderExpand(home2);
        onWater.setColonyTarget(polity2, SITE_X, SITE_Z);
        onWater.tick();

        check(onWater.cities().size() == 2, "落点在水里也要照常分城（退回自动选点）");
        check(cityAt(onWater, SITE_X, SITE_Z) == null, "水里不能建城");
        check(onWater.lastColonyReject().contains("地形不可建城"),
                "拒绝原因应写清地形不可建，实际：" + onWater.lastColonyReject());

        done(helper, "colony_illegal_target_falls_back_to_auto");
    }

    // ------------------------------------------------------------ G516

    /** G516：指令能记下 / 查 / 清落点，诊断读数三段（当前落点 / 上次分城来源 / 拒绝原因）都对。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g516")
    public static void colony_command_roundtrip(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SandboxSim sim = freshGame(server);
        int polity = sim.foundPolity("测", 0xFFFF0000);
        int home = sim.foundCityForce(polity, HOME_X, HOME_Z, 200, "母城");
        sim.setSettleMinDistance(MIN_DISTANCE);

        FakeSource op = fakeSource(server, sandbox, 4, false);

        String empty = run(server, op, "worldbox sim colony");
        check(empty.contains("落点：无"), "还没设落点时读数应写「落点：无」，实际：" + empty);
        check(empty.contains("上次分城：还没分过城"), "还没分过城时读数应明说，实际：" + empty);

        String set = run(server, op, "worldbox sim colony set " + SITE_X + " " + SITE_Z + " " + polity);
        check(set.contains("下一座新城落点"), "设落点的回话不对：" + set);
        check(set.contains(SITE_X + "," + SITE_Z), "回话应带上落点坐标，实际：" + set);

        String afterSet = run(server, op, "worldbox sim colony");
        check(afterSet.contains("落点：" + SITE_X + "," + SITE_Z),
                "设完之后读数应报出新落点，实际：" + afterSet);
        check(afterSet.contains("国#" + polity), "读数应带上落点归属王国，实际：" + afterSet);

        // 走一天让分城真的发生在这点上
        sim.orderExpand(home);
        sim.tick();
        check(cityAt(sim, SITE_X, SITE_Z) != null, "指令记下的落点必须真的建出城，实际：" + describeAll(sim));

        String afterBuild = run(server, op, "worldbox sim colony");
        check(afterBuild.contains("落点：无"), "落点用掉后读数应回到「落点：无」，实际：" + afterBuild);
        check(afterBuild.contains("上次分城：按落点"),
                "上次分城来源应报「按落点」，实际：" + afterBuild);
        check(afterBuild.contains("落点拒绝原因：无"), "没被拒过时应报「无」，实际：" + afterBuild);

        String cleared = run(server, op, "worldbox sim colony clear");
        check(cleared.contains("本来就没有落点"), "没有落点时 clear 应说明，实际：" + cleared);

        // 非法落点：读数要能报出拒绝原因与「已退回自动选点」
        int second = sim.cities().iterator().next().id;
        sim.setColonyTarget(polity, HOME_X + 5, HOME_Z);
        sim.orderExpand(second);
        for (int i = 0; i < SimRules.EXPAND_COOLDOWN_DAYS + 2; i++) {
            sim.tick();
        }
        String rejected = run(server, op, "worldbox sim colony");
        check(rejected.contains("落点拒绝原因："), "被拒过之后读数应带拒绝原因，实际：" + rejected);
        check(rejected.contains("已退回自动选点"), "读数应写明已退回自动选点，实际：" + rejected);

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "colony_command_roundtrip");
    }

    // ------------------------------------------------------------ 工具

    private static SandboxSim oneCityWorld() {
        return oneCityWorld(SimTerrain.allLand());
    }

    private static SandboxSim oneCityWorld(SimTerrain terrain) {
        SandboxSim sim = new SandboxSim(SEED, SIZE, terrain);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        sim.foundCityForce(polity, HOME_X, HOME_Z, 200, "母城");
        sim.setSettleMinDistance(MIN_DISTANCE);
        return sim;
    }

    private static City cityAt(SandboxSim sim, int x, int z) {
        for (City city : sim.cities()) {
            if (city.x == x && city.z == z) {
                return city;
            }
        }
        return null;
    }

    private static String describeAll(SandboxSim sim) {
        StringBuilder text = new StringBuilder();
        for (City city : sim.cities()) {
            text.append('[').append(city.describe()).append(']');
        }
        return text.toString();
    }

    private static void done(GameTestHelper helper, String name) {
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", name);
    }

    private static SandboxSim freshGame(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.startEmpty(server);
        SandboxSim sim = SimHost.get(server);
        if (sim == null) {
            throw new AssertionError("沙盘维度没准备好，SimHost.get 返回 null");
        }
        return sim;
    }

    private static void cleanup(MinecraftServer server) {
        CityBuilder.clearAll(server);
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.get(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            throw new AssertionError("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return level;
    }

    private static FakeSource fakeSource(MinecraftServer server, ServerLevel level, int permission, boolean godTag) {
        Recorder recorder = new Recorder();
        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
        stand.setPos(0.0d, 100.0d, 0.0d);
        if (godTag) {
            stand.addTag("god");
        }
        CommandSourceStack stack = new CommandSourceStack(recorder, Vec3.ZERO, Vec2.ZERO, level,
                permission, "gametest", Component.literal("gametest"), server, stand);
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

    private record FakeSource(CommandSourceStack stack, Recorder recorder) {
    }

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
