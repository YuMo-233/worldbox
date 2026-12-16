package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.command.CityPolicyCommands;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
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
 * 城策三选一（征兵 / 扩张 / 守城）的 GameTest，对应工单 G143~G147。
 *
 * <p>三处生效点（驻军、自动分城、自动出兵）+ 存档兼容 + 指令回执，每个用例独占一个 batch。
 * 数值全部是定死 seed 的，改了系数就红。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class CityPolicyGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;

    // ------------------------------------------------------------ G143

    /** G143：同人口下征兵城驻军 > 扩张城，且正好是驻军系数（±1）。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g143")
    public static void city_policy_muster_raises_garrison(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int polity = sim.foundPolity("测", 0xFFFF0000);
        int muster = sim.foundCityForce(polity, 60, 60, 100, "征兵城");
        int expand = sim.foundCityForce(polity, 140, 60, 100, "扩张城");
        int defend = sim.foundCityForce(polity, 60, 140, 100, "守城城");
        sim.setCityPolicy(muster, CityPolicy.MUSTER);
        sim.setCityPolicy(defend, CityPolicy.DEFEND);

        int musterTroops = sim.city(muster).troops;
        int expandTroops = sim.city(expand).troops;
        int defendTroops = sim.city(defend).troops;
        check(expandTroops == 10, "扩张档 100 人城驻军应为 10，实际 " + expandTroops);
        check(musterTroops == 15, "征兵档 100 人城驻军应为 15，实际 " + musterTroops);
        check(defendTroops == 12, "守城档 100 人城驻军应为 12，实际 " + defendTroops);
        check(Math.abs(musterTroops - expandTroops * SimRules.CITY_POLICY_GARRISON_MUSTER) <= 1.0d,
                "征兵/扩张驻军比例应符合 " + SimRules.CITY_POLICY_GARRISON_MUSTER
                        + "（±1）：" + musterTroops + " vs " + expandTroops);

        // 每日重算（tick 的 ② 步）之后政策不能被抹掉
        sim.tick();
        check(sim.city(muster).troops > sim.city(expand).troops,
                "过一天后征兵城驻军仍应多于扩张城：" + sim.city(muster).troops + " vs " + sim.city(expand).troops);
        check(sim.city(muster).policy == CityPolicy.MUSTER, "过一天后城策还是征兵");

        done(helper, "city_policy_muster_raises_garrison");
    }

    // ------------------------------------------------------------ G144

    /** G144：守城城在 WAR 中不会被 updateAiArmies 选为出兵源；扩张城同条件下照常出兵。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g144")
    public static void city_policy_defend_blocks_auto_attack(GameTestHelper helper) {
        int sentByDefend = aiArmiesSent(CityPolicy.DEFEND);
        int sentByExpand = aiArmiesSent(CityPolicy.EXPAND);
        check(sentByDefend == 0, "守城城不该作为 AI 出兵源，实际派出 " + sentByDefend + " 支");
        check(sentByExpand > 0, "扩张城同条件下应当出兵（对照），实际派出 " + sentByExpand + " 支");
        done(helper, "city_policy_defend_blocks_auto_attack");
    }

    /** 一座城的 AI 王国跟邻国开战，跑 3 天，数这座城派在外的军队。 */
    private static int aiArmiesSent(CityPolicy policy) {
        SimControl sim = SimHost.detachedSandbox(20261207L, SIZE);
        int red = sim.foundPolity("赤", 0xFFFF0000);
        int blue = sim.foundPolity("蓝", 0xFF0000FF);
        int home = sim.foundCityForce(red, 60, 60, 300, "城");
        sim.foundCityForce(blue, 200, 100, 60, "敌城");
        sim.setCityPolicy(home, policy);
        sim.setStance(red, blue, Stance.WAR);
        // 王国兵力汇总排在 AI 出兵之后，第一天的总数还是旧值，所以跑三天
        for (int i = 0; i < 3; i++) {
            sim.tick();
        }
        int sent = 0;
        for (Army army : sim.armies()) {
            if (army.homeCityId == home) {
                sent++;
            }
        }
        return sent;
    }

    // ------------------------------------------------------------ G145

    /** G145：默认档就是扩张，且扩张档的每个系数都是 1.0、驻军逐位等于改造前的单参版本。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g145")
    public static void city_policy_expand_keeps_baseline(GameTestHelper helper) {
        check(CityPolicy.DEFAULT == CityPolicy.EXPAND, "默认城策必须还是扩张");
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int polity = sim.foundPolity("测", 0xFFFF0000);
        int city = sim.foundCityForce(polity, 60, 60, 100, "新城");
        check(sim.city(city).policy == CityPolicy.EXPAND, "新建城默认挂扩张");

        check(SimRules.garrisonMultiplier(CityPolicy.EXPAND) == 1.0d, "扩张档驻军系数必须是 1.0");
        check(SimRules.foodConsumptionMultiplier(CityPolicy.EXPAND) == 1.0d, "扩张档粮耗系数必须是 1.0");
        check(SimRules.growthMultiplier(CityPolicy.EXPAND) == 1.0d, "扩张档人口系数必须是 1.0");
        check(SimRules.defenseMultiplier(CityPolicy.EXPAND) == 1.0d, "扩张档城防系数必须是 1.0");
        check(SimRules.expandCooldownDays(CityPolicy.EXPAND) == SimRules.EXPAND_COOLDOWN_DAYS,
                "扩张档分城冷却必须还是 EXPAND_COOLDOWN_DAYS");
        check(SimRules.allowsAutoExpand(CityPolicy.EXPAND) && SimRules.allowsAutoAttack(CityPolicy.EXPAND),
                "扩张档照常自动分城 / 自动出兵");

        // 老公式与扩张档逐位一致：70 条既有 GameTest 的数字一个都不该变
        for (int pop = 0; pop <= 500; pop++) {
            check(SimRules.garrisonForPopulation(pop, CityPolicy.EXPAND) == SimRules.garrisonForPopulation(pop),
                    "人口 " + pop + " 时扩张档驻军与旧公式不一致");
        }

        done(helper, "city_policy_expand_keeps_baseline");
    }

    // ------------------------------------------------------------ G146

    /** G146：改政策 → currentState → encode/decode → restoreState，政策原样；v2 老档每城补扩张。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g146")
    public static void city_policy_survives_save_load(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int polity = sim.foundPolity("测", 0xFFFF0000);
        int city = sim.foundCityForce(polity, 100, 100, 120, "甲城");
        sim.setCityPolicy(city, CityPolicy.MUSTER);

        com.yumo233.worldbox.sim.SimStateRecord state = sim.currentState();
        check(state.dataVersion == com.yumo233.worldbox.sim.SimStateRecord.DATA_VERSION,
                "存档版本应是 " + com.yumo233.worldbox.sim.SimStateRecord.DATA_VERSION + "，实际 " + state.dataVersion);
        check("muster".equals(state.cities.get(0).policyId()),
                "存出去的政策词应是 muster，实际 " + state.cities.get(0).policyId());

        SimControl revived = SimHost.detachedSandbox(SEED, SIZE);
        revived.restoreState(com.yumo233.worldbox.sim.SimStateRecord.decode(state.encode()));
        check(revived.city(city) != null && revived.city(city).policy == CityPolicy.MUSTER,
                "读回来政策必须原样（征兵）");
        check(revived.city(city).troops == 18, "读回来的驻军也该是征兵档的数（120 人 → 12 × 1.5），实际 "
                + revived.city(city).troops);

        // v2 老档：城块里没有政策字段，解出来一律 expand，且不报错
        SimControl oldSim = SimHost.detachedSandbox(SEED, SIZE);
        int oldPolity = oldSim.foundPolity("测", 0xFFFF0000);
        int oldCity = oldSim.foundCityForce(oldPolity, 100, 100, 120, "甲城");
        oldSim.setCityPolicy(oldCity, CityPolicy.DEFEND);
        com.yumo233.worldbox.sim.SimStateRecord v2 = oldSim.currentState();
        v2.dataVersion = 2; // 伪装成外交第一批的老档
        com.yumo233.worldbox.sim.SimStateRecord back =
                com.yumo233.worldbox.sim.SimStateRecord.decode(v2.encode());
        check(back.dataVersion == 2, "v2 存档必须还能读，实际版本 " + back.dataVersion);
        check("expand".equals(back.cities.get(0).policyId()), "v2 老档没有政策字段，一律补 expand，实际 "
                + back.cities.get(0).policyId());
        SimControl restored = SimHost.detachedSandbox(SEED, SIZE);
        restored.restoreState(back);
        check(restored.city(oldCity).policy == CityPolicy.EXPAND, "v2 老档灌回来每座城都是扩张");

        done(helper, "city_policy_survives_save_load");
    }

    // ------------------------------------------------------------ G147

    /** G147：指令改政策再读回来是新的；城号不存在 / 政策词不认识 / 权限不足各有各的回话。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g147")
    public static void city_policy_command_roundtrip(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int polity = sim.foundPolity("测", 0xFFFF0000);
        int city = sim.foundCityForce(polity, 100, 100, 100, "甲城");

        FakeSource op = fakeSource(server, sandbox, 4, false);
        String ok = run(server, op, "worldbox city policy " + city + " muster");
        check(ok.contains("城策改成 征兵"), "成功回话应写「城策改成 征兵」，实际：" + ok);
        check(ok.contains("#" + city), "成功回话应带城号 #" + city + "，实际：" + ok);
        check(sim.city(city).policy == CityPolicy.MUSTER, "指令之后城策应变成征兵");
        check(sim.city(city).troops == 15, "指令之后驻军应立即重算成 15，实际 " + sim.city(city).troops);

        String again = run(server, op, "worldbox city policy " + city + " expand");
        check(again.contains("城策改成 扩张"), "再改回扩张的回话不对：" + again);
        check(sim.city(city).policy == CityPolicy.EXPAND, "再改回扩张之后城策应是扩张");

        String missing = run(server, op, "worldbox city policy 999 expand");
        check(missing.contains("没有 999 号城"), "城号不存在应回「没有 999 号城」，实际：" + missing);

        String badWord = run(server, op, "worldbox city policy " + city + " xyz");
        check(badWord.contains("muster") && badWord.contains("expand") && badWord.contains("defend"),
                "政策词不认识时应列出三个合法值，实际：" + badWord);
        check(sim.city(city).policy == CityPolicy.EXPAND, "政策词错的时候城策不许变");

        // 权限不足：跟 god 指令同一套判据，回「只有裁判能动这个世界」，城策纹丝不动
        var low = server.createCommandSourceStack().withPermission(0).withSuppressedOutput();
        CityPolicyCommands.Outcome denied = CityPolicyCommands.apply(low, city, "muster");
        check(!denied.ok(), "非 op 改城策应当被拒");
        check(GodTools.DENY_MESSAGE.equals(denied.message()),
                "非 op 改城策应回「" + GodTools.DENY_MESSAGE + "」，实际 " + denied.message());
        check(sim.city(city).policy == CityPolicy.EXPAND, "非 op 被拒之后城策不许变");

        // 城列表带政策词（describe() 的尾巴）
        check(sim.city(city).describe().contains("策扩张"), "城列表那一行应带城策，实际：" + sim.city(city).describe());

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "city_policy_command_roundtrip");
    }

    // ------------------------------------------------------------ 工具

    private static void done(GameTestHelper helper, String name) {
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", name);
    }

    private static SimControl freshGame(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.startEmpty(server);
        SimControl sim = SimHost.control(server);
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
        SimHost.control(server);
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