package com.yumo233.worldbox.gametest;

import java.util.UUID;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.entity.ResidentDeaths;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.game.GameSavedData;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.DisasterKind;
import com.yumo233.worldbox.god.DisasterService;
import com.yumo233.worldbox.god.DisasterState;
import com.yumo233.worldbox.god.GodPermissions;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 上帝三灾（工单 B）：火 / 瘟疫 / 地震各两条，外加一条规则卡权限。
 *
 * <p>每个用例独占 batch：{@code GameService} 的阶段、{@code DisasterState}、沙盘高度图都是全局的，
 * 两条并发会互相拧走（跟 {@code AdvisorActionGameTest} 同一个理由）。</p>
 *
 * <p>不靠真实时间：火的扩散与烧尽直接循环调 {@link DisasterService#tick(MinecraftServer)}，
 * 瘟疫的逐日结算用 {@link SimHost#advance(MinecraftServer, int)} 推模拟日。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class GodDisasterGameTest {

    /** 选点扫描步长：跟 M5GameTest 一个口味，8 格一采样。 */
    private static final int SPOT_STEP = 8;

    // ---------------------------------------------------------------- 火

    /** G498：火点得着、烧掉木料会重发高度图、烧完自己归零。 */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "g498")
    public static void godFireIgnitesAndBurnsOut(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SandboxSim sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int[] spot = flatSpot(sandbox, map, SandboxParams.get(), 5);
        int top = topBlock(sandbox, map, spot[0], spot[1]);
        int planks = layPlanks(sandbox, map, spot[0], spot[1], 4, top);
        GameTestSupport.logLine("火-铺料", "圆心 " + spot[0] + "," + spot[1] + " 地表 " + top + "，木料 " + planks + " 块");
        GameTestSupport.check(planks >= 8, "圆里铺得下木料太少，测不出燃烧：" + planks);

        long seqBefore = SculptService.resendSeq(server);
        DisasterService.Result started = DisasterService.start(server, DisasterKind.FIRE, spot[0], spot[1], 4, 1);
        GameTestSupport.logLine("火-点火", started.message());
        GameTestSupport.check(started.ok(), "火该点着，回了：" + started.message());
        int cells = DisasterService.fireCells(server);
        GameTestSupport.check(cells > 0, "火格应为正，实际：" + cells);
        GameTestSupport.check(SculptService.resendSeq(server) > seqBefore,
                "点着木料后地表矮了一格，应当重发高度图，seq 还是 " + SculptService.resendSeq(server));

        int ticks = 0;
        while (DisasterService.fireCells(server) > 0 && ticks < 800) {
            DisasterService.tick(server);
            ticks++;
        }
        GameTestSupport.logLine("火-烧尽", "烧了 " + ticks + " tick，剩 " + DisasterService.fireCells(server) + " 格");
        GameTestSupport.check(DisasterService.fireCells(server) == 0, "火烧完应归零，实际还剩 " + DisasterService.fireCells(server) + " 格");
        BlockState burned = sandbox.getBlockState(new BlockPos(spot[0], top + 1, spot[1]));
        GameTestSupport.check(burned.isAir(), "烧完的木料位置应是空气，实际：" + burned);
        GameTestSupport.check(SculptService.resendSeq(server) > seqBefore, "烧尽也要重发高度图");
        GameTestSupport.check(SandboxHeightmapSender.map(sandbox).topSolidAt(spot[0], spot[1]) <= top,
                "烧完之后高度图应回到地表，实际：" + SandboxHeightmapSender.map(sandbox).topSolidAt(spot[0], spot[1]));

        cleanup(server);
        helper.succeed();
    }

    /** G499：火格集合存盘读回不丢；烧过的地不会再自己复燃。 */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "g499")
    public static void godFirePersistsAndStaysOut(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SandboxSim sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int[] spot = flatSpot(sandbox, map, SandboxParams.get(), 5);
        int top = topBlock(sandbox, map, spot[0], spot[1]);
        layPlanks(sandbox, map, spot[0], spot[1], 3, top);

        DisasterService.Result started = DisasterService.start(server, DisasterKind.FIRE, spot[0], spot[1], 3, 1);
        GameTestSupport.check(started.ok(), "火该点着，回了：" + started.message());
        int burning = DisasterService.fireCells(server);

        CompoundTag tag = GameSavedData.get(server).save(new CompoundTag(), server.registryAccess());
        GameSavedData reloaded = GameSavedData.load(tag, server.registryAccess());
        GameTestSupport.logLine("火-存盘", "存档前 " + burning + " 格，读回 " + reloaded.disasters().fireCells().size() + " 格");
        GameTestSupport.check(reloaded.disasters().fireCells().size() == burning,
                "火格应原样读回：" + burning + " → " + reloaded.disasters().fireCells().size());

        int ticks = 0;
        while (DisasterService.fireCells(server) > 0 && ticks < 800) {
            DisasterService.tick(server);
            ticks++;
        }
        GameTestSupport.check(DisasterService.fireCells(server) == 0, "第一次该烧完，实际还剩 " + DisasterService.fireCells(server));
        for (int i = 0; i < 200; i++) {
            DisasterService.tick(server);
        }
        GameTestSupport.logLine("火-不复燃", "烧完再跑 200 tick，火格 " + DisasterService.fireCells(server));
        GameTestSupport.check(DisasterService.fireCells(server) == 0,
                "烧过的地不该复燃，200 tick 后又着了 " + DisasterService.fireCells(server) + " 格");

        cleanup(server);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 瘟疫

    /** G500：城里播得下去，感染名单进存档。 */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "g500")
    public static void godPlagueSeedsCity(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SandboxSim sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);
        int[] spot = flatSpot(sandbox, SandboxHeightmapSender.map(sandbox), SandboxParams.get(), 4);
        int polity = sim.foundPolity("疫国", 0xFF44AA44);
        int cityId = sim.foundCityForce(polity, spot[0], spot[1], 120, "疫城");
        City city = sim.city(cityId);

        DisasterService.Result started = DisasterService.start(server, DisasterKind.PLAGUE, spot[0], spot[1], 64, 1);
        GameTestSupport.logLine("瘟疫-播种", started.message());
        GameTestSupport.check(started.ok(), "瘟疫该播下去，回了：" + started.message());
        int infected = DisasterService.infected(server);
        GameTestSupport.check(infected > 0, "感染名单应为正，实际：" + infected);
        GameTestSupport.check(infected <= Math.max(1, city.population / 8) * 4,
                "首播不该超过每城人口的配额，实际 " + infected + " / 人口 " + city.population);

        CompoundTag tag = GameSavedData.get(server).save(new CompoundTag(), server.registryAccess());
        GameSavedData reloaded = GameSavedData.load(tag, server.registryAccess());
        GameTestSupport.logLine("瘟疫-存盘", "存档前 " + infected + " 人，读回 " + reloaded.disasters().infected().size() + " 人");
        GameTestSupport.check(reloaded.disasters().infected().size() == infected,
                "感染名单应原样读回：" + infected + " → " + reloaded.disasters().infected().size());

        cleanup(server);
        helper.succeed();
    }

    /** G501：一天只结算一次；病程走满后见分晓，死了走既有死亡入口。 */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "g501")
    public static void godPlagueRunsItsCourse(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SandboxSim sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);
        int[] spot = flatSpot(sandbox, SandboxHeightmapSender.map(sandbox), SandboxParams.get(), 4);
        int polity = sim.foundPolity("疫国", 0xFF44AA44);
        int cityId = sim.foundCityForce(polity, spot[0], spot[1], 2, "小疫城");

        DisasterService.Result started = DisasterService.start(server, DisasterKind.PLAGUE, spot[0], spot[1], 64, 1);
        GameTestSupport.check(started.ok(), "瘟疫该播下去，回了：" + started.message());
        DisasterState state = GameSavedData.get(server).disasters();
        if (state.infected().isEmpty()) {
            throw new AssertionError("试点没感染上人，测不了病程");
        }
        int patient = state.infected().keySet().iterator().next();

        DisasterService.tick(server);
        int afterFirst = DisasterService.infected(server);
        long today = sim.day();
        DisasterService.tick(server);
        GameTestSupport.logLine("瘟疫-同日", "day=" + today + " plagueDay=" + state.plagueDay()
                + " 第一次后 " + afterFirst + " 人，同日再 tick 后 " + DisasterService.infected(server) + " 人");
        GameTestSupport.check(state.plagueDay() == today, "plagueDay 应跟到模拟日 " + today + "，实际 " + state.plagueDay());
        GameTestSupport.check(DisasterService.infected(server) == afterFirst, "同一天不该再结算一次");

        for (int day = 0; day < 5; day++) {
            SimHost.advance(server, 1);
            DisasterService.tick(server);
            if (state.infected().isEmpty()) {
                break; // 病人已见分晓（死 / 康复），plagueDay 从这天起不再跟着日数走
            }
            GameTestSupport.check(state.plagueDay() == sim.day(),
                    "plagueDay 应走到 " + sim.day() + "，实际 " + state.plagueDay());
        }
        boolean stillSick = state.infected().containsKey(patient);
        boolean gone = sim.resident(patient) == null;
        GameTestSupport.logLine("瘟疫-病程", "病人 " + patient + " 还在病=" + stillSick + " 已从名册消失=" + gone
                + " 死亡记录 " + ResidentDeaths.get(server).size() + " 条");
        GameTestSupport.check(!stillSick, "病程超过 " + (DisasterService.INCUBATING_DAYS + DisasterService.SICK_DAYS)
                + " 天该见分晓，病人 " + patient + " 还在名单里");
        if (gone) {
            GameTestSupport.check(ResidentDeaths.get(server).size() > 0,
                    "死了应当走既有死亡记录入口，实际一条都没记");
        }
        GameTestSupport.check(sim.city(cityId) != null, "城不该被瘟疫整座抹掉");

        cleanup(server);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 地震

    /** G502：开阔地地震，中心列按强度抬起来，跑完队列清零并重发高度图。 */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "g502")
    public static void godQuakeLiftsTerrain(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SandboxSim sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int[] spot = flatSpot(sandbox, map, SandboxParams.get(), 8);
        int top = topBlock(sandbox, map, spot[0], spot[1]);
        long seqBefore = SculptService.resendSeq(server);

        DisasterService.Result started = DisasterService.start(server, DisasterKind.QUAKE, spot[0], spot[1], 8, 3);
        GameTestSupport.logLine("地震-放", started.message());
        GameTestSupport.check(started.ok(), "地震该震得动，回了：" + started.message());
        for (int i = 0; i < 200 && DisasterService.quakePending(server) > 0; i++) {
            DisasterService.tick(server);
        }
        GameTestSupport.check(DisasterService.quakePending(server) == 0, "队列该排空，实际还剩 " + DisasterService.quakePending(server));
        int after = topBlock(sandbox, map, spot[0], spot[1]);
        int expected = top + (int) Math.round(3 * 1.4d);
        GameTestSupport.logLine("地震-高度", "中心 " + top + " → " + after + "（期望 " + expected + "），seq " + seqBefore + " → " + SculptService.resendSeq(server));
        GameTestSupport.check(after == expected, "中心列应抬到 " + expected + "，实际 " + after);
        GameTestSupport.check(SculptService.resendSeq(server) > seqBefore, "震完应重发高度图");

        cleanup(server);
        helper.succeed();
    }

    /** G503：城里也震得动（地震允许城内地形变动，不受捏地形的城列保护）。 */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "g503")
    public static void godQuakeWorksInsideCity(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SandboxSim sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int[] spot = flatSpot(sandbox, map, SandboxParams.get(), 8);
        int top = topBlock(sandbox, map, spot[0], spot[1]);
        int polity = sim.foundPolity("震国", 0xFFAA4444);
        int cityId = sim.foundCityForce(polity, spot[0], spot[1], 60, "震城");

        DisasterService.Result started = DisasterService.start(server, DisasterKind.QUAKE, spot[0], spot[1], 8, 4);
        GameTestSupport.logLine("地震-城内", started.message());
        GameTestSupport.check(started.ok(), "地震该在城里也震得动，回了：" + started.message());
        for (int i = 0; i < 200 && DisasterService.quakePending(server) > 0; i++) {
            DisasterService.tick(server);
        }
        int after = topBlock(sandbox, map, spot[0], spot[1]);
        int expected = top + (int) Math.round(4 * 1.4d);
        GameTestSupport.logLine("地震-城内高度", "城 " + cityId + " 中心 " + top + " → " + after + "（期望 " + expected + "）");
        GameTestSupport.check(after == expected, "城内中心列也该抬到 " + expected + "，实际 " + after);
        GameTestSupport.check(sim.city(cityId) != null, "震一下不该把城震没了");

        cleanup(server);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 规则卡权限

    /** G504：开卡只有本局房主能用；关卡维持 op≥2；命令树与判定同口径。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g504")
    public static void godCardGatesTheHostOnly(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        GameService.resetForTesting(server);
        SandboxSim sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        ServerPlayer host = detachedPlayer(server, sandbox, "god-host");
        ServerPlayer guest = detachedPlayer(server, sandbox, "god-guest");

        GameService.setRule(server, "godToolsEnabled", "true");
        GameService.state(server).setHostUuid(host.getUUID().toString());
        GameTestSupport.check(GodPermissions.allowed(server, host), "开了卡，本局房主应当能用上帝工具");
        GameTestSupport.check(!GodPermissions.allowed(server, guest), "开了卡，非房主没 op 不该能用上帝工具");

        // 命令树同口径：房主没 op 也解析得到 disaster。
        String spot = disasterSpot(server, sandbox);
        int x = Integer.parseInt(spot.split(" ")[0]);
        int z = Integer.parseInt(spot.split(" ")[1]);
        DisasterService.reset(server);
        server.getCommands().performPrefixedCommand(host.createCommandSourceStack().withSuppressedOutput(),
                "worldbox disaster at " + x + " " + z + " fire 3 1");
        GameTestSupport.logLine("权限-房主放火", "火格 " + DisasterService.fireCells(server));
        GameTestSupport.check(DisasterService.fireCells(server) > 0, "开了卡，房主该放得起火（没 op 也算）");

        DisasterService.reset(server);
        server.getCommands().performPrefixedCommand(guest.createCommandSourceStack().withSuppressedOutput(),
                "worldbox disaster at " + x + " " + z + " fire 3 1");
        GameTestSupport.logLine("权限-路人放火", "火格 " + DisasterService.fireCells(server));
        GameTestSupport.check(DisasterService.fireCells(server) == 0, "开了卡，非房主不该放得起火");

        // 关卡：房主没 op 也不该能用，给了 op 才行（维持老口径）。
        GameService.setRule(server, "godToolsEnabled", "false");
        GameTestSupport.check(!GodPermissions.allowed(server, host), "关了卡，没 op 的房主也不该能用（维持 op≥2）");
        server.getPlayerList().op(host.getGameProfile());
        GameTestSupport.check(GodPermissions.allowed(server, host), "关了卡，op 该能用");
        DisasterService.reset(server);
        server.getCommands().performPrefixedCommand(host.createCommandSourceStack().withSuppressedOutput(),
                "worldbox disaster at " + x + " " + z + " fire 3 1");
        GameTestSupport.check(DisasterService.fireCells(server) > 0, "关了卡，op 该放得起火");
        server.getPlayerList().deop(host.getGameProfile());

        GameSavedData.get(server).markDisastersDirty();
        cleanup(server);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 脚手架

    private static void prepare(MinecraftServer server) {
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SculptService.reset(server);
        DisasterService.reset(server);
    }

    private static void cleanup(MinecraftServer server) {
        DisasterService.reset(server);
        CityBuilder.clearAll(server);
        CityBuilder.forceActive(server, false);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            throw new AssertionError("沙盘维度没注册出来");
        }
        return sandbox;
    }

    /** 挑一片「圆里高度全一样、且离上下夹紧边界都够远」的空地：地震 / 火都靠它才可复现。 */
    private static int[] flatSpot(ServerLevel sandbox, SandboxHeightmap map, SandboxParams params, int radius) {
        int size = params.size();
        int minTop = GodTools.minSurfaceY();
        int maxTop = GodTools.maxSurfaceY();
        int margin = radius + 4;
        for (int z = margin; z < size - margin; z += SPOT_STEP) {
            for (int x = margin; x < size - margin; x += SPOT_STEP) {
                if (flatEnough(sandbox, map, x, z, radius, minTop, maxTop)) {
                    return new int[] {x, z};
                }
            }
        }
        throw new AssertionError("整张 " + size + "×" + size + " 棋盘上找不到一块半径 " + radius + " 的平地（火 / 地震测不了）");
    }

    private static boolean flatEnough(ServerLevel sandbox, SandboxHeightmap map, int cx, int cz, int radius, int minTop, int maxTop) {
        int base = map.topSolidAt(cx, cz);
        if (base < minTop + 8 || base > maxTop - 12) {
            return false;
        }
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                if (map.topSolidAt(cx + dx, cz + dz) != base) {
                    return false;
                }
                BlockPos pos = new BlockPos(cx + dx, base, cz + dz);
                BlockState state = sandbox.getBlockState(pos);
                if (!state.isSolid() || state.liquid()) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 圆内地表上方铺一层木料，返回铺了几块（火要靠可燃方块才走得到「烧尽改地形」那条路）。 */
    private static int layPlanks(ServerLevel sandbox, SandboxHeightmap map, int cx, int cz, int radius, int top) {
        int laid = 0;
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                BlockPos pos = new BlockPos(cx + dx, top + 1, cz + dz);
                if (sandbox.getBlockState(pos).isAir()) {
                    sandbox.setBlock(pos, Blocks.OAK_PLANKS.defaultBlockState(), 2);
                    laid++;
                }
            }
        }
        return laid;
    }

    /** 从高度图上界往下扫真实方块，取最高的实心方块（跟 DisasterService / M5GameTest 一个口径）。 */
    private static int topBlock(ServerLevel sandbox, SandboxHeightmap map, int x, int z) {
        int probe = map.topSolidAt(x, z);
        int from = Math.min(sandbox.getMaxBuildHeight() - 1, probe + 24);
        int to = Math.max(sandbox.getMinBuildHeight(), probe - 16);
        for (int y = from; y >= to; y--) {
            if (sandbox.getBlockState(new BlockPos(x, y, z)).isSolid()) {
                return y;
            }
        }
        return probe;
    }

    /** 权限用例里放火用的落点（"x z" 文本，commands 用）。 */
    private static String disasterSpot(MinecraftServer server, ServerLevel sandbox) {
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int[] spot = flatSpot(sandbox, map, SandboxParams.get(), 4);
        return spot[0] + " " + spot[1];
    }

    /** 脱离玩家列表的真 ServerPlayer：只挂内存连接，不走 placeNewPlayer（会触发 yumoai 推 payload）。 */
    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }
}