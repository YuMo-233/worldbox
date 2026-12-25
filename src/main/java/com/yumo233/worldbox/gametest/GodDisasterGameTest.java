package com.yumo233.worldbox.gametest;

import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;

import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.host.HostGate;
import com.yumo233.worldbox.entity.ResidentDeaths;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.game.GameSavedData;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.DisasterKind;
import com.yumo233.worldbox.god.DisasterService;
import com.yumo233.worldbox.god.DisasterState;
import com.yumo233.worldbox.god.GodActionKind;
import com.yumo233.worldbox.god.GodActionService;
import com.yumo233.worldbox.god.GodBrush;
import com.yumo233.worldbox.god.GodPermissions;
import com.yumo233.worldbox.god.GodRecents;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.god.SculptPlan;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 上帝三灾（工单 B）：火 / 瘟疫 / 地震各两条，外加一条规则卡权限。
 *
 * <p>每个用例独占 batch：{@code GameService} 的阶段、{@code DisasterState}、沙盘高度图都是全局的，
 * 两条并发会互相拧走（跟 {@code AdvisorActionGameTest} 同一个理由）。</p>
 *
 * <p>不靠真实时间：火的扩散与烧尽直接循环调 {@link DisasterService#tick(MinecraftServer)}，
 * 瘟疫的逐日结算用 {@link SimHost#advance(MinecraftServer, int)} 推模拟日。</p>
 *
 * <p><b>落点一律用 {@link #flatPad} 现造</b>：512 / 1024 的沙盘地形是一片起伏海岸，现成找不到
 * 一块半径 8 的平地；地震的中心列读数依赖「这块地原本是平的」，所以只能自己铺。
 * 铺出来的方块在 {@link #cleanup} 里按世界种子拆层重建，别让后面的用例看到一张陌生地图
 * （同 {@code GameFramework2GameTest} 那条「本用例换过地形」的收尾）。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class GodDisasterGameTest {

    /** 选点扫描步长：跟 M5GameTest 一个口味，8 格一采样。 */
    private static final int SPOT_STEP = 8;

    /** 铺平地的落点最多试几个：找不到就报错，不在一条 tick 里扫完整张沙拉。 */
    private static final int MAX_PAD_ATTEMPTS = 64;

    /** 排空地形队列的轮数上限：每轮吃一点时间预算，轮数够下一块半径 10 的圆就能排空。 */
    private static final int PAD_DRAIN_ROUNDS = 8192;


    // ---------------------------------------------------------------- 火

    /** G498：火点得着、烧掉木料会重发高度图、烧完自己归零。 */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "g498")
    public static void godFireIgnitesAndBurnsOut(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        // 前置：沙盘从刚生成的状态起算。上一条用例留在板子上的平地，会让这里的
        // 「造平地」找不到干净的地形（SculptService.reset 只清覆盖表，不动真方块）。
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 5);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int top = topBlock(sandbox, map, spot[0], spot[1]);
        int planks = layPlanks(sandbox, spot[0], spot[1], 4, top);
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
        // 前置：同上，先把沙盘恢复成刚生成的样子。
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 5);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int top = topBlock(sandbox, map, spot[0], spot[1]);
        layPlanks(sandbox, spot[0], spot[1], 3, top);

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
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);
        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 4);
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
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);
        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 4);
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
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 8);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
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
        // 建造器关掉：它每 tick 会按新地形往城里补墙，中心列的高度就会被建筑块抢走，
        // 「中心抬几格」这个读数就不再是地形本身的事了。
        CityBuilder.forceActive(server, false);
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 8);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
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

    /**
     * G504：开卡只有本局房主能用；关卡维持 op≥2；命令树与判定同口径。
     *
     * <p>房主是<b>没 op 的真玩家</b>，所以两条路都要走他自己的命令源：
     * {@link GodPermissions} 的房主判定读 {@code GameState.hostUuid}，不看 op。
     * 打不出火来时要能分清是「判定没过」还是「落点没料」，所以判定值、服务层回执、
     * 指令后的火格三样各记一行。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g504")
    public static void godCardGatesTheHostOnly(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        GameService.resetForTesting(server);
        SimControl sim = SimHost.startEmpty(server);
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

        // 平地上先铺一层木料：火要靠可燃方块才点得着，落点不给料就分不清
        // 是「没权限」还是「没料」。
        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 6);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int top = topBlock(sandbox, map, spot[0], spot[1]);
        int planks = layPlanks(sandbox, spot[0], spot[1], 3, top);
        GameTestSupport.logLine("权限-铺料", "圆心 " + spot[0] + "," + spot[1] + " 地表 " + top + "，木料 " + planks + " 块");
        GameTestSupport.check(planks >= 8, "圆里铺得下木料太少，测不出放火：" + planks);

        CommandSourceStack hostSource = host.createCommandSourceStack().withSuppressedOutput();
        GameTestSupport.logLine("权限-来源判定", "allowed=" + GodPermissions.allowed(hostSource)
                + " 房主=" + GodPermissions.isHost(server, host)
                + " op=" + host.hasPermissions(HostGate.OP_LEVEL)
                + " 卡=" + GodPermissions.cardOn(server)
                + " server=" + (hostSource.getServer() != null)
                + " player=" + (hostSource.getPlayer() != null));

        // ① 服务层：房主（没 op）调服务端入口，该放得起火。
        DisasterService.Result direct = DisasterService.start(hostSource, DisasterKind.FIRE, spot[0], spot[1], 3, 1);
        GameTestSupport.logLine("权限-房主放火（服务层）", direct.message());
        GameTestSupport.check(direct.ok(), "开了卡，房主（没 op）该放得起火，服务层回了：" + direct.message());
        GameTestSupport.check(DisasterService.fireCells(server) > 0, "房主服务层放火后火格应为正");
        DisasterService.reset(server);

        // ② 命令树同口径：同一个房主、同一条指令。
        String command = "worldbox disaster at " + spot[0] + " " + spot[1] + " fire 3 1";
        server.getCommands().performPrefixedCommand(hostSource, command);
        GameTestSupport.logLine("权限-房主放火（指令）", "火格 " + DisasterService.fireCells(server)
                + " · " + DisasterService.status(server));
        GameTestSupport.check(DisasterService.fireCells(server) > 0, "开了卡，房主该放得起火（没 op 也算）");

        DisasterService.reset(server);
        server.getCommands().performPrefixedCommand(guest.createCommandSourceStack().withSuppressedOutput(), command);
        GameTestSupport.logLine("权限-路人放火", "火格 " + DisasterService.fireCells(server));
        GameTestSupport.check(DisasterService.fireCells(server) == 0, "开了卡，非房主不该放得起火");

        // 关卡：房主没 op 也不该能用，给了 op 才行（维持老口径）。
        GameService.setRule(server, "godToolsEnabled", "false");
        GameTestSupport.check(!GodPermissions.allowed(server, host), "关了卡，没 op 的房主也不该能用（维持 op≥2）");
        grantOp(server, host);
        GameTestSupport.logLine("权限-给 op", "op=" + host.hasPermissions(HostGate.OP_LEVEL)
                + " allowed=" + GodPermissions.allowed(server, host));
        GameTestSupport.check(GodPermissions.allowed(server, host), "关了卡，op 该能用");
        DisasterService.reset(server);
        server.getCommands().performPrefixedCommand(host.createCommandSourceStack().withSuppressedOutput(), command);
        GameTestSupport.logLine("权限-关卡的 op 放火", "火格 " + DisasterService.fireCells(server));
        GameTestSupport.check(DisasterService.fireCells(server) > 0, "关了卡，op 该放得起火");
        revokeOp(server, host);

        GameSavedData.get(server).markDisastersDirty();
        cleanup(server);
        helper.succeed();
    }

    /**
     * 工单 314：非房主敲上帝指令，先得**解析得到指令**，再被挡成一句人话。
     *
     * <p>旧写法在解析层挂门槛，够不着门槛的玩家（含没 op 的路人）只看到 Brigadier 的
     * 「未知命令」，玩家以为命令名打错了。这里对路人玩家验证三点：解析层不挡、
     * 服务层回执是「只有房主能动这个世界」、玩家可读的 {@code help} 与调试前缀仍能解析。</p>
     *
     * <p>只追加本用例，不改 {@link #godCardGatesTheHostOnly} 的判据。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g510")
    public static void godSubtreeParsesForGuestAndRefusesWithHostOnlyMessage(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        GameService.resetForTesting(server);
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        ServerPlayer host = detachedPlayer(server, sandbox, "parse-host");
        ServerPlayer guest = detachedPlayer(server, sandbox, "parse-guest");
        GameService.setRule(server, "godToolsEnabled", "true");
        GameService.state(server).setHostUuid(host.getUUID().toString());
        GameTestSupport.check(GodPermissions.allowed(server, host), "开了卡，房主应当能用上帝工具");
        GameTestSupport.check(!GodPermissions.allowed(server, guest), "开了卡，路人没 op 不该能用上帝工具");

        CommandSourceStack guestSource = guest.createCommandSourceStack().withSuppressedOutput();
        CommandDispatcher<CommandSourceStack> dispatcher = server.getCommands().getDispatcher();

        // ① 解析层：上帝那一支与 help 对路人玩家不设门槛，必须解析得到（不是「未知命令」）。
        // 这里只 parse 不 execute，parse 本身没有副作用，不会真去动世界或改渲染开关。
        assertParses(dispatcher, guestSource, "worldbox disaster at 6 6 fire 3 1");
        assertParses(dispatcher, guestSource, "worldbox god on");
        assertParses(dispatcher, guestSource, "worldbox sculpt lower 3 1");
        assertParses(dispatcher, guestSource, "worldbox help");
        // debug 前缀本身人人可见（客户端要往里补挂 debug skin），门槛只沉在 pixel / sprite 上，
        // 没 op 的路人连解析都解析不到（节点被 canUse 跳过，玩家看到「未知命令」），
        // 够得着门槛的人照旧解析得到 —— 跟收进 debug 之前的 /worldbox pixel 一个口径。
        GameTestSupport.check(!parses(dispatcher, guestSource, "worldbox debug pixel on"),
                "没 op 的路人不该解析得到 debug pixel —— 门槛还在");
        GameTestSupport.check(!parses(dispatcher, guestSource, "worldbox debug sprite minpx 2.0"),
                "没 op 的路人不该解析得到 debug sprite —— 门槛还在");
        // 必须新建 source：createCommandSourceStack() 会把权限快照进去，上面那个 guestSource
        // 是在给 op 之前建的，拿它断言等于还在按路人算。
        CommandSourceStack knobSource =
                guest.createCommandSourceStack().withPermission(2).withSuppressedOutput();
        assertParses(dispatcher, knobSource, "worldbox debug pixel on");
        assertParses(dispatcher, knobSource, "worldbox debug sprite minpx 2.0");

        // ② 执行层：同一路人玩家，服务层回执必须是「只有房主能动这个世界」（指令 executor 回的同一句）。
        DisasterService.Result refused =
                DisasterService.start(guestSource, DisasterKind.FIRE, 6, 6, 3, 1);
        GameTestSupport.logLine("权限-路人回执", refused.message()
                + " · 期望 " + GodTools.HOST_ONLY_MESSAGE);
        GameTestSupport.check(!refused.ok(), "开了卡，路人不该放得起火");
        GameTestSupport.check(GodTools.HOST_ONLY_MESSAGE.equals(refused.message()),
                "路人的回执该是「只有房主能动这个世界」，实际是：" + refused.message());
        GameTestSupport.check(DisasterService.fireCells(server) == 0, "路人被拒后不该起火");

        cleanup(server);
        helper.succeed();
    }

    /**
     * 断言一条指令**能被解析**：整串消费干净，没停在半路。
     *
     * <p>Brigadier 的约定是「解析永不失败」：{@code parse} 不抛异常，失败只体现在 reader
     * 没读完与 {@code getExceptions()} 里。够不着门槛的节点会被 {@code canUse} 直接跳过，
     * 表现就是玩家看到「未知命令」——正是要抓住的假失败。</p>
     */
    private static void assertParses(CommandDispatcher<CommandSourceStack> dispatcher,
                                    CommandSourceStack source, String command) {
        ParseResults<CommandSourceStack> parsed = dispatcher.parse(command, source);
        GameTestSupport.check(!parsed.getReader().canRead(),
                "指令「" + command + "」没解析出来，玩家只会看到「未知命令」；Brigadier 的解释："
                        + parsed.getExceptions());
        GameTestSupport.logLine("权限-解析",
                "「" + command + "」解析通过，玩家看到的是真命令而不是「未知命令」");
    }

    // ---------------------------------------------------------------- 脚手架

    private static void prepare(MinecraftServer server) {
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SculptService.reset(server);
        DisasterService.reset(server);
    }

    /**
     * 收尾：三灾状态清干净、城块拆掉、沙盘按世界种子拆层重建、自动开局恢复回来。
     *
     * <p>后三步是硬要求：这些用例 {@code GameService.resetForTesting} + {@code SimHost.startEmpty}
     * 之后不还原的话，同服后面按自动开局取世界的用例（{@code speed_and_jump_commands_work}）
     * 会看着一个空局跑红；造过平地的用例不重建的话，捏地形的按列覆盖还挂在
     * {@code SculptService} 上、真实方块却已经在板子里，后面的地形判据跟着假红。</p>
     */
    private static void cleanup(MinecraftServer server) {
        DisasterService.reset(server);
        CityBuilder.clearAll(server);
        CityBuilder.forceActive(server, false);
        SculptService.reset(server);
        SandboxLevels.rebuild(server, SandboxLevels.builtSeed(server));
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            throw new AssertionError("沙盘维度没注册出来");
        }
        return sandbox;
    }

    /**
     * 现造一块半径 {@code radius} 的平地：挑一片干的实地，用核心里那条 {@code sculpt flatten}
     * 把中心列的高度铺满一圈，再复核。
     *
     * <p>512 / 1024 的沙盘是起伏海岸，找不到现成的半径 8 平地；地震的中心列读数又依赖
     * 「这块地原本是平的」，所以只能自己铺。走 {@link SculptService} 就是走产品那条路。</p>
     *
     * <p><b>每个落点都必须把队列排空再复核</b>：早先是「提交一个点、只 flush 一轮、读高度图
     * 判定、不成就换下一个点」，排队没排空的列会一直留在队列里，扫得越久积得越多，server
     * 线程最终在一条 tick 里卡住（实测 180 秒被 tick 看门狗强杀）。现在每次只捏一个落点、
     * 排空队列、重新读一次高度图再判定，不成就换下一个，队列不会再跨落点累积。</p>
     */
    private static int[] flatPad(ServerLevel sandbox, SandboxHeightmap map, int radius) {
        int size = SandboxParams.get().size();
        int minTop = GodTools.minSurfaceY();
        int maxTop = GodTools.maxSurfaceY();
        int margin = radius + 4;
        MinecraftServer server = sandbox.getServer();
        int attempts = 0;
        for (int z = margin; z < size - margin; z += SPOT_STEP) {
            for (int x = margin; x < size - margin; x += SPOT_STEP) {
                if (attempts++ >= MAX_PAD_ATTEMPTS) {
                    break;
                }
                int base = map.topSolidAt(x, z);
                if (base < minTop + 12 || base > maxTop - 12) {
                    continue;
                }
                if (!solidDry(sandbox, x, z, base)) {
                    continue;
                }
                SculptService.Submission submission = SculptService.submit(server.createCommandSourceStack(),
                        x, z, radius + 2, SculptPlan.Mode.FLATTEN, 0);
                if (!submission.ok()) {
                    continue;
                }
                // 排空再复核：读高度图是异步重发的，没排空就判会读到铺之前的那一版。
                for (int i = 0; i < PAD_DRAIN_ROUNDS && SculptService.pending(server) > 0; i++) {
                    SculptService.flush(server, 1);
                }
                if (SculptService.pending(server) > 0) {
                    throw new AssertionError("平地没铺完，还剩 " + SculptService.pending(server) + " 列");
                }
                // 排空后用入参那份高度图判定：flatten 的目标高度取自这份图，复核也读这份图，两边才对得上。
                if (flatEnough(sandbox, map, x, z, radius, minTop, maxTop)) {
                    return new int[] {x, z};
                }
            }
        }
        throw new AssertionError("造不出半径 " + radius + " 的平地，size=" + size);
    }

    /**
     * 按高度图复核正中那块圆盘：地面同高、干、头顶没挡、头顶整列没有实心方块。
     *
     * <p>口径与判定标准保持原样（还是高度图那一套），只把「读高度图」的时机挪到队列排空之后 ——
     * 高度图是异步重发的，队列没排空就读会读到铺之前的那一版，好落点会被判成不行。</p>
     */
    private static boolean flatEnough(ServerLevel sandbox, SandboxHeightmap map, int cx, int cz,
                                      int radius, int minTop, int maxTop) {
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
                if (!sandbox.getBlockState(pos.above()).isAir()) {
                    return false;
                }
                for (int y = base + 1; y < sandbox.getMaxBuildHeight(); y++) {
                    if (sandbox.getBlockState(new BlockPos(cx + dx, y, cz + dz)).isSolid()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean solidDry(ServerLevel sandbox, int x, int z, int base) {
        BlockState state = sandbox.getBlockState(new BlockPos(x, base, z));
        return state.isSolid() && !state.liquid() && sandbox.getBlockState(new BlockPos(x, base + 1, z)).isAir();
    }

    /** 圆内地表上方铺一层木料，返回铺了几块（火要靠可燃方块才走得到「烧尽改地形」那条路）。 */
    private static int layPlanks(ServerLevel sandbox, int cx, int cz, int radius, int top) {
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

    /**
     * 把这名玩家提成 op（等级 4）。
     *
     * <p>不能只用 {@code PlayerList.op(profile)}：它对外发的是
     * {@code server.getOperatorUserPermissionLevel()}，而 {@code GameTestServer} 把它写死成
     * <b>0</b>（真服是 4），于是 {@code op()} 之后 {@code getProfilePermissions} 还是 0，
     * {@code hasPermissions(2)} 仍然假 —— 那样就测不到「关卡维持 op≥2」这条老口径。
     * 这里直接把 4 级写进 ops 表，等价于真实服务器上提 op 的效果。</p>
     */
    /** 这条指令能不能被这个 source 解析干净（只 parse，不执行，没有副作用）。 */
    private static boolean parses(CommandDispatcher<CommandSourceStack> dispatcher,
                                  CommandSourceStack source, String command) {
        return !dispatcher.parse(command, source).getReader().canRead();
    }

    private static void grantOp(MinecraftServer server, ServerPlayer player) {
        server.getPlayerList().getOps().add(new ServerOpListEntry(player.getGameProfile(), 4, false));
    }

    /** 收回 {@link #grantOp}。直接用 ops 表，不走 {@code deop()}（那条会先过 NeoForge 的权限事件）。 */
    private static void revokeOp(MinecraftServer server, ServerPlayer player) {
        server.getPlayerList().getOps().remove(player.getGameProfile());
    }

    /** 脱离玩家列表的真 ServerPlayer：只挂内存连接，不走 placeNewPlayer（会触发 yumoai 推 payload）。 */
    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }

    // ================================================================ 上帝面板（Item 200 第三块，batch g509） ================================================================

    /**
     * <b>G509</b>：上帝面板按钮的服务端入口（{@link GodActionService#apply}）跟三灾同一条路，
     * 权限挡在面板门口（非房主点了什么都不发生），落点 / 参数都由服务端定。
     *
     * <p>为什么要单独测这个入口：面板点一下之后客户端只发一个「按了哪个」，服务端自己取落点、
     * 自己补半径，<b>不</b>用命令树的解析结果。这个类里所有分支都还没被哪条用例走到过，
     * 不测就等于面板是摆设。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g509")
    public static void godPanelActionsReachTheWorld(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        GameService.resetForTesting(server);
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        ServerPlayer host = detachedPlayer(server, sandbox, "god-panel-host");
        ServerPlayer guest = detachedPlayer(server, sandbox, "god-panel-guest");

        GameService.setRule(server, "godToolsEnabled", "true");
        GameService.state(server).setHostUuid(host.getUUID().toString());
        GameTestSupport.check(GodPermissions.allowed(server, host), "开了卡，房主该有面板权限");
        GameTestSupport.check(!GodPermissions.allowed(server, guest), "开了卡，非房主不该有面板权限");

        GameTestSupport.logLine("面板常量", GodActionService.constants());
        GameTestSupport.check(GodActionService.selectedCityId(host) == 0,
                "开局没选中任何城，下令类按钮该置灰");

        // 面板捏地形的半径 / 量 / 默认灾半径，都必须是正数（面板没有参数口，全走这几个常量）
        GameTestSupport.check(GodActionService.SCULPT_RADIUS >= 1
                && GodActionService.SCULPT_AMOUNT >= 1, "面板捏地形的半径 / 量得是正数");

        // Item 313：面板笔刷档位。档位清单要都落在服务端区间里，越界输入必须被夹回来，
        // 「没指定」要回落到默认档 —— 这三条就是「不信任客户端」的判据。
        GameTestSupport.logLine("笔刷档位", GodBrush.presets());
        for (int radius : GodBrush.RADIUS_PRESETS) {
            GameTestSupport.check(GodBrush.clampRadius(radius) == radius, "半径档 " + radius + " 在服务端区间内");
        }
        for (int amount : GodBrush.AMOUNT_PRESETS) {
            GameTestSupport.check(GodBrush.clampAmount(amount) == amount, "强度档 " + amount + " 在服务端区间内");
        }
        GameTestSupport.check(GodBrush.clampRadius(-5) == GodBrush.RADIUS_MIN
                && GodBrush.clampRadius(9999) == GodBrush.RADIUS_MAX, "半径越界夹回 1..256");
        GameTestSupport.check(GodBrush.clampAmount(0) == GodBrush.AMOUNT_MIN
                && GodBrush.clampAmount(9999) == GodBrush.AMOUNT_MAX, "强度越界夹回 1..32");
        GameTestSupport.check(GodBrush.DEFAULT.radius() == GodActionService.SCULPT_RADIUS
                && GodBrush.DEFAULT.amount() == GodActionService.SCULPT_AMOUNT, "默认档与面板常量同源");
        GameTestSupport.check(GodBrush.requested(0, 0).equals(GodBrush.custom()),
                "包里的两个 0 回落到服务端自定义档");

        // ① 面板放火：房主按「放火」，服务端自己取落点（玩家视线正下方是木料），火该点得着
        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 6);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int top = topBlock(sandbox, map, spot[0], spot[1]);
        int planks = layPlanks(sandbox, spot[0], spot[1], 3, top);
        GameTestSupport.check(planks >= 8, "圆里铺得下木料太少，测不出放火：" + planks);
        host.teleportTo(sandbox, spot[0] + 0.5D, top + 3.5D, spot[1] + 0.5D, 0.0F, 90.0F);

        GodActionService.Result fire = GodActionService.apply(host, GodActionKind.DISASTER_FIRE);
        GameTestSupport.logLine("面板放火", fire.message());
        GameTestSupport.check(fire.ok(), "房主点「放火」该放得起火，服务层回了：" + fire.message());
        GameTestSupport.check(DisasterService.fireCells(server) > 0, "面板放火后火格应为正（跟指令是同一条路）");

        // ② 非房主点同一个按钮：什么都不发生，回执是「只有房主能动这个世界」（卡开着时不再回老文案）
        DisasterService.reset(server);
        GodActionService.Result refused = GodActionService.apply(guest, GodActionKind.DISASTER_FIRE);
        GameTestSupport.logLine("路人点面板", refused.message());
        GameTestSupport.check(!refused.ok(), "非房主点了面板也不该动世界");
        GameTestSupport.check(DisasterService.fireCells(server) == 0,
                "非房主点面板不该放起任何火，回执是：" + refused.message());

        // ③ 面板不认识的协议值：回一句人话，不抛异常（旧客户端版本对不上时别把连接打崩）
        GodActionService.Result unknown = GodActionService.apply(host, "sculpt.explode");
        GameTestSupport.logLine("协议值对不上", unknown.message());
        GameTestSupport.check(!unknown.ok(), "认不出来的面板动作该被拒，不该执行");

        // ④ 下令类按钮没选中城时：拒在门口，而不是报一座不存在的城
        GodActionService.Result expand = GodActionService.apply(host, GodActionKind.ORDER_EXPAND);
        GameTestSupport.logLine("没选中就下令", expand.message());
        GameTestSupport.check(!expand.ok(), "没选城时面板「扩张」该被拒");

        // ⑤ 协议值清单本身：面板按钮 ↔ 协议值一一对应，客户端发错就点错按钮
        for (GodActionKind kind : GodActionKind.values()) {
            GameTestSupport.check(kind == GodActionKind.fromId(kind.id()),
                    "面板协议值对不上按钮：" + kind.id());
        }

        // ⑥ 3D 快捷栏的「最近用过」顺序：刚点过的动作排第一，而且**真的进了存档**
        //    （主人定的口径：重开不能丢，否则玩家刚调出来的一排又没了）
        long worldSeed = server.overworld().getSeed();

        // ⑥a 初填只由世界种子决定：拿一份**干净**的存档实例算（它没有使用历史，才能跟 initialFill 对齐）
        GameSavedData clean = new GameSavedData();
        List<String> filled = clean.ensureGodRecents(worldSeed);
        GameTestSupport.logLine("快捷栏初填", GodRecents.describe(filled));
        GameTestSupport.check(filled.size() == GodRecents.SLOTS,
                "初填该是 9 格（能力不足 9 种才少），实得：" + GodRecents.describe(filled));
        GameTestSupport.check(filled.equals(GodRecents.initialFill(worldSeed)),
                "初填必须只由世界种子决定（同种子同一排），实得：" + GodRecents.describe(filled));

        // ⑥b 真实存档实例（Item 261 起位置固定）：用过的能力要是已在排里就原地不动，
        //    排没满才追加到末尾，绝不把排重排（数字键 1~9 的映射不许漂）
        GameSavedData saved = GameSavedData.get(server);
        List<String> recents = saved.godRecents();
        GameTestSupport.logLine("快捷栏顺序", GodRecents.describe(recents));
        GameTestSupport.check(recents.size() <= GodRecents.SLOTS, "快捷栏恒 ≤ 9 格");
        GameTestSupport.check(recents.contains(GodActionKind.DISASTER_FIRE.id()) || recents.size() == GodRecents.SLOTS,
                "刚点过的放火要么已在排里，要么排满了不挤人，实得：" + GodRecents.describe(recents));
        List<String> afterMore = GodRecents.touch(recents, GodActionKind.DISASTER_PLAGUE.id());
        GameTestSupport.check(afterMore.subList(0, recents.size()).equals(recents),
                "再记一个能力不改已有格位，实得：" + GodRecents.describe(afterMore));

        // ⑥c 存档往返：编成 tag 再解回来，顺序必须一字不差（这就是「进存档」的实证）
        CompoundTag lruTag = saved.save(new CompoundTag(), server.registryAccess());
        GameSavedData reloaded = GameSavedData.load(lruTag, server.registryAccess());
        GameTestSupport.logLine("快捷栏存档往返", GodRecents.describe(reloaded.godRecents()));
        GameTestSupport.check(reloaded.godRecents().equals(recents),
                "读回来的快捷栏顺序该跟存下去的一致：" + GodRecents.describe(reloaded.godRecents()));

        // ⑥d 老档 / 空档：读出来是空表，按世界种子确定性初填（不是随机乱填）
        GameSavedData blank = GameSavedData.load(new CompoundTag(), server.registryAccess());
        GameTestSupport.check(blank.godRecents().isEmpty(), "空 tag 读出来该是空表");
        GameTestSupport.check(blank.ensureGodRecents(worldSeed).equals(GodRecents.initialFill(worldSeed)),
                "空档初填该等于同种子的确定性初填");

        GameSavedData.get(server).markDisastersDirty();
        cleanup(server);
        helper.succeed();
    }

    // ================================================================ 天灾的账（Item 317，batch g511） ================================================================

    /**
     * <b>G511</b>：灾害要真的算进人与建筑，并且记进世界事件日志（Item 317）。
     *
     * <p>这条用例断的是<b>语义结果</b>，不是「没崩」：</p>
     * <ul>
     *   <li>火：受灾城人口按 {@link DisasterService#FIRE_DEATH_RATE} 掉人头（人口 × 0.15），
     *       事件日志里多出一条 {@code DISASTER_FIRE}，参数里的死亡数就是真实掉的人数、
     *       烧掉的可燃方块数大于 0，王国 / 坐标指向受灾的那座城。</li>
     *   <li>地震：人口再按「强度 × 每级份额」掉一档，日志里多出一条
     *       {@code DISASTER_QUAKE}，参数里的死亡数同样等于真实掉的人数。</li>
     *   <li>人少了之后推一个模拟日，驻军按人口重算也必须跟着少（兵是人来的）。</li>
     *   <li>瘟疫：哪天死了人，那天就必须有一条 {@code DISASTER_PLAGUE}，条上的死亡数 / 天数
     *       与账本一致 —— 死人与记日志这两件事不能只发生一件。</li>
     * </ul>
     *
     * <p>建造器关掉：它每 tick 会按地形往城里补墙，地震「震毁建筑」与人口读数的现场会被它改写。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "g511")
    public static void godDisastersTollAndEnterTheLog(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        CityBuilder.forceActive(server, false);
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 8);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int top = topBlock(sandbox, map, spot[0], spot[1]);
        int polity = sim.foundPolity("灾国", 0xFFFFAA00);
        int cityId = sim.foundCityForce(polity, spot[0], spot[1], 120, "灾城");
        // 先推一个模拟日：驻军由每日按人口重算出来，建城当场还没有兵（troops = 0），
        // 不推这一天就断不了「人少了兵跟着少」。人口取推完之后的值，后面所有份额断言都按它算。
        SimHost.advance(server, 1);
        int popBefore = sim.city(cityId).population;
        int troopsBefore = sim.city(cityId).troops;
        GameTestSupport.check(troopsBefore > 0, "推了一个模拟日后驻军该是正数，实际 " + troopsBefore);
        GameTestSupport.logLine("天灾-起点", "城 #" + cityId + " 人口 " + popBefore + " 驻军 " + troopsBefore);

        // ---- ① 火：人口按份额掉，事件进日志 ----
        int planks = layPlanks(sandbox, spot[0], spot[1], 3, top);
        GameTestSupport.check(planks >= 8, "圆里铺得下木料太少，测不出放火：" + planks);
        int fireDeaths = (int) Math.round(popBefore * DisasterService.FIRE_DEATH_RATE);
        GameTestSupport.check(fireDeaths > 0, "这条用例的人口得够多才测得出死亡：" + fireDeaths);
        long eventsBefore = sim.eventCount();

        DisasterService.Result fire = DisasterService.start(server, DisasterKind.FIRE, spot[0], spot[1], 3, 1);
        GameTestSupport.logLine("天灾-火", fire.message());
        GameTestSupport.check(fire.ok(), "火该点着，回了：" + fire.message());
        GameTestSupport.check(sim.eventCount() > eventsBefore, "火灾没有进事件日志（事件总数没变）");
        int popAfterFire = sim.city(cityId).population;
        GameTestSupport.check(popAfterFire == popBefore - fireDeaths,
                "火灾该死 " + fireDeaths + " 人（人口 " + popBefore + " × " + DisasterService.FIRE_DEATH_RATE
                        + "），实际人口 " + popAfterFire);
        SimEvent fireEvent = latestEvent(sim, SimEventKind.DISASTER_FIRE);
        GameTestSupport.check(fireEvent != null, "事件日志里没有 DISASTER_FIRE");
        GameTestSupport.check(fireEvent.polityId() == polity
                        && fireEvent.x() == spot[0] && fireEvent.z() == spot[1],
                "火灾事件该指向受灾城：王国 " + fireEvent.polityId() + " 落点 "
                        + fireEvent.x() + "," + fireEvent.z());
        GameTestSupport.check(((Integer) fireEvent.params()[1]).intValue() == fireDeaths,
                "火灾事件里的死亡数该等于真实掉的人数 " + fireDeaths + "，实际 " + fireEvent.params()[1]);
        GameTestSupport.check(((Integer) fireEvent.params()[2]).intValue() > 0,
                "火灾事件里的可燃方块数该大于 0（圆里刚铺过木料），实际 " + fireEvent.params()[2]);

        // ---- ② 地震：人口再掉一档，事件进日志 ----
        int quakeDeaths = (int) Math.round(popAfterFire * DisasterService.QUAKE_DEATH_RATE_PER_POWER * 4);
        eventsBefore = sim.eventCount();
        DisasterService.Result quake = DisasterService.start(server, DisasterKind.QUAKE, spot[0], spot[1], 8, 4);
        GameTestSupport.logLine("天灾-地震", quake.message());
        GameTestSupport.check(quake.ok(), "地震该震得动，回了：" + quake.message());
        GameTestSupport.check(sim.eventCount() > eventsBefore, "地震没有进事件日志（事件总数没变）");
        int popAfterQuake = sim.city(cityId).population;
        GameTestSupport.check(popAfterQuake == popAfterFire - quakeDeaths,
                "地震该死 " + quakeDeaths + " 人（人口 " + popAfterFire + " × 0.05 × 强度 4），实际人口 " + popAfterQuake);
        SimEvent quakeEvent = latestEvent(sim, SimEventKind.DISASTER_QUAKE);
        GameTestSupport.check(quakeEvent != null, "事件日志里没有 DISASTER_QUAKE");
        GameTestSupport.check(((Integer) quakeEvent.params()[2]).intValue() == quakeDeaths,
                "地震事件里的死亡数该等于真实掉的人数 " + quakeDeaths + "，实际 " + quakeEvent.params()[2]);
        GameTestSupport.logLine("天灾-震毁", "地震事件参数 " + java.util.Arrays.toString(quakeEvent.params()));

        // ---- ③ 人少了，驻军跟着少（推进一个模拟日，按人口重算） ----
        SimHost.advance(server, 1);
        int troopsAfter = sim.city(cityId).troops;
        GameTestSupport.logLine("天灾-驻军", "人口 " + sim.city(cityId).population
                + "，驻军 " + troopsBefore + " → " + troopsAfter);
        GameTestSupport.check(troopsAfter < troopsBefore,
                "死了 " + (popBefore - popAfterQuake) + " 人之后驻军该跟着掉，实际 "
                        + troopsBefore + " → " + troopsAfter);

        // ---- ④ 瘟疫：死人与日志必须成对出现 ----
        int infected = 0;
        for (int attempt = 0; attempt < 4; attempt++) {
            DisasterService.Result plague = DisasterService.start(
                    server, DisasterKind.PLAGUE, spot[0], spot[1], 64, 1);
            GameTestSupport.check(plague.ok(), "瘟疫该播得下去，回了：" + plague.message());
            int now = DisasterService.infected(server);
            if (now <= infected) {
                break; // 城里挑不出更多没感染的人了
            }
            infected = now;
        }
        GameTestSupport.logLine("天灾-瘟疫播种", "感染 " + infected + " 人");
        int seenPlagueDeaths = plagueDeaths(server);
        int plagueDays = 0;
        int plagueDied = 0;
        for (int day = 0; day < 10; day++) {
            SimHost.advance(server, 1);
            DisasterService.tick(server);
            int now = plagueDeaths(server);
            int todayDied = now - seenPlagueDeaths;
            seenPlagueDeaths = now;
            if (todayDied <= 0) {
                continue;
            }
            plagueDays++;
            plagueDied += todayDied;
            SimEvent plagueEvent = latestEvent(sim, SimEventKind.DISASTER_PLAGUE);
            GameTestSupport.check(plagueEvent != null,
                    "第 " + sim.day() + " 天瘟疫死了 " + todayDied + " 人，事件日志里却没有 DISASTER_PLAGUE");
            GameTestSupport.check(plagueEvent.day() == sim.day()
                            && ((Integer) plagueEvent.params()[0]).intValue() >= todayDied,
                    "瘟疫事件该记在当天、死亡数不少于账本当天新增的 " + todayDied + " 人，实际记在第 "
                            + plagueEvent.day() + " 天、" + plagueEvent.params()[0] + " 人");
        }
        GameTestSupport.logLine("天灾-瘟疫收人", "10 天里有 " + plagueDays + " 天在收人，共 " + plagueDied + " 人");
        GameTestSupport.check(plagueDied > 0,
                "瘟疫 10 天一个人都没死（感染 " + infected + " 人），测不出「死人 = 进日志」这条口径");

        cleanup(server);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 天灾自动调度 + 新三灾（Item 493）

    /**
     * Item 493：天灾自己会来 —— 不点任何指令，只推模拟日，过些日子就该有一场灾落地。
     *
     * <p>打开自动调度后循环推进：模拟层（{@code AutoDisasterScheduler}）按季节 / 概率排队，
     * 上帝侧 {@link DisasterService#tick} 用玩家放灾的同一条入口落地。这里只断言
     * 「确实有一场 DISASTER_* 事件进了日志、且人口掉了」，不指定是哪种 —— 种类是抽签抽的。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "g512")
    public static void godAutoDisasterTriggersWithoutCommand(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        CityBuilder.forceActive(server, false);
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 8);
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        int top = topBlock(sandbox, map, spot[0], spot[1]);
        int polity = sim.foundPolity("自灾国", 0xFFFFAA00);
        int cityId = sim.foundCityForce(polity, spot[0], spot[1], 120, "自灾城");
        layPlanks(sandbox, spot[0], spot[1], 3, top);
        SimHost.advance(server, 1);
        int popBefore = sim.city(cityId).population;
        GameTestSupport.check(popBefore > 0, "城该有人口：" + popBefore);

        // 打开自动调度（GameTest 环境默认被 SimHost 关掉，这里显式打开）。
        sim.setAutoDisasterEnabled(true);

        boolean sawDisaster = false;
        for (int day = 0; day < 500 && !sawDisaster; day++) {
            SimHost.advance(server, 1);
            DisasterService.tick(server);
            sawDisaster = anyDisasterEvent(sim) != null;
        }
        GameTestSupport.logLine("自动天灾", "推了若干天后是否出现灾害事件：" + sawDisaster);
        GameTestSupport.check(sawDisaster,
                "推了 500 天、开着自动调度，却一场 DISASTER_* 都没落地（调度器该按概率自己来）");
        int popAfter = sim.city(cityId).population;
        GameTestSupport.check(popAfter < popBefore,
                "自动天灾该收人：人口 " + popBefore + " → " + popAfter);

        cleanup(server);
        helper.succeed();
    }

    /**
     * Item 493 新三灾的语义结果：旱灾掉粮、涝灾掉墙、虫灾撒蝗虫，各进各的事件日志、各收各的人。
     */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "g513")
    public static void godNewDisastersLandWithTheirEffects(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SandboxLevelFixture.resetTerrain(server);
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        CityBuilder.forceActive(server, false);
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            throw new AssertionError("沙盘模拟核心没起来");
        }
        sim.setSpeed(0);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 8);
        int polity = sim.foundPolity("新灾国", 0xFFFFAA00);
        int cityId = sim.foundCityForce(polity, spot[0], spot[1], 120, "新灾城");
        SimHost.advance(server, 1);
        // 把粮 / 墙钉到已知值，免得「新成立的城恰好没粮没墙」让判据失真。
        sim.city(cityId).food = 50;
        sim.city(cityId).walls = 3;

        // ---- 旱灾：粮库该掉、人该死、事件该进日志 ----
        int foodBefore = sim.city(cityId).food;
        long eventsBefore = sim.eventCount();
        DisasterService.Result drought = DisasterService.start(
                server, DisasterKind.DROUGHT, spot[0], spot[1], 8, 1);
        GameTestSupport.check(drought.ok(), "旱灾该落地，回了：" + drought.message());
        GameTestSupport.check(sim.eventCount() > eventsBefore, "旱灾没进事件日志");
        GameTestSupport.check(sim.city(cityId).food < foodBefore,
                "旱灾该掉粮：粮库 " + foodBefore + " → " + sim.city(cityId).food);
        SimEvent droughtEvent = latestEvent(sim, SimEventKind.DISASTER_DROUGHT);
        GameTestSupport.check(droughtEvent != null, "事件日志里没有 DISASTER_DROUGHT");
        GameTestSupport.check(((Integer) droughtEvent.params()[1]).intValue() > 0,
                "旱灾事件里的死亡数该大于 0，实际 " + droughtEvent.params()[1]);

        // ---- 涝灾：城墙该掉、人该死 ----
        int wallsBefore = sim.city(cityId).walls;
        eventsBefore = sim.eventCount();
        DisasterService.Result flood = DisasterService.start(
                server, DisasterKind.FLOOD, spot[0], spot[1], 8, 1);
        GameTestSupport.check(flood.ok(), "涝灾该落地，回了：" + flood.message());
        GameTestSupport.check(sim.eventCount() > eventsBefore, "涝灾没进事件日志");
        GameTestSupport.check(sim.city(cityId).walls < wallsBefore,
                "涝灾该掉墙：城墙 " + wallsBefore + " → " + sim.city(cityId).walls);
        GameTestSupport.check(latestEvent(sim, SimEventKind.DISASTER_FLOOD) != null,
                "事件日志里没有 DISASTER_FLOOD");

        // ---- 虫灾：该撒蝗虫、人该死 ----
        eventsBefore = sim.eventCount();
        int locustsBefore = sim.creatures().countOf("locust");
        DisasterService.Result swarm = DisasterService.start(
                server, DisasterKind.SWARM, spot[0], spot[1], 10, 1);
        GameTestSupport.check(swarm.ok(), "虫灾该落地，回了：" + swarm.message());
        GameTestSupport.check(sim.eventCount() > eventsBefore, "虫灾没进事件日志");
        GameTestSupport.check(sim.creatures().countOf("locust") > locustsBefore,
                "虫灾该撒蝗虫：蝗虫 " + locustsBefore + " → " + sim.creatures().countOf("locust"));
        GameTestSupport.check(latestEvent(sim, SimEventKind.DISASTER_SWARM) != null,
                "事件日志里没有 DISASTER_SWARM");

        cleanup(server);
        helper.succeed();
    }

    /** 日志里最近一条灾害事件（六种里任意一种）；没有返回 null。 */
    private static SimEvent anyDisasterEvent(SimControl sim) {
        List<SimEvent> recent = sim.recentEvents(200);
        for (int i = recent.size() - 1; i >= 0; i--) {
            SimEventKind kind = recent.get(i).kind();
            if (kind == SimEventKind.DISASTER_FIRE || kind == SimEventKind.DISASTER_PLAGUE
                    || kind == SimEventKind.DISASTER_QUAKE || kind == SimEventKind.DISASTER_DROUGHT
                    || kind == SimEventKind.DISASTER_FLOOD || kind == SimEventKind.DISASTER_SWARM) {
                return recent.get(i);
            }
        }
        return null;
    }

    /** 最近一条指定种类的事件；日志里没有这种事件时返回 null。 */
    private static SimEvent latestEvent(SimControl sim, SimEventKind kind) {
        List<SimEvent> recent = sim.recentEvents(200);
        for (int i = recent.size() - 1; i >= 0; i--) {
            if (recent.get(i).kind() == kind) {
                return recent.get(i);
            }
        }
        return null;
    }

    /** 死亡账本里死因是瘟疫的条数：把瘟疫死人跟饥饿 / 袭城那些死因分开算。 */
    private static int plagueDeaths(MinecraftServer server) {
        int count = 0;
        for (ResidentDeaths.Death death : ResidentDeaths.get(server).all()) {
            if ("plague".equals(death.cause())) {
                count++;
            }
        }
        return count;
    }
}
