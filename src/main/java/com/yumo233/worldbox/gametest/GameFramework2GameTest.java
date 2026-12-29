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
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameRules;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameSetupService;
import com.yumo233.worldbox.host.HostGate;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sandbox.SetupSession;
import com.yumo233.worldbox.sandbox.SetupSites;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 对局框架第二批的 GameTest：G122 ~ G129，外加默认档那条（batch {@code g512}）。
 *
 * <p>每个用例独占一个 batch：它们都会换模拟核心、挪沙盘维度，跟别的用例同批并行会互相踩。
 * 开头统一 {@link #freshGame}，结尾统一 {@link #cleanup}（重建过沙盘的用例传 {@code true}，
 * 收尾时把沙盘按世界种子重建回来，免得后面的既有 GameTest 看到一张陌生地图）。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class GameFramework2GameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    // ------------------------------------------------------------ G122

    /** G122：两个玩家在线，game start 后阶段 PLACING、两人都在沙盘、模拟速度 0。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g122")
    public static void game_start_enters_placing_and_teleports(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);

        ServerPlayer a = detachedPlayer(server, sandbox, "g122-a");
        ServerPlayer b = detachedPlayer(server, sandbox, "g122-b");
        GameService.setParticipantsForTesting(server, List.of(a, b));

        String out = run(server, fakeSource(server, sandbox, 4, false), "worldbox game start");
        check(out.contains("进入选点阶段"), "game start 应回选点阶段提示，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "应在 PLACING，实际：" + GameService.state(server).phase());
        check(SandboxDimension.KEY.equals(a.level().dimension()), "玩家 A 应在沙盘，实际：" + a.level().dimension());
        check(SandboxDimension.KEY.equals(b.level().dimension()), "玩家 B 应在沙盘，实际：" + b.level().dimension());
        check(a.getY() > 100.0 && b.getY() > 100.0,
                "俯瞰位应该在高空，实际 A.y=" + a.getY() + " B.y=" + b.getY());
        SimControl sim = SimHost.control(server);
        check(sim.speed() == 0, "PLACING 应把模拟速度压成 0，实际：" + sim.speed());
        check(GameService.participants(server).size() == 2,
                "参与者应是两个人，实际：" + GameService.participants(server).size());

        cleanup(server, false);
        pass("game_start_enters_placing_and_teleports");
        helper.succeed();
    }

    // ------------------------------------------------------------ G123

    /** G123：两人各领一个合法点 → 自动 RUNNING、速度 = 全局速度、两人名下各有王国 + 城。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g123")
    public static void game_place_two_players_starts_running(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);

        ServerPlayer a = detachedPlayer(server, sandbox, "g123-a");
        ServerPlayer b = detachedPlayer(server, sandbox, "g123-b");
        GameService.setParticipantsForTesting(server, List.of(a, b));
        // 本条只测「两名玩家落子」：野生部落显式关掉，否则默认档（2026-12-10 起 3）会在开跑时
        // 额外撒三个王国，下面的「正好两个王国」就变成五个。
        GameService.setRule(server, "wildAiPolities", "0");
        run(server, fakeSource(server, sandbox, 4, false), "worldbox game start");

        SimControl sim = SimHost.control(server);
        int[] spotA = settleableSpot(server, sim, sim.size() / 4, sim.size() / 4, null);
        int[] spotB = settleableSpot(server, sim, sim.size() * 3 / 4, sim.size() * 3 / 4, spotA);
        GameService.Outcome first = GameService.placePlayer(a, spotA[0], spotA[1]);
        check(first.ok(), "玩家 A 落子应成功，实际：" + first.message());
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "只选了一个人时仍应 PLACING，实际：" + GameService.state(server).phase());

        GameService.Outcome second = GameService.placePlayer(b, spotB[0], spotB[1]);
        check(second.ok(), "玩家 B 落子应成功，实际：" + second.message());
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "全员落子后应自动 RUNNING，实际：" + GameService.state(server).phase());
        check(sim.speed() == GameService.state(server).rules().globalSpeed(),
                "RUNNING 后速度应恢复成全局速度，实际：" + sim.speed());
        check(sim.polity(sim.playerPolityId(a.getUUID().toString())) != null,
                "玩家 A 名下应有王国，实际：" + sim.playerPolityId(a.getUUID().toString()));
        check(sim.polity(sim.playerPolityId(b.getUUID().toString())) != null,
                "玩家 B 名下应有王国，实际：" + sim.playerPolityId(b.getUUID().toString()));
        check(sim.polities().size() == 2, "应正好有两个王国，实际：" + sim.polities().size());
        int polityA = sim.playerPolityId(a.getUUID().toString());
        int polityB = sim.playerPolityId(b.getUUID().toString());
        check(polityA != polityB && sim.playerPolityId() == 0, "两位玩家各领一国，且没有全服默认王国");

        GameService.setParticipantsForTesting(server, List.of(a));
        GameService.tick(server);
        check(GameService.phase(server) == GamePhase.RUNNING && sim.polity(polityB) != null,
                "玩家退出只改变在线状态，王国仍可参战");

        // 保留两国真实归属，造出悬殊兵力，走代选、行军、攻陷和日结。撤回开局不会产生灭国事件。
        var source = sim.cities().stream().filter(c -> c.polityId == polityA).findFirst().orElseThrow();
        var capital = sim.cities().stream().filter(c -> c.polityId == polityB).findFirst().orElseThrow();
        source.troops = 160;
        capital.troops = 1;
        sim.setStance(polityA, polityB, com.yumo233.worldbox.sim.Stance.WAR);
        var attack = sim.orderPolityAttack(polityA, polityB, capital.id);
        check(attack.success() && attack.armyId() > 0, "甲国应派兵出征，实际为" + attack.reason());
        var army = sim.army(attack.armyId());
        army.x = capital.x - 1;
        army.z = capital.z;
        long before = sim.day();
        check(SimHost.jump(server, 40) == 1 && sim.day() == before + 1 && sim.pendingJumpDays() == 0,
                "胜负已定时，跳日应停在攻城当日");
        check(sim.city(capital.id).polityId == polityA && sim.polity(polityB) == null, "乙国最后一城应失守");
        GameService.tick(server);
        SimEnding ending = sim.ending();
        check(ending != null && ending.kind() == SimEnding.Kind.LAST_POLITY && ending.victorPolityId() == polityA,
                "统一后只应剩下甲这一名胜者");
        check(GameService.phase(server) == GamePhase.ENDED && sim.speed() == 0, "统一应结束对局并暂停时间");
        check(sim.playerPolityId(b.getUUID().toString()) == 0, "战败玩家的王国绑定必须清除");
        check(!GameService.placeFromClient(b, spotB[0], spotB[1], "乙国").ok(), "战败玩家不能点击选点重建王国");
        check(!GameService.resume(server).ok(), "已结算的对局不可恢复时间");
        GameService.tick(server);
        check(ending.equals(sim.ending()) && sim.polities().size() == 1, "重复结算应保留原胜者及王国");

        cleanup(server, false);
        pass("game_place_two_players_starts_running");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 1200, batch = "multiplayer_offline_and_time_up")
    public static void multiplayer_offline_selection_and_time_up(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);

        ServerPlayer a = detachedPlayer(server, sandbox, "time-up-a");
        a.setGameMode(GameType.SURVIVAL);
        ServerPlayer b = detachedPlayer(server, sandbox, "time-up-b");
        ServerPlayer waiting = detachedPlayer(server, sandbox, "time-up-waiting");
        ServerPlayer guest = detachedPlayer(server, sandbox, "time-up-guest");
        b.setGameMode(GameType.CREATIVE);
        GameService.setParticipantsForTesting(server, List.of(a, b, waiting));
        GameService.setRule(server, "wildAiPolities", "0");
        GameService.setRule(server, "maxGameDays", "1");
        check(GameService.start(server).ok(), "应进入选点");

        SimControl sim = SimHost.control(server);
        int center = sim.size() / 2;
        int[] spotA = settleableSpot(server, sim, center - 128, center - 128, null);
        int[] spotB = settleableSpot(server, sim, center + 128, center + 128, spotA);
        GameService.setParticipantsForTesting(server, List.of(a, b, waiting, guest));
        check(!GameService.placeFromClient(guest, spotB[0], spotB[1], "迟到王国").ok(), "迟到玩家无选点名额");
        check(!GameService.canShowPlacement(guest) && GameService.canShowPlacement(a),
                "选点界面只显示给有名额的玩家");
        check(GameService.placePlayer(a, spotA[0], spotA[1]).ok(), "甲应能落点");
        check(!GameService.placeFromClient(a, spotB[0], spotB[1], "重复首都").ok() && sim.cities().size() == 1,
                "从另一个入口再投一次也只能有一座首都");
        GameService.setParticipantsForTesting(server, List.of(a, guest));
        GameService.tick(server);
        check(GameService.phase(server) == GamePhase.PLACING, "只建一国时应等对手重连，不能单方开局");
        GameService.setParticipantsForTesting(server, List.of(a, b, waiting, guest));
        check(GameService.placePlayer(b, spotB[0], spotB[1]).ok(), "乙应能落点");
        check(GameService.phase(server) == GamePhase.PLACING, "仍有在线玩家待选时应保持选点");
        check(!SetupService.start(server).ok() && !SetupService.go(server).ok(), "旧版开局指令不能接管多人局");

        GameService.setParticipantsForTesting(server, List.of(a, guest));
        GameService.tick(server);
        check(GameService.phase(server) == GamePhase.RUNNING, "最后待选玩家下线后应自动开跑");
        check(Math.abs(a.blockPosition().getX() - spotA[0]) <= 8
                        && Math.abs(a.blockPosition().getZ() - spotA[1]) <= 8,
                "开跑时甲应落在自己的首都范围内，避开不适合站立的屋顶");
        check(a.gameMode.getGameModeForPlayer() == GameType.SURVIVAL, "甲应恢复生存模式");
        check(a.level() == SandboxLevels.level(server) && a.getY() > a.level().getMinBuildHeight()
                        && !a.level().getBlockState(a.blockPosition().below()).isAir(),
                "开跑后甲脚下必须有真实方块，不能落到未加载区块底部");
        check(sim.polities().size() == 2 && sim.playerPolityId(b.getUUID().toString()) > 0,
                "已选点后下线的玩家仍保有王国");
        GameService.setParticipantsForTesting(server, List.of(a, b, guest));
        GameService.onPlayerLoggedIn(new PlayerEvent.PlayerLoggedInEvent(b));
        check(b.gameMode.getGameModeForPlayer() == GameType.CREATIVE, "乙重连时应取回选点前的模式");
        check(Math.abs(b.blockPosition().getX() - spotB[0]) <= 8
                        && Math.abs(b.blockPosition().getZ() - spotB[1]) <= 8,
                "重连时乙应落在自己的首都范围内，避开不适合站立的屋顶");
        check(b.level() == SandboxLevels.level(server) && b.getY() > b.level().getMinBuildHeight()
                        && !b.level().getBlockState(b.blockPosition().below()).isAir(),
                "重连后乙脚下必须有真实方块，不能落到未加载区块底部");
        check(!GameService.placeFromClient(guest, spotB[0], spotB[1], "迟到王国").ok(), "开跑后仍不可补投");
        long originalSeed = GameService.state(server).roundSeed();
        check(!GameService.setRule(server, "worldSeed", "44620261210").ok(), "对局中不能更换种子");

        FakeSource admin = fakeSource(server, sandbox, 4, false);
        FakeSource godTagOnly = fakeSource(server, sandbox, 0, true);
        int polityA = sim.playerPolityId(a.getUUID().toString());
        String target = (center - 128) + " " + (center + 128) + " " + polityA;
        check(run(server, admin, "worldbox sim city found " + target).contains("多人对局"),
                "管理员也不能在正在进行的多人局直接加城");
        check(run(server, admin, "worldbox sim ally " + polityA + " new:1").contains("多人对局"),
                "不能用调试结盟顺带创造新王国");
        check(run(server, godTagOnly, "worldbox sim colony set " + target).contains("管理员权限"),
                "单有 god 标签不能改开拓落点");
        check(run(server, admin, "worldbox sim colony set " + target).contains("多人对局"),
                "管理员也必须走正式多人局开拓流程");
        check(sim.cities().size() == 2 && sim.polities().size() == 2 && sim.colonyTarget(polityA) == null,
                "这些命令被拒之后棋盘与开拓目标应保持原样");

        SimHost.advance(server, 1);
        GameService.tick(server);
        SimEnding ending = sim.ending();
        check(ending != null && ending.kind() == SimEnding.Kind.TIME_UP && ending.victorPolityId() > 0,
                "两个王国仍在时由时限决出唯一胜者");
        check(ending.scoreboard().size() == 2 && ending.victorPolityId() == ending.scoreboard().getFirst().polityId(),
                "正式对局采用现有得分榜头名");
        check(GameService.phase(server) == GamePhase.ENDED && sim.speed() == 0, "到期结算后应允许下一局");
        check(GameService.setRule(server, "worldSeed", "44620261210").ok(), "结算后应可设置下一局种子");
        check(GameService.state(server).roundSeed() == originalSeed && ending.equals(sim.ending()),
                "编辑下一局种子不应重置本局成绩或重建地形");
        check(GameService.state(server).rules().worldSeed() == 44620261210L && !GameService.state(server).randomSeed(),
                "房主指定的种子不能再随机替换");
        check(!GameService.setRule(server, "worldSize", "512").ok(), "结算后仍不能改变世界大小");
        var saved = GameService.state(server).save(new net.minecraft.nbt.CompoundTag());
        var restored = com.yumo233.worldbox.game.GameState.load(saved);
        check(!restored.boardFolder().isBlank() && restored.boardFolder().equals(SandboxLevels.boardFolder(server)),
                "重进应复用这一局的区块目录");
        check(restored.boardSize() == sim.size() && restored.roundSeed() == originalSeed,
                "读档应使用本局实际尺寸和种子，不能提前套下一局的地图");
        saved.remove("riverBoardSize");
        saved.remove("riverBoardFolder");
        check(com.yumo233.worldbox.game.GameState.load(saved).boardFolder().isEmpty(),
                "旧档不能误认成另一个棋盘的目录");
        check(com.yumo233.worldbox.game.GameState.load(saved).boardSize() == 0,
                "旧存档没有河湖标记，不能强行重建地形");

        cleanup(server, false);
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 600, batch = "multiplayer_host_locked")
    public static void multiplayer_keeps_original_host(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);
        ServerPlayer host = detachedPlayer(server, sandbox, "locked-host");
        ServerPlayer otherOp = detachedPlayer(server, sandbox, "other-op");
        var ops = server.getPlayerList().getOps();
        ops.add(new ServerOpListEntry(host.getGameProfile(), 4, false));
        ops.add(new ServerOpListEntry(otherOp.getGameProfile(), 4, false));
        try {
            GameService.setParticipantsForTesting(server, List.of(host, otherOp));
            check(GameService.start(server).ok(), "两个管理员应能加入同一局");
            check(GameService.state(server).hostUuid().equals(host.getUUID().toString()), "开局应记下第一位管理员");
            GameService.setParticipantsForTesting(server, List.of(otherOp));

            FakeSource opSource = playerSource(server, sandbox, otherOp, 4);
            check(run(server, opSource, "worldbox game end").contains(HostGate.DENY_MESSAGE),
                    "房主不在线时第二位 OP 无权结束本局");
            check(!GameSetupService.rule(otherOp, "maxGameDays", "20").ok(), "面板权限也不能漂到第二位 OP");

            GameService.setParticipantsForTesting(server, List.of(otherOp, host));
            check(GameSetupService.rule(host, "maxGameDays", "20").ok(), "原房主回归后仍可用面板改规则");
            otherOp.addTag("god");
            check(GameSetupService.rule(otherOp, "maxGameDays", "21").ok(), "明确授予的 god 权限继续生效");
            check(run(server, playerSource(server, sandbox, null, 4), "worldbox game end").contains("对局结束"),
                    "管理员控制台仍可管理本局");
        } finally {
            ops.remove(host.getGameProfile());
            ops.remove(otherOp.getGameProfile());
            cleanup(server, false);
        }
        helper.succeed();
    }

    // ------------------------------------------------------------ G124

    /** G124：水面 / 离已有城太近的点被拒，提示非空，阶段仍 PLACING。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g124")
    public static void game_place_rejects_bad_spot(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);

        ServerPlayer a = detachedPlayer(server, sandbox, "g124-a");
        ServerPlayer b = detachedPlayer(server, sandbox, "g124-b");
        GameService.setParticipantsForTesting(server, List.of(a, b));
        run(server, fakeSource(server, sandbox, 4, false), "worldbox game start");

        SimControl sim = SimHost.control(server);
        int[] spotA = settleableSpot(server, sim, sim.size() / 4, sim.size() / 4, null);
        check(GameService.placePlayer(a, spotA[0], spotA[1]).ok(), "玩家 A 落子应成功");

        GameService.Outcome tooClose = GameService.placePlayer(b, spotA[0], spotA[1]);
        check(!tooClose.ok(), "在已有城头上再落一子应被拒，实际：" + tooClose.message());
        check(!tooClose.message().isBlank(), "被拒应有提示文案");
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "被拒后阶段应仍是 PLACING，实际：" + GameService.state(server).phase());

        int[] bad = unbuildableSpot(server, sim);
        GameService.Outcome onWater = GameService.placePlayer(b, bad[0], bad[1]);
        check(!onWater.ok(), "水面/陡坡上落子应被拒，实际：" + onWater.message());
        check(!onWater.message().isBlank(), "被拒应有提示文案");
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "被拒后阶段应仍是 PLACING，实际：" + GameService.state(server).phase());
        check(GameService.placedCount(server) == 1,
                "只有 A 算选过，实际：" + GameService.placedCount(server));

        cleanup(server, false);
        pass("game_place_rejects_bad_spot");
        helper.succeed();
    }

    // ------------------------------------------------------------ G125

    /**
     * Item 325：落点阶段可以撤回自己的落点再选。
     * 撤回后自己的王国/城/方块/名额都还原，别人不受影响，自己能重新落子并开跑；
     * 开跑后不能撤回。
     */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "item325")
    public static void game_withdraw_own_placement_then_replace(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);

        ServerPlayer a = detachedPlayer(server, sandbox, "i325-a");
        ServerPlayer b = detachedPlayer(server, sandbox, "i325-b");
        GameService.setParticipantsForTesting(server, List.of(a, b));
        GameService.setRule(server, "wildAiPolities", "0");
        run(server, fakeSource(server, sandbox, 4, false), "worldbox game start");

        SimControl sim = SimHost.control(server);
        int[] spotA = settleableSpot(server, sim, sim.size() / 4, sim.size() / 4, null);
        int[] spotB = settleableSpot(server, sim, sim.size() * 3 / 4, sim.size() * 3 / 4, spotA);

        // 预热落点周边区块（同步 getChunk + 泵一遍区块管线）：#297 之后 drain 不再同步生成区块，
        // 冷区块会让 placePlayer 内部的 flush 一格都铺不出来；本用例断言「落子即有方块」，
        // 所以落子前先把两个落点周边的区块拉起来（与 CityPlateGameTest 的预热同款思路）。
        warmChunksAround(sandbox, spotA[0], spotA[1]);
        warmChunksAround(sandbox, spotB[0], spotB[1]);

        GameService.Outcome early = GameService.withdrawPlayer(b);
        check(!early.ok(), "没落过点时撤回应被拒，实际：" + early.message());

        GameService.Outcome first = GameService.placePlayer(a, spotA[0], spotA[1]);
        check(first.ok(), "A 落子应成功，实际：" + first.message());
        int oldPolityId = sim.playerPolityId(a.getUUID().toString());
        check(oldPolityId > 0, "A 落子后应有王国");
        int oldCityId = -1;
        for (var city : sim.cities()) {
            if (city.polityId == oldPolityId) {
                oldCityId = city.id;
            }
        }
        check(oldCityId > 0, "A 落子后应有城");
        // #297 之后 drain 非阻塞，区块冷时 placePlayer 内部的 flush 会铺 0 格就返回；
        // 等区块生成、方块真正落笔之后再读账本（带 guard，防死循环）。
        waitUntilPlaced(server, sandbox, sim, oldCityId);
        var origin = CityBuilder.originalOf(server, oldCityId);
        int blocks = CityBuilder.placedOf(server, oldCityId);
        check(!origin.isEmpty() && blocks > 0, "A 的城应铺出方块");

        server.getCommands().performPrefixedCommand(a.createCommandSourceStack(), "worldbox game withdraw");

        SetupSession session = SetupSession.get(server);
        check(!session.hasPlaced(a.getUUID()), "撤回后 A 不应还算已投");
        check(!session.hasPlaced(b.getUUID()), "撤回 A 不应把 B 算成已投");
        check(GameService.placedCount(server) == 0,
                "撤回后已选人数应回到 0，实际：" + GameService.placedCount(server));
        check(GameService.state(server).phase() == GamePhase.PLACING, "撤回后应仍 PLACING");
        check(sim.polities().isEmpty() && sim.cities().isEmpty(),
                "撤回后模拟核心应无王国无城，实际王国 " + sim.polities().size() + " 城 " + sim.cities().size());
        check(sim.polity(oldPolityId) == null && sim.city(oldCityId) == null, "旧王国/旧城应已清掉");
        check(sim.playerPolityId(a.getUUID().toString()) == 0, "撤回后玩家绑定应清掉");
        check(CityBuilder.placedOf(server, oldCityId) == 0,
                "撤回后旧城方块记录应清掉，实际剩 " + CityBuilder.placedOf(server, oldCityId));

        int mismatched = 0;
        for (var entry : origin.entrySet()) {
            var pos = net.minecraft.core.BlockPos.of(entry.getKey());
            if (!sandbox.getBlockState(pos).equals(entry.getValue())) {
                mismatched++;
            }
        }
        check(mismatched == 0, "撤回后旧城方块应全部还原，未还原 " + mismatched + "/" + origin.size());
        LOGGER.info("[worldbox-gametest] item325 撤回还原：城 #{} 铺了 {} 格，核对 {} 格，未还原 {}",
                oldCityId, blocks, origin.size(), mismatched);

        GameService.Outcome bPlaced = GameService.placePlayer(b, spotB[0], spotB[1]);
        check(bPlaced.ok(), "B 落子应成功，实际：" + bPlaced.message());
        check(session.hasPlaced(b.getUUID()), "B 落子后应算已投");
        check(GameService.state(server).phase() == GamePhase.PLACING, "只有 B 落子时应仍 PLACING");

        int[] spotA2 = settleableSpot(server, sim, spotA[0], spotA[1], spotB);
        GameService.Outcome again = GameService.placePlayer(a, spotA2[0], spotA2[1]);
        check(again.ok(), "A 撤回后重新落子应成功，实际：" + again.message());
        check(session.hasPlaced(a.getUUID()), "重选后 A 应再次算已投");
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "两人都落定后应自动 RUNNING，实际：" + GameService.state(server).phase());
        check(sim.polities().size() == 2 && sim.cities().size() == 2,
                "重选后应正好两个王国两座城，实际 " + sim.polities().size() + "/" + sim.cities().size());

        GameService.Outcome late = GameService.withdrawPlayer(a);
        check(!late.ok(), "开跑后撤回应被拒，实际：" + late.message());
        check(sim.polities().size() == 2 && sim.cities().size() == 2, "被拒后不应改动王国/城");

        cleanup(server, false);
        pass("game_withdraw_own_placement_then_replace");
        helper.succeed();
    }

    /** G125：end → next 后回到 PLACING、天数归零、旧城清空、地形与上一局不同、种子换了。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g125")
    public static void game_next_rebuilds_and_back_to_placing(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);
        GameService.setParticipantsForTesting(server, List.of());
        FakeSource op = fakeSource(server, sandbox, 4, false);

        run(server, op, "worldbox game start");
        SimControl before = SimHost.control(server);
        check(before.polities().isEmpty(), "空局开局时不该有王国");
        long seedBefore = GameService.state(server).roundSeed();
        int[] heightsBefore = sampleHeights(sandbox, before.size());
        run(server, op, "worldbox game end");

        String out = run(server, op, "worldbox game next");
        check(out.contains("已重置天数和王国"), "next 应回「已重置天数和王国」，实际：" + out);
        check(out.contains("进入选点阶段"), "next 应回到选点阶段，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "next 后应在 PLACING，实际：" + GameService.state(server).phase());

        SimControl after = SimHost.control(server);
        check(after.day() == 0, "新一局天数应归零，实际：" + after.day());
        check(after.polities().isEmpty(), "旧城应全没了，实际：" + after.polities().size());
        long seedAfter = GameService.state(server).roundSeed();
        check(seedAfter != seedBefore, "随机模式下 next 应换种子，前 " + seedBefore + " 后 " + seedAfter);
        check(GameService.state(server).rules().worldSeed() == seedAfter,
                "随机掷出的种子应写回规则，方便 status 看，实际规则 " + GameService.state(server).rules().worldSeed());
        ServerLevel rebuilt = SandboxLevels.level(server);
        check(rebuilt != null, "重建后沙盘维度应还在");
        int[] heightsAfter = sampleHeights(rebuilt, after.size());
        check(!java.util.Arrays.equals(heightsBefore, heightsAfter),
                "换种子后地形高度图应有差异（采样 " + heightsBefore.length + " 点）");

        cleanup(server, true);
        pass("game_next_rebuilds_and_back_to_placing");
        helper.succeed();
    }

    // ------------------------------------------------------------ G126

    /** G126：RUNNING 中 next 被拒。 */
    @GameTest(template = "empty", timeoutTicks = 900, batch = "g126")
    public static void game_next_rejects_while_running(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);
        FakeSource op = fakeSource(server, sandbox, 4, false);

        run(server, op, "worldbox game start");
        GameService.beginRunning(server);
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "beginRunning 后应在 RUNNING，实际：" + GameService.state(server).phase());

        GameService.Outcome outcome = GameService.next(server);
        check(!outcome.ok(), "RUNNING 中 next 应失败，实际：" + outcome.message());
        check(outcome.message().contains("只有已结束的对局才能开下一局"),
                "应回「只有已结束的对局才能开下一局」，实际：" + outcome.message());
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "被拒后阶段应不变，实际：" + GameService.state(server).phase());

        cleanup(server, false);
        pass("game_next_rejects_while_running");
        helper.succeed();
    }

    // ------------------------------------------------------------ Item 327

    /**
     * Item 327：RUNNING 下敲 {@code /worldbox game next} 必须当场给一句能照做的提示。
     *
     * <p>钉的是「不许静默无反应」：以前这条命令回的是「只有已结束的对局才能开下一局」，
     * 只说不行、不说怎么办，玩家想重开只能绕去设置界面点「清空重来」（那会连存档一起清）。
     * 提示走语言键 {@code worldbox.game.next.running}；服务端的语言表不一定加载到模组那份，
     * 所以「翻出来的字」和「原样打出来的键名」两种都算有回执。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 900, batch = "item327")
    public static void game_next_while_running_answers_with_hint(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);
        FakeSource op = fakeSource(server, sandbox, 4, false);

        run(server, op, "worldbox game start");
        GameService.beginRunning(server);
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "开跑后应在 RUNNING，实际：" + GameService.state(server).phase());
        int roundBefore = GameService.state(server).round();

        String out = run(server, op, "worldbox game next");
        check(!out.isBlank(), "RUNNING 下 next 必须有回执，实际一个字都没有（静默无反应）");
        check(out.contains("/worldbox game end") || out.contains("worldbox.game.next.running"),
                "提示要说清楚先 game end 再 game next，实际：" + out);
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "被拒后阶段应仍是 RUNNING，实际：" + GameService.state(server).phase());
        check(GameService.state(server).round() == roundBefore,
                "被拒后局号不该变，前 " + roundBefore + " 后 " + GameService.state(server).round());

        cleanup(server, false);
        pass("game_next_while_running_answers_with_hint");
        helper.succeed();
    }

    // ------------------------------------------------------------ G127

    /** G127：wildAiPolities=2 开跑后多两个野生王国；=0 一个都不多。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g127")
    public static void game_wild_ai_spawns_per_rule(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        freshGame(server);
        GameService.setParticipantsForTesting(server, List.of());
        FakeSource op = fakeSource(server, sandboxLevel(helper), 4, false);

        GameService.setRule(server, "settleMinDistance", "16");
        GameService.setRule(server, "wildAiPolities", "2");
        run(server, op, "worldbox game start");
        SimControl sim = SimHost.control(server);
        check(sim.polities().isEmpty(), "开局前不该有王国（空局）");
        GameService.beginRunning(server);
        check(sim.polities().size() == 2,
                "wildAiPolities=2 时开跑后应多两个野生王国，实际：" + sim.polities().size());
        for (var polity : sim.polities()) {
            check(polity.playerUuid == null || polity.playerUuid.isBlank(),
                    "野生 AI 王国不应挂玩家 UUID，实际：" + polity.playerUuid);
        }

        cleanup(server, false);

        // 第二段：=0 时一个都不多。
        freshGame(server);
        GameService.setParticipantsForTesting(server, List.of());
        FakeSource op2 = fakeSource(server, sandboxLevel(helper), 4, false);
        GameService.setRule(server, "settleMinDistance", "16");
        GameService.setRule(server, "wildAiPolities", "0");
        run(server, op2, "worldbox game start");
        SimControl sim2 = SimHost.control(server);
        GameService.beginRunning(server);
        check(sim2.polities().isEmpty(),
                "wildAiPolities=0 时一个野生王国都不该有，实际：" + sim2.polities().size());

        cleanup(server, false);
        pass("game_wild_ai_spawns_per_rule");
        helper.succeed();
    }

    // ------------------------------------------------------------ 默认档

    /**
     * 默认档「一上手就有戏」：一条规则都不改，直接开一局，默认值真的落到模拟层——
     * 野外部落 3（空局开跑撒出三个野生王国）、全局速度 1×、上帝工具开。
     *
     * <p>方法名里的 four 是历史（当时默认 4×，Item 312 起默认 1×）；名字不动，门禁 grep 还在。</p>
     *
     * <p>只钉默认值与「范围没被顺手收窄」，不看界面；界面那侧另有单测管。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g512")
    public static void defaults_are_three_true_four(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        freshGame(server);
        GameService.setParticipantsForTesting(server, List.of());
        FakeSource op = fakeSource(server, sandboxLevel(helper), 4, false);

        GameRules rules = GameService.state(server).rules();
        check(rules.wildAiPolities() == 3, "默认野外部落应是 3，实际：" + rules.wildAiPolities());
        check(rules.godToolsEnabled(), "默认上帝工具应是开，实际：" + rules.godToolsEnabled());
        check(rules.globalSpeed() == 1, "默认全局速度应是 1（Item 312），实际：" + rules.globalSpeed());
        // 范围不许跟着收窄：改默认值不等于改规则区间。
        check(GameRules.WILD_AI_POLITIES_MIN == 0 && GameRules.WILD_AI_POLITIES_MAX == 8,
                "野外部落范围应仍是 0~8，实际：" + GameRules.WILD_AI_POLITIES_MIN
                        + "~" + GameRules.WILD_AI_POLITIES_MAX);

        // 把城距压小一点，让 1024 的棋盘稳稳放得下三个野生王国（默认 100 在本测试世界里也能放，
        // 但换成小间距不会因为地形水多而漏放，测的仍然是「默认 3 个」这件事）。
        GameService.setRule(server, "settleMinDistance", "16");
        run(server, op, "worldbox game start");
        SimControl sim = SimHost.control(server);
        GameService.beginRunning(server);

        check(sim.speed() == 1, "开跑后模拟速度应是 1×，实际：" + sim.speed());
        check(sim.polities().size() == 3,
                "空局按默认档开跑应撒出三个野生王国，实际：" + sim.polities().size());

        cleanup(server, false);
        pass("defaults_are_three_true_four");
        helper.succeed();
    }

    // ------------------------------------------------------------ G128

    /** G128：指令与客户端 payload 走同一服务端入口；status 含选点进度与种子。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g128")
    public static void game_place_command_and_click_payload(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);

        ServerPlayer a = detachedPlayer(server, sandbox, "g128-a");
        ServerPlayer b = detachedPlayer(server, sandbox, "g128-b");
        GameService.setParticipantsForTesting(server, List.of(a, b));
        run(server, fakeSource(server, sandbox, 4, false), "worldbox game start");

        SimControl sim = SimHost.control(server);
        int[] spotA = settleableSpot(server, sim, sim.size() / 4, sim.size() / 4, null);
        int[] spotB = settleableSpot(server, sim, sim.size() * 3 / 4, sim.size() * 3 / 4, spotA);

        // 指令通道：以真玩家身份跑 /worldbox game place <x> <z>。
        server.getCommands().performPrefixedCommand(a.createCommandSourceStack(),
                "worldbox game place " + spotA[0] + " " + spotA[1]);
        check(GameService.placedCount(server) == 1,
                "指令落子后应算一个人选过，实际：" + GameService.placedCount(server));
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "一个人选完应仍 PLACING，实际：" + GameService.state(server).phase());

        String status = GameService.status(server);
        check(status.contains("已选 1/2"), "status 应含「已选 1/2」，实际：" + status);
        check(status.contains("种子"), "status 应含「种子」，实际：" + status);

        // 点击通道：payload 解析后走的也是 GameService.placePlayer。
        GameService.Outcome click = GameService.placeFromClient(b, spotB[0], spotB[1], "g128-b");
        check(click.ok(), "客户端通道落子应成功，实际：" + click.message());
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "两人都选完应自动 RUNNING，实际：" + GameService.state(server).phase());

        cleanup(server, false);
        pass("game_place_command_and_click_payload");
        helper.succeed();
    }

    // ------------------------------------------------------------ G129

    /** G129：非 op 非 god 的真人玩家执行 game start 被拒。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g129")
    public static void game_start_requires_op_or_god(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);

        ServerPlayer player = detachedPlayer(server, sandbox, "g129-player");
        server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), "worldbox game start");
        check(GameService.state(server).phase() == GamePhase.IDLE,
                "非 op 非 god 玩家的 game start 应被拒（阶段仍 IDLE），实际：" + GameService.state(server).phase());

        cleanup(server, false);
        pass("game_start_requires_op_or_god");
        helper.succeed();
    }

    // ------------------------------------------------------------ G257

    /**
     * G257：干净流程开局 —— {@code game start} 把玩家切成旁观者看棋盘，玩家自己落子后
     * 阶段得自己进 RUNNING（不许靠 {@code /gamemode} 绕）。
     *
     * <p>回归的是「按当前 gamemode 现算参与者」那个坑：开局时所有人都被切成旁观者，现算就一个
     * 参与者都不剩，{@code allPlaced} 恒为 false，落完子永远停在选点阶段。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 900, batch = "g257")
    public static void game_start_then_place_enters_running(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        ServerPlayer player = detachedPlayer(server, sandbox, "g257-player");
        GameService.setParticipantsForTesting(server, List.of(player));
        GameService.setRule(server, "settleMinDistance", "16");

        GameService.Outcome started = GameService.start(server);
        check(started.ok(), "game start 应成功，实际：" + started.message());
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "开局后应进 PLACING，实际：" + GameService.state(server).phase());
        check(GameService.state(server).participants().contains(player.getUUID().toString()),
                "开局时应把参与者 UUID 拍进快照，实际：" + GameService.state(server).participants());
        check(GameService.participants(server).contains(player),
                "旁观化之后快照名单里仍应有这位玩家，实际：" + GameService.participants(server).size() + " 人");
        check(player.gameMode.getGameModeForPlayer() == GameType.SPECTATOR,
                "开局应把玩家切成旁观者看棋盘，实际：" + player.gameMode.getGameModeForPlayer());

        // 玩家自己再改一次模式：名单不能跟着变（gamemode 是玩家能随手改的东西，不能当身份用）。
        player.setGameMode(GameType.CREATIVE);
        check(GameService.participants(server).contains(player),
                "改 gamemode 不该把人从本局名单里踢掉");

        int[] spot = settleableSpot(server, sim, sim.size() / 2, sim.size() / 2, null);
        GameService.Outcome placed = GameService.placePlayer(player, spot[0], spot[1]);
        check(placed.ok(), "落子应成功，实际：" + placed.message());
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "全员落子后应自动进 RUNNING，实际：" + GameService.state(server).phase());
        check(player.gameMode.getGameModeForPlayer() != GameType.SPECTATOR,
                "开跑后应把游戏模式还回来，实际：" + player.gameMode.getGameModeForPlayer());

        cleanup(server, false);
        pass("game_start_then_place_enters_running");
        helper.succeed();
    }

    // ------------------------------------------------------------ 工具

    private static SimControl freshGame(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimControl sim = SimHost.startEmpty(server);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        return SimHost.control(server);
    }

    /** 把棋盘恢复成自动开局 + IDLE，避免影响同一服务器上后面的既有 GameTest。 */
    private static void cleanup(MinecraftServer server, boolean rebuiltTerrain) {
        CityBuilder.clearAll(server);
        if (rebuiltTerrain) {
            // 本用例换过地形：把沙盘按世界种子重建回来，别让后面的用例看到一张陌生地图。
            SandboxLevels.rebuild(server, server.getWorldData().worldGenOptions().seed());
        }
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            throw new AssertionError("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return sandbox;
    }

    /**
     * 造一个「脱离玩家列表」的真 ServerPlayer：只挂内存连接，不调 placeNewPlayer。
     *
     * <p>不能走 {@code helper.makeMockServerPlayerInLevel()}：它进 placeNewPlayer 会触发
     * PlayerLoggedInEvent，dev 环境里的 yumoai 会借这个事件推自定义 payload，伪造连接的协议协商
     * 没做过，NeoForge 直接抛 {@code UnsupportedOperationException: Payload yumoai:node_query
     * may not be sent to the client!}。这里只建对象、挂 listener。</p>
     */
    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }

    /** 生产侧判可建的同一份栅格：真实沙盘维度的高度图（{@link SetupService#gridOf}）。 */
    private static SetupSites.Grid terrainGrid(MinecraftServer server, SimControl sim) {
        SetupSites.Grid grid = SetupService.gridOf(server, sim);
        if (grid == null) {
            throw new AssertionError("真实沙盘高度图不可用，算不出可建栅格");
        }
        return grid;
    }

    /**
     * 从 (cx,cz) 往外螺旋找第一个可建点；{@code avoid} 非空时还要跟它拉开新城间距。
     *
     * <p>判可建必须用 {@link SetupService#gridOf} 的栅格，不能用 {@code sim.isSettleable}：
     * 后者按精确格子判，而 {@code SetupService.placeTribe} 是按 8 格采样格的格点判
     * （{@link SetupSites#classify} 只看格点那一列）。512 档两者会在同一片水边给出不同答案，
     * 测试选中的点会被生产侧以「不可建立：水里」拒掉。</p>
     */
    private static int[] settleableSpot(MinecraftServer server, SimControl sim, int cx, int cz, int[] avoid) {
        int size = sim.size();
        int minDistance = sim.settleMinDistance();
        SetupSites.Grid grid = terrainGrid(server, sim);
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
                    // placeTribe 先按栅格拦，随后 foundCity 还会按模拟核心的精确地形再拦一次；
                    // 两边都点头才算真的能落子。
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

    /** 找一个建不了城的格子（水 / 陡坡；实在没有就退而求其次找离城太近的）。 */
    private static int[] unbuildableSpot(MinecraftServer server, SimControl sim) {
        int size = sim.size();
        SetupSites.Grid grid = terrainGrid(server, sim);
        for (int x = 4; x < size - 4; x += 8) {
            for (int z = 4; z < size - 4; z += 8) {
                SetupSites.Reason reason = grid.reasonAt(x, z);
                if (reason == SetupSites.Reason.WATER || reason == SetupSites.Reason.TOO_STEEP) {
                    return new int[] { x, z };
                }
            }
        }
        for (int x = 4; x < size - 4; x += 8) {
            for (int z = 4; z < size - 4; z += 8) {
                if (grid.reasonAt(x, z) != SetupSites.Reason.OK) {
                    return new int[] { x, z };
                }
            }
        }
        throw new AssertionError("棋盘上找不到建不了城的格子，size=" + size);
    }

    private static long distanceSq(int ax, int az, int bx, int bz) {
        long dx = ax - bx;
        long dz = az - bz;
        return dx * dx + dz * dz;
    }

    /** 沿对角线等距采 64 个格子的地面高度，用来对比两局地形是不是同一张。 */
    private static int[] sampleHeights(ServerLevel sandbox, int size) {
        SandboxHeightmap map;
        try {
            map = SandboxHeightmapFactory.build(sandbox, size, SandboxParams.get().seaLevel());
        } catch (RuntimeException e) {
            throw new AssertionError("采高度图失败：" + e);
        }
        int[] heights = new int[64];
        for (int i = 0; i < heights.length; i++) {
            int x = (int) ((long) (i + 1) * (size - 1) / (heights.length + 1));
            int z = (int) ((long) (i + 1) * (size - 1) / (heights.length + 1));
            x = Math.max(0, Math.min(size - 1, x + i % 7));
            z = Math.max(0, Math.min(size - 1, z + (i * 3) % 11));
            heights[i] = map.topSolidAt(x, z);
        }
        return heights;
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

    private static FakeSource playerSource(MinecraftServer server, ServerLevel level, ServerPlayer player,
                                           int permission) {
        Recorder recorder = new Recorder();
        CommandSourceStack stack = new CommandSourceStack(recorder, Vec3.ZERO, Vec2.ZERO, level, permission,
                "gametest", Component.literal("gametest"), server, player);
        return new FakeSource(stack, recorder);
    }

    /**
     * 预热落点周边的区块（同步 getChunk，再泵一遍区块管线）。#297 之后 drain 不再同步生成区块，
     * 冷区块会让 placePlayer 内部的 flush 一格都铺不出来；断言依赖「落子即有方块」的用例，
     * 落子前先把落点 ±32 格（约 5×5 区块）的区块拉起来。与 CityPlateGameTest 的预热同款思路。
     */
    private static void warmChunksAround(ServerLevel sandbox, int x, int z) {
        int fromX = (x - 32) >> 4;
        int toX = (x + 32) >> 4;
        int fromZ = (z - 32) >> 4;
        int toZ = (z + 32) >> 4;
        for (int cz = fromZ; cz <= toZ; cz++) {
            for (int cx = fromX; cx <= toX; cx++) {
                sandbox.getChunk(cx, cz);
            }
        }
        pumpChunks(sandbox);
    }

    /** 泵区块管线（与 CityPlateGameTest#pumpChunks 同款）：tick 一次 + 排空主线程排队任务。 */
    private static void pumpChunks(ServerLevel level) {
        level.getChunkSource().tick(() -> true, true);
        int guard = 0;
        while (level.getChunkSource().pollTask() && guard++ < 100_000) {
            // 排空主线程排队任务
        }
    }

    /**
     * 等这座城真正铺出方块：泵区块管线 + tick + flush 轮询，直到 placedOf > 0。
     * #297 之后 drain 非阻塞，区块冷的时候 placePlayer 内部的 flush 会铺 0 格就返回
     * （日志「排空 0 格后队列还剩 N 格（区块未就绪）」），方块要等后台管线生成区块后才落笔。
     * 带轮数 guard 防死循环；一格没铺时让出 1ms 时间片（与 CityBuildGameTest 同款）。
     */
    private static void waitUntilPlaced(MinecraftServer server, ServerLevel sandbox, SimControl sim, int cityId) {
        for (int i = 0; i < 2000; i++) {
            if (CityBuilder.placedOf(server, cityId) > 0) {
                return;
            }
            pumpChunks(sandbox);
            CityBuilder.tick(server, sandbox, sim);
            CityBuilder.flush(server, 64);
            try {
                Thread.sleep(1L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            }
        }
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
