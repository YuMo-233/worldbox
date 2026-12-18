package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.god.SculptPlan;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SimWorldProbe;
import com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid;

/**
 * Item 435：环境危害语义的显式规则表与修复判据。
 *
 * <p>包含 Item 430 报告里两条原本判红的复现（{@code pathfinding_should_avoid_lava} /
 * {@code lava_should_kill_residents_in_sim}，判据原文未改松，只给 {@code ResidentBrain}
 * 补齐当前 API 的第 6 个参数 boardSize），以及规则表字段、寻路绕行各类危险格、
 * 无路可走返回空路径、日结非致命伤害累积与致死反馈的断言。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class Item435EnvironmentRulesGameTest {

    private static final int SPOT_STEP = 8;

    /** 435 规则表：危险格种类、避让半径、寻路阻断、致死与日结伤害都是显式可断言的字段。 */
    @GameTest(template = "empty", timeoutTicks = 200, batch = "item435_rules")
    public static void hazard_rules_table_is_explicit(GameTestHelper helper) {
        GameTestSupport.check(SimHazardRules.Kind.LAVA.blocksPath(), "岩浆必须阻断寻路");
        GameTestSupport.check(SimHazardRules.Kind.LAVA.avoidRadius() == 3, "岩浆避让半径应为 3 格");
        GameTestSupport.check(SimHazardRules.Kind.LAVA.lethal(), "碰到岩浆应致死");
        GameTestSupport.check(SimHazardRules.Kind.FIRE.blocksPath(), "火应阻断寻路");
        GameTestSupport.check(!SimHazardRules.Kind.FIRE.lethal()
                && SimHazardRules.Kind.FIRE.dailyDamage() > 0.0f, "火应持续扣模拟血而不是瞬间致死");
        GameTestSupport.check(SimHazardRules.Kind.WATER.blocksPath()
                && SimHazardRules.Kind.WATER.dailyDamage() > 0.0f, "溺水应有独立规则与伤害");
        GameTestSupport.check(SimHazardRules.Kind.CLIFF.blocksPath()
                && SimHazardRules.CLIFF_DROP == 4, "悬崖应按固定落差阻断寻路");
        GameTestSupport.check(SimHazardRules.Kind.TNT.lethal(), "TNT 爆炸应致死");
        GameTestSupport.check(SimHazardRules.Kind.ENDER_DRAGON.lethal(), "末影龙破坏应致死");
        GameTestSupport.check(SimHazardRules.Kind.WITHER.lethal(), "凋零破坏应致死");
        GameTestSupport.check(SimHazardRules.forDamageCause("lava") == SimHazardRules.Kind.LAVA,
                "原版伤害 lava 应映射到 LAVA");
        GameTestSupport.check(SimHazardRules.forDamageCause("on_fire") == SimHazardRules.Kind.FIRE,
                "原版伤害 on_fire 应映射到 FIRE");
        GameTestSupport.check(SimHazardRules.forDamageCause("drown") == SimHazardRules.Kind.WATER,
                "原版伤害 drown 应映射到 WATER");
        GameTestSupport.check(SimHazardRules.forDamageCause("fall") == SimHazardRules.Kind.CLIFF,
                "原版伤害 fall 应映射到 CLIFF");
        GameTestSupport.check(SimHazardRules.forDamageCause("wither") == SimHazardRules.Kind.WITHER,
                "原版伤害 wither 应映射到 WITHER");
        GameTestSupport.check(SimHazardRules.forDamageCause("player_attack") == SimHazardRules.Kind.SAFE,
                "玩家攻击不属于环境危害");
        GameTestSupport.check(SimHazardRules.hitDamage(SimHazardRules.Kind.LAVA)
                >= SimHazardRules.RESIDENT_ENV_HEALTH, "岩浆命中伤害应足以致死");
        helper.succeed();
    }

    /** 435 寻路：岩浆/火/水/悬崖都要绕开；无路可走时返回空列表而不是穿过去。 */
    @GameTest(template = "empty", timeoutTicks = 200, batch = "item435_path")
    public static void path_grid_detours_hazards_and_reports_unreachable(GameTestHelper helper) {
        // 岩浆、火、深水：同一格局、各自规则表的避让半径必须生效。
        for (SimHazardRules.Kind kind : List.of(SimHazardRules.Kind.LAVA,
                SimHazardRules.Kind.FIRE, SimHazardRules.Kind.WATER)) {
            SimPathGrid grid = SimPathGrid.boardDomain(32, singleCellHazard(kind, 10, 10));
            List<SimPathGrid.Point> path = grid.find(3.5, 10.5, 17.5, 10.5);
            GameTestSupport.check(!path.isEmpty(), kind.label() + " 单格不应把整张图堵死");
            for (SimPathGrid.Point p : path) {
                int gx = (int) Math.floor(p.x());
                int gz = (int) Math.floor(p.z());
                int distance = Math.max(Math.abs(gx - 10), Math.abs(gz - 10));
                GameTestSupport.check(distance > kind.avoidRadius(),
                        kind.label() + " 路径踩进了避让半径：点 (" + gx + "," + gz + ")");
            }
        }

        // 悬崖：一条 4 格落差带，路径不能从带上跨过去。
        SimWorldProbe cliffProbe = new SimWorldProbe() {
            @Override
            public SimHazardRules.Kind hazardAt(int blockX, int blockZ) {
                return SimHazardRules.Kind.SAFE;
            }

            @Override
            public int surfaceY(int blockX, int blockZ) {
                return blockX == 10 && blockZ >= 9 && blockZ <= 11 ? 60 : 64;
            }
        };
        List<SimPathGrid.Point> cliffPath = SimPathGrid.boardDomain(32, cliffProbe)
                .find(3.5, 10.5, 17.5, 10.5);
        GameTestSupport.check(!cliffPath.isEmpty(), "悬崖带应可绕行，不应完全无解");
        for (SimPathGrid.Point p : cliffPath) {
            int gx = (int) Math.floor(p.x());
            int gz = (int) Math.floor(p.z());
            if (gx >= 9 && gx <= 11) {
                GameTestSupport.check(gz <= 7 || gz >= 13,
                        "路径跨过了 4 格落差悬崖：点 (" + gx + "," + gz + ")");
            }
        }

        // 无路可走：整条棋盘宽的岩浆墙，返回空列表（调用方按放弃处理）。
        SimWorldProbe wall = new SimWorldProbe() {
            @Override
            public SimHazardRules.Kind hazardAt(int blockX, int blockZ) {
                return blockX == 20 ? SimHazardRules.Kind.LAVA : SimHazardRules.Kind.SAFE;
            }

            @Override
            public int surfaceY(int blockX, int blockZ) {
                return 64;
            }
        };
        List<SimPathGrid.Point> blocked = SimPathGrid.boardDomain(40, wall).find(3.5, 10.5, 35.5, 10.5);
        GameTestSupport.check(blocked.isEmpty(), "被岩浆墙隔断时应返回空路径，实际 " + blocked.size() + " 点");
        // 终点就在危险格里：同样直接判无解。
        List<SimPathGrid.Point> intoLava = SimPathGrid.boardDomain(32, singleCellHazard(
                SimHazardRules.Kind.LAVA, 10, 10)).find(3.5, 10.5, 10.5, 10.5);
        GameTestSupport.check(intoLava.isEmpty(), "终点在岩浆里应返回空路径");
        helper.succeed();
    }

    /** 435 日结：岩浆直接致死并产生事件反馈；火按天扣血，先伤后死。 */
    @GameTest(template = "empty", timeoutTicks = 200, batch = "item435_hazard_sim")
    public static void daily_hazard_rules_damage_and_kill(GameTestHelper helper) {
        SimWorldProbe allLava = new SimWorldProbe() {
            @Override
            public SimHazardRules.Kind hazardAt(int blockX, int blockZ) {
                return SimHazardRules.Kind.LAVA;
            }

            @Override
            public int surfaceY(int blockX, int blockZ) {
                return 64;
            }
        };
        SimControl lavaSim = SimHost.detachedSandbox(4351L, 64, SimTerrain.allLand(), allLava);
        int lavaPolity = lavaSim.foundPolity("岩浆试验国", 0xFFFF6600);
        int lavaCity = lavaSim.foundCityForce(lavaPolity, 32, 32, 20, "岩浆城");
        int lavaBefore = lavaSim.residentCount();
        GameTestSupport.check(lavaBefore > 0, "岩浆城应刷出居民");
        lavaSim.tick();
        int lavaAfter = lavaSim.residentCount();
        GameTestSupport.check(lavaAfter < lavaBefore,
                "居民站在岩浆里一天后应死亡：" + lavaBefore + " -> " + lavaAfter);
        boolean hazardEvent = false;
        for (SimEvent event : lavaSim.recentEvents(40)) {
            if (event.kind() == SimEventKind.ENVIRONMENT_HAZARD) {
                hazardEvent = true;
                break;
            }
        }
        GameTestSupport.check(hazardEvent, "环境危害致死应往事件日志写 ENVIRONMENT_HAZARD 反馈");

        SimWorldProbe allFire = new SimWorldProbe() {
            @Override
            public SimHazardRules.Kind hazardAt(int blockX, int blockZ) {
                return SimHazardRules.Kind.FIRE;
            }

            @Override
            public int surfaceY(int blockX, int blockZ) {
                return 64;
            }
        };
        SimControl fireSim = SimHost.detachedSandbox(4352L, 64, SimTerrain.allLand(), allFire);
        int firePolity = fireSim.foundPolity("火焰试验国", 0xFFFF9933);
        int fireCity = fireSim.foundCityForce(firePolity, 32, 32, 20, "火焰城");
        List<Integer> original = ids(fireSim.residentsOf(fireCity));
        GameTestSupport.check(!original.isEmpty(), "火焰城应刷出居民");
        fireSim.tick();
        GameTestSupport.check(stillPresent(fireSim.residentsOf(fireCity), original),
                "火一天只扣 5 点，居民不应第一天就全死");
        for (int i = 0; i < 3; i++) {
            fireSim.tick();
        }
        GameTestSupport.check(!stillPresent(fireSim.residentsOf(fireCity), original),
                "火连续烧 4 天（20 血 / 每天 5）应把原先的居民全部烧死");
        helper.succeed();
    }

    /**
     * 430 原判据（原文未改松）：寻路路径不能穿过岩浆墙。
     * 只把 ResidentBrain 构造补上当前 API 要求的第 6 个参数 boardSize。
     */
    @GameTest(template = "empty", timeoutTicks = 800, batch = "item430_lava_path")
    public static void pathfinding_should_avoid_lava(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimControl sim = SimHost.control(server);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 6);
        int cx = spot[0], cz = spot[1];
        int wallY = surfaceY(sandbox, cx, cz);
        for (int dz = -3; dz <= 3; dz++) {
            sandbox.setBlock(new BlockPos(cx, wallY + dz, cz), Blocks.LAVA.defaultBlockState(), 2);
        }

        SimControl.ResidentBrain brain = new SimControl.ResidentBrain(20, 40, 6, 20, 40,
                SandboxParams.get().size());
        List<SimControl.Point> path = brain.findPath(cx - 6, cz, cx + 6, cz);
        GameTestSupport.logLine("岩浆寻路", "路径点数 " + path.size());
        GameTestSupport.check(!path.isEmpty(), "寻路直接返回空，测不出绕不绕岩浆");

        boolean crossesLava = false;
        for (SimControl.Point pt : path) {
            if (Math.round(pt.x()) == cx && Math.abs(pt.z() - cz) <= 3) {
                crossesLava = true;
                break;
            }
        }
        cleanup(server);
        GameTestSupport.check(!crossesLava,
                "寻路路径直接穿过岩浆墙（x=" + cx + " 那一列），SimPathGrid 默认全通，435 要求的「寻路避开岩浆」不成立");
        helper.succeed();
    }

    /** 430 原判据（原文未改松）：岩浆铺满居民城并推进 3 天，名册人数必须下降。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "item430_lava_kill")
    public static void lava_should_kill_residents_in_sim(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        prepare(server);
        SimControl sim = SimHost.control(server);

        int[] spot = flatPad(sandbox, SandboxHeightmapSender.map(sandbox), 6);
        int polity = sim.foundPolity("岩浆试验国", 0xFFFF6600);
        sim.foundCityForce(polity, spot[0], spot[1], 20, "岩浆城");
        sim.setSpeed(0);
        int before = sim.residentCount();
        GameTestSupport.check(before > 0, "城里没居民，测不了岩浆烧人");

        int laid = 0;
        for (int dz = -8; dz <= 8; dz++) {
            for (int dx = -8; dx <= 8; dx++) {
                if (dx * dx + dz * dz > 64) continue;
                int x = spot[0] + dx, z = spot[1] + dz;
                int y = surfaceY(sandbox, x, z);
                sandbox.setBlock(new BlockPos(x, y, z), Blocks.LAVA.defaultBlockState(), 2);
                laid++;
            }
        }
        GameTestSupport.logLine("岩浆-铺设", "铺了 " + laid + " 格，居民 " + before + " 人");

        for (int day = 0; day < 3; day++) {
            SimHost.advance(server, 1);
        }
        int after = sim.residentCount();
        cleanup(server);
        GameTestSupport.check(after < before,
                "岩浆铺满居民城并推进 3 天，居民数没降（" + before + " -> " + after + "）——模拟层不读方块，435 要求的「人进岩浆该烧死」没被建模");
        helper.succeed();
    }

    private static SimWorldProbe singleCellHazard(SimHazardRules.Kind kind, int hx, int hz) {
        return new SimWorldProbe() {
            @Override
            public SimHazardRules.Kind hazardAt(int blockX, int blockZ) {
                return blockX == hx && blockZ == hz ? kind : SimHazardRules.Kind.SAFE;
            }

            @Override
            public int surfaceY(int blockX, int blockZ) {
                return 64;
            }
        };
    }

    private static List<Integer> ids(List<Resident> residents) {
        List<Integer> out = new ArrayList<>(residents.size());
        for (Resident resident : residents) {
            out.add(resident.id);
        }
        return out;
    }

    private static boolean stillPresent(List<Resident> residents, List<Integer> ids) {
        for (Resident resident : residents) {
            if (ids.contains(resident.id)) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- 430 复现测试的夹具（原样）

    private static void prepare(MinecraftServer server) {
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

    private static void cleanup(MinecraftServer server) {
        CityBuilder.clearAll(server);
        CityBuilder.forceActive(server, false);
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

    private static int surfaceY(ServerLevel sandbox, double x, double z) {
        return SandboxHeightmapSender.map(sandbox).topSolidAt((int) Math.round(x), (int) Math.round(z));
    }

    private static int[] flatPad(ServerLevel sandbox, SandboxHeightmap map, int radius) {
        MinecraftServer server = sandbox.getServer();
        for (int i = 0; i < 200 && SculptService.pending(server) > 0; i++) {
            SculptService.flush(server, 1);
        }
        for (int r = radius; r >= 3; r--) {
            int[] spot = tryFlatPad(sandbox, map, r);
            if (spot != null) {
                return spot;
            }
        }
        throw new AssertionError("造不出半径 " + radius + "（回退到 3）的平地，size=" + SandboxParams.get().size());
    }

    private static int[] tryFlatPad(ServerLevel sandbox, SandboxHeightmap map, int radius) {
        int size = SandboxParams.get().size();
        int minTop = GodTools.minSurfaceY();
        int maxTop = GodTools.maxSurfaceY();
        int margin = radius + 4;
        MinecraftServer server = sandbox.getServer();
        for (int z = margin; z < size - margin; z += SPOT_STEP) {
            for (int x = margin; x < size - margin; x += SPOT_STEP) {
                int base = map.topSolidAt(x, z);
                if (base < minTop + 12 || base > maxTop - 12) continue;
                if (!solidDry(sandbox, x, z, base)) continue;
                SculptService.Submission submission = SculptService.submit(server.createCommandSourceStack(),
                        x, z, radius + 2, SculptPlan.Mode.FLATTEN, 0);
                if (!submission.ok()) continue;
                for (int i = 0; i < 128 && SculptService.pending(server) > 0; i++) {
                    SculptService.flush(server, 1);
                }
                if (flatEnough(sandbox, SandboxHeightmapSender.map(sandbox), x, z, radius, minTop, maxTop)) {
                    return new int[] {x, z};
                }
            }
        }
        return null;
    }

    private static boolean flatEnough(ServerLevel sandbox, SandboxHeightmap map, int cx, int cz,
                                      int radius, int minTop, int maxTop) {
        int base = map.topSolidAt(cx, cz);
        if (base < minTop + 8 || base > maxTop - 12) return false;
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz > radius * radius) continue;
                if (map.topSolidAt(cx + dx, cz + dz) != base) return false;
                BlockPos pos = new BlockPos(cx + dx, base, cz + dz);
                BlockState state = sandbox.getBlockState(pos);
                if (!state.isSolid() || state.liquid()) return false;
                if (!sandbox.getBlockState(pos.above()).isAir()) return false;
            }
        }
        return true;
    }

    private static boolean solidDry(ServerLevel sandbox, int x, int z, int base) {
        BlockState state = sandbox.getBlockState(new BlockPos(x, base, z));
        return state.isSolid() && !state.liquid() && sandbox.getBlockState(new BlockPos(x, base + 1, z)).isAir();
    }
}
