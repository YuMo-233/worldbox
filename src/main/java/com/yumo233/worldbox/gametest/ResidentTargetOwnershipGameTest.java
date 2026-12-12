package com.yumo233.worldbox.gametest;

import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.HumanResident;
import com.yumo233.worldbox.entity.ResidentEntityService;
import com.yumo233.worldbox.entity.ResidentEntityTypes;
import com.yumo233.worldbox.sim.SandboxSim;

/**
 * 位移目标归行为层：模拟层扫描时给行为层让路，但兜底不许丢。
 *
 * <p>两层都往同一个 sim 目标字段上写：行为层按决策给目的地，模拟层每
 * {@code SCAN_INTERVAL_TICKS} 按放置点（同一个城同一个人永远是同一个坐标）往回拽。
 * 模拟层无条件写，真机上就是每 20 tick 把人拽回原地，走不到三步。</p>
 *
 * <p>一条用例两个方向都钉住：行为层握着目标时扫一轮，目标<b>不许</b>被换成放置点；
 * 行为层放手之后扫一轮，目标<b>必须</b>落回放置点（城搬了、人掉队了还得靠它收回城里）。
 * 反证：摘掉 {@code setFallbackTargetIfIdle} 里的让路判据，前半段必红。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ResidentTargetOwnershipGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;
    private static final int CITY_X = 60;
    private static final int CITY_Z = 60;
    private static final double RADIUS = 64.0d;

    @GameTest(template = "empty", timeoutTicks = 100, batch = "a3own")
    public static void a3own_scan_keeps_behaviour_target(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int polity = sim.foundPolity("我", 0xFFFF0000);
        sim.foundCityForce(polity, CITY_X, CITY_Z, 100, "我的城");

        // 名册里挑一个真人：放置点就是这个人的「老家」，模拟层兜底要拽回去的地方。
        List<SandboxSim.ResidentSpot> roster =
                sim.activeResidentSpots(List.of(new SandboxSim.Spot(CITY_X, CITY_Z)), RADIUS, 1);
        check(!roster.isEmpty(), "建城之后名册里应当有居民");
        SandboxSim.ResidentSpot spot = roster.get(0);
        logLine("placement", String.format(Locale.ROOT, "%.3f,%.3f", spot.x(), spot.z()));

        // 场内真身，编号跟名册对齐（模拟层靠编号配对）。
        HumanResident resident = spawn(helper, spot.resident().id);
        double homeX = resident.getX();
        double homeZ = resident.getZ();

        // 行为层握着目的地：一个离放置点很远的点，两个期望值不会撞车。
        double destX = homeX + 12.0d;
        double destZ = homeZ + 4.0d;
        resident.setSimDestination(destX, destZ, List.of(), 1.0d);
        ResidentEntityService.syncPresentFrom(level, sim,
                List.of(new SandboxSim.Spot(CITY_X, CITY_Z)), RADIUS);
        logLine("after scan (behaviour driving)",
                String.format(Locale.ROOT, "%.3f,%.3f", resident.simTargetX(), resident.simTargetZ()));

        check(sameTarget(resident, destX, destZ),
                "模拟层抢了行为层的目标：期望 (" + destX + "," + destZ + ")，实际 ("
                        + resident.simTargetX() + "," + resident.simTargetZ()
                        + ")，放置点是 (" + spot.x() + "," + spot.z() + ")");

        // 行为层放手（这一轮没给点）：兜底必须接上，把人收回放置点。
        resident.clearSimDestination();
        ResidentEntityService.syncPresentFrom(level, sim,
                List.of(new SandboxSim.Spot(CITY_X, CITY_Z)), RADIUS);
        logLine("after scan (behaviour idle)",
                String.format(Locale.ROOT, "%.3f,%.3f", resident.simTargetX(), resident.simTargetZ()));

        check(sameTarget(resident, spot.x(), spot.z()),
                "行为层闲着时兜底没接上：期望放置点 (" + spot.x() + "," + spot.z() + ")，实际 ("
                        + resident.simTargetX() + "," + resident.simTargetZ() + ")");

        resident.discard();
        helper.succeed();
    }

    private static boolean sameTarget(HumanResident resident, double x, double z) {
        return Math.abs(resident.simTargetX() - x) < 1.0e-6d
                && Math.abs(resident.simTargetZ() - z) < 1.0e-6d;
    }

    private static HumanResident spawn(GameTestHelper helper, int residentId) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(0, 1, 0));
        int x = base.getX();
        int z = base.getZ();
        int feetY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        HumanResident resident = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        resident.setResidentId(residentId);
        resident.moveTo(x + 0.5d, feetY, z + 0.5d, 0.0f, 0.0f);
        // 只验「模拟层扫描下发什么」，别让行为层自己的决策插进来改目标。
        resident.goalSelector.removeAllGoals(goal -> true);
        check(level.addFreshEntity(resident), "居民没进世界");
        return resident;
    }

    private static void logLine(String what, String value) {
        String line = "[a3own] " + what + " = " + value;
        LOGGER.info(line);
        System.out.println(line);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
