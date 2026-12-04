package com.yumo233.worldbox.gametest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimSyncService;
import com.yumo233.worldbox.sim.SimView;

/**
 * M4-4 门禁：{@link SimSyncService#buildSnapshot(MinecraftServer)} 真能拼出快照，
 * 且城数/军队数与 {@link SimHost#view(MinecraftServer)} 完全一致。
 *
 * <p>顺手把 {@code /worldbox ui status} 在真实指令树上跑一遍 —— 只要子命令没挂上，
 * performPrefixedCommand 会抛异常。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class SimSyncGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    @GameTest(template = "empty", timeoutTicks = 300)
    public static void sim_sync_snapshot_matches_sim(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = SandboxLevelFixture.get(server);
        if (sandbox == null) {
            helper.fail("沙盘维度 worldbox:sandbox 没建出来");
            return;
        }

        SimView view = SimHost.view(server);
        if (view == null) {
            helper.fail("SimHost.view(server) 是 null");
            return;
        }
        SimSnapshot snapshot = SimSyncService.buildSnapshot(server);
        if (snapshot == null) {
            helper.fail("SimSyncService.buildSnapshot(server) 是 null");
            return;
        }

        helper.assertTrue(snapshot.day() == view.day(),
                "天数不一致：快照 " + snapshot.day() + " / 模拟 " + view.day());
        helper.assertTrue(snapshot.speed() == view.speed(),
                "速度不一致：快照 " + snapshot.speed() + " / 模拟 " + view.speed());
        helper.assertTrue(snapshot.size() == view.size(),
                "边长不一致：快照 " + snapshot.size() + " / 模拟 " + view.size());
        helper.assertTrue(snapshot.cities().size() == view.cities().size(),
                "城数不一致：快照 " + snapshot.cities().size() + " / 模拟 " + view.cities().size());
        helper.assertTrue(snapshot.armies().size() == view.armies().size(),
                "军队数不一致：快照 " + snapshot.armies().size() + " / 模拟 " + view.armies().size());
        helper.assertTrue(snapshot.polities().size() == view.polities().size(),
                "王国数不一致：快照 " + snapshot.polities().size() + " / 模拟 " + view.polities().size());

        // 每座城的 id 都要能在快照里找到，人口等关键字段对得上
        for (var city : view.cities()) {
            SimSnapshot.CityInfo copy = snapshot.city(city.id);
            if (copy == null) {
                helper.fail("快照里缺城 #" + city.id);
                return;
            }
            helper.assertTrue(copy.population() == city.population,
                    "城 #" + city.id + " 人口不一致：" + copy.population() + " / " + city.population);
        }

        // 指令树：/worldbox ui status 必须能跑
        try {
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "/worldbox ui status");
        } catch (RuntimeException e) {
            helper.fail("/worldbox ui status 抛了异常：" + e);
            return;
        }

        LOGGER.info("[worldbox-gametest] PASS {} day={} speed={} cities={} armies={} polities={}",
                "sim_sync_snapshot_matches_sim", snapshot.day(), snapshot.speed(),
                snapshot.cities().size(), snapshot.armies().size(), snapshot.polities().size());
        helper.succeed();
    }
}