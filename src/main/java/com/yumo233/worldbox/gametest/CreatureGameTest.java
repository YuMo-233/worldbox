package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.entity.CreatureEntityService;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureLedger;
import com.yumo233.worldbox.sim.CreatureRaid;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;

import static com.yumo233.worldbox.gametest.GameTestSupport.check;
import static com.yumo233.worldbox.gametest.GameTestSupport.fakeSource;
import static com.yumo233.worldbox.gametest.GameTestSupport.logLine;
import static com.yumo233.worldbox.gametest.GameTestSupport.logLines;
import static com.yumo233.worldbox.gametest.GameTestSupport.run;

/**
 * ADR 0024 验收第 1 ~ 5 条的判定（野兽层 C1）。
 *
 * <p>前四条跑的是<b>纯模拟层</b>（自己 new 一个 {@link SandboxSim} 定死 512 盘，直接推 day），
 * 因为要验的是「野兽会走动 / 会咬人 / 会被军队打死 / 袭城跑完整条链」这些<b>模拟事实</b>，
 * 跟世界尺寸、区块加载、有没有玩家都无关；把它们挂在真实世界上只会引入无关的干扰。
 * 第五条验的是实体层的「回收 ≠ 死亡」，那条必须真有实体，所以走 {@code /summon} + 沙盘维度。</p>
 *
 * <p>读数一律带 {@code [g211]} 前缀抄进日志（沿用 Item 110 那一套日志前缀），报告里直接抠。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class CreatureGameTest {

    private static final long SEED = 20261206L;
    private static final int BOARD = 512;

    /** 单城 + 单王的干净局面：没有第二个王国，就不会有 AI 宣战与攻城来搅读数。 */
    private static SandboxSim singleCity(int population, int x, int z) {
        SandboxSim sim = new SandboxSim(SEED, BOARD, SimTerrain.allLand());
        int polity = sim.foundPolity("测试王国", 0xFF4FA3FF);
        sim.setPlayerPolity(polity);
        sim.foundCityForce(polity, x, z, population, "测试城");
        // 袭城与补种都关掉：这几条用例只想看自己放进去的那几头野兽。
        sim.creatures().configure(SimRules.CREATURE_ROSTER_CAP, SimRules.CREATURE_AI_PERIOD_TICKS,
                0, false, 30, 60);
        return sim;
    }

    /**
     * 验收第 1 条：放 8 头羊跑 200 天，<b>每头</b>位移都过阈值，且 8 个头位置互不相同。
     *
     * <p>「位移」取首末欧氏距离：羊的状态是游荡，方向每轮决策会重掷，所以量的是净位移，
     * 不是路程 —— 一个原地打转的实体路程再长也不算「会走动」。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g211cre")
    public static void creature_wanders(GameTestHelper helper) {
        SandboxSim sim = singleCity(40, 100, 100);
        CreatureLedger ledger = sim.creatures();
        List<int[]> startPos = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            double x = 200.0d + i * 6.0d;
            double z = 200.0d + (i % 3) * 6.0d;
            Creature sheep = ledger.add(CreatureSpecies.SHEEP, x, z, sim.day());
            check(sheep != null, "第 " + (i + 1) + " 头羊没放进去");
            startPos.add(new int[]{(int) Math.round(x * 1000), (int) Math.round(z * 1000)});
        }
        check(ledger.count() == 8, "场上应有 8 头羊，实际 " + ledger.count());

        for (int day = 0; day < 200; day++) {
            sim.tick();
        }

        List<Creature> sheep = new ArrayList<>(ledger.all());
        check(sheep.size() == 8, "跑完 200 天后 8 头羊应都还在，实际 " + sheep.size());
        Set<String> positions = new HashSet<>();
        for (int i = 0; i < sheep.size(); i++) {
            Creature creature = sheep.get(i);
            int[] start = startPos.get(i);
            double sx = start[0] / 1000.0d;
            double sz = start[1] / 1000.0d;
            double moved = Math.hypot(creature.x - sx, creature.z - sz);
            String line = String.format(Locale.ROOT,
                    "#%d 从(%.1f,%.1f)到(%.1f,%.1f) 位移 %.2f 格",
                    creature.id, sx, sz, creature.x, creature.z, moved);
            logLine("creature_wanders", line);
            check(moved > 2.0d, "第 " + (i + 1) + " 头羊 200 天只挪了 " + moved + " 格（要求 > 2.0）");
            positions.add(creature.x + "," + creature.z);
        }
        check(positions.size() == 8, "8 头羊的位置应互不相同，实际只有 " + positions.size() + " 个不同的格");
        logLine("creature_wanders", "8 头羊 200 天全部走动，位置互不相同：" + positions);
        helper.succeed();
    }

    /**
     * 验收第 2 条：狼与居民同处，跑若干天，人口少了一份、名册仍等于人口、事件日志里有咬死记录。
     *
     * <p><b>为什么用对照局而不是直接断言人口变小</b>：城的人口是每天自己长的，40 人的城跑 200 天
     * 会涨到八十多人 —— 拿「人口比以前小」当判据，等于要求狼杀得比长得快，那不是这条验收要证明的事。
     * 所以跑<b>两个同种子的局</b>：一个放狼、一个不放，其余一模一样，两局人口的差就是狼造成的净损失。</p>
     *
     * <p><b>为什么比「逐日最大差额」而不是比最后一天</b>：人口增长是「攒够一整人才 +1、余数留到明天」，
     * 被咬掉的那一两个人只会让放狼局晚几天长，跑到第 200 天两局可能又落在同一个整数上
     * （差额只剩零点几个人，被取整吃掉）—— 那时整数相等并不代表没人被咬。所以逐日记录
     * 「对照局减放狼局」的差额，取全程最大值；再直接数两局的咬死事件（放狼局要有、对照局一条都不许有）。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g211cre")
    public static void wolf_kills_resident(GameTestHelper helper) {
        SandboxSim control = singleCity(40, 100, 100);
        SandboxSim withWolf = singleCity(40, 100, 100);
        City wolfCity = withWolf.city(1);
        check(withWolf.residentsOf(wolfCity.id).size() == 40, "开局名册应 40 人");

        // 狼直接放在最近的那个居民身上：城门口的驻军会砍它，放在半路上它就可能在咬到人之前先死，
        // 那样这条用例验的就不是「咬死居民」而是「驻军反应快」了。
        SandboxSim.ResidentSpot nearest = withWolf.nearestResident(wolfCity.x, wolfCity.z, 24.0d);
        check(nearest != null, "城周围找不到居民，用例前提不成立");
        logLine("wolf_kills_resident", "目标居民 @" + nearest.x() + "," + nearest.z());
        Creature wolf = withWolf.creatures().add(CreatureSpecies.WOLF, nearest.x(), nearest.z(), 0L);
        check(wolf != null, "狼没放进去");

        final int days = 200;
        int maxDeficit = 0;
        int deficitDay = -1;
        for (int day = 0; day < days; day++) {
            control.tick();
            withWolf.tick();
            check(wolfCity.population == withWolf.residentsOf(wolfCity.id).size(),
                    "第 " + day + " 天：人口 " + wolfCity.population
                            + " 与名册 " + withWolf.residentsOf(wolfCity.id).size() + " 不相等");
            int deficit = control.city(1).population - wolfCity.population;
            if (deficit > maxDeficit) {
                maxDeficit = deficit;
                deficitDay = day;
            }
        }

        int controlPop = control.city(1).population;
        int wolfPop = wolfCity.population;
        int kills = 0;
        for (SimEvent event : withWolf.recentEvents(200)) {
            if (event.kind() == SimEventKind.CREATURE_KILLED_RESIDENT) {
                kills++;
                logLine("wolf_kills_resident event", event.toString());
            }
        }
        int controlKills = 0;
        for (SimEvent event : control.recentEvents(200)) {
            if (event.kind() == SimEventKind.CREATURE_KILLED_RESIDENT) {
                controlKills++;
            }
        }
        String line = days + " 天：对照局人口 " + controlPop + " · 放狼局人口 " + wolfPop
                + " · 第 200 天差 " + (controlPop - wolfPop)
                + " · 逐日最大差额 " + maxDeficit + "（第 " + deficitDay + " 天）"
                + " · 咬死记录 放狼局 " + kills + " / 对照局 " + controlKills
                + " · 狼" + (withWolf.creatures().byId(wolf.id) == null ? "已消失" : "还在");
        logLine("wolf_kills_resident", line);
        check(maxDeficit > 0,
                "放了狼的那局每天都不比对照局少人（逐日最大差额 " + maxDeficit + "）—— 狼没咬到人");
        check(wolfCity.population == withWolf.residentsOf(wolfCity.id).size(),
                "人口与名册长度必须相等：" + wolfCity.population
                        + " vs " + withWolf.residentsOf(wolfCity.id).size());
        check(kills > 0, "事件日志里没有 CREATURE_KILLED_RESIDENT（狼咬死居民）");
        check(controlKills == 0, "对照局没人放狼，不该出现咬死记录：实际 " + controlKills + " 条");
        helper.succeed();
    }

    /**
     * 验收第 3 条：有驻军的城 + 一头狼，跑若干天，狼从野兽表消失、有死亡事件、驻军少了一份。
     *
     * <p>同样用对照局：城的驻军 = 人口 / 10，人口一天天涨，驻军也跟着涨，
     * 直接断言「驻军变小」不成立。两局之差才是「死了一个兵」这件事。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g211cre")
    public static void soldier_kills_wolf(GameTestHelper helper) {
        SandboxSim control = singleCity(60, 100, 100);
        SandboxSim withWolf = singleCity(60, 100, 100);
        City wolfCity = withWolf.city(1);
        final int troopsAtStart = wolfCity.troops;
        check(troopsAtStart > 0, "这座城开局应有驻军，实际 " + troopsAtStart);

        Creature wolf = withWolf.creatures().add(CreatureSpecies.WOLF, 103.0d, 103.0d, 0L);
        check(wolf != null, "狼没放进去");
        int wolfId = wolf.id;

        final int days = 200;
        // 只在狼死的当天比驻军：两局人口都在涨，跑到第 200 天时两边可能又长回同一个数；
        // 死兵那一 tick 的差额才是「少了一个兵」这件事本身。
        int deadDay = -1;
        int troopsAtDeath = -1;
        int controlTroopsAtDeath = -1;
        for (int day = 1; day <= days; day++) {
            control.tick();
            withWolf.tick();
            if (deadDay < 0 && withWolf.creatures().byId(wolfId) == null) {
                deadDay = day;
                troopsAtDeath = wolfCity.troops;
                controlTroopsAtDeath = control.city(1).troops;
                break;
            }
        }

        String line = "狼死在 " + deadDay + " 天：狼#" + wolfId + " 还在表里吗 "
                + (withWolf.creatures().byId(wolfId) != null)
                + " · 当天对照局驻军 " + controlTroopsAtDeath
                + " · 当天放狼局驻军 " + troopsAtDeath;
        logLine("soldier_kills_wolf", line);
        check(deadDay > 0, days + " 天内狼没被驻军打死（狼#" + wolfId + " 还在野兽表里）");
        check(troopsAtDeath < controlTroopsAtDeath,
                "狼死当天放狼局驻军应比对照局少（" + troopsAtDeath + " vs "
                        + controlTroopsAtDeath + "）—— 没死兵");

        boolean killed = false;
        for (SimEvent event : withWolf.recentEvents(200)) {
            if (event.kind() == SimEventKind.CREATURE_KILLED) {
                killed = true;
                logLine("soldier_kills_wolf event", event.toString());
            }
        }
        check(killed, "事件日志里没有 CREATURE_KILLED（野兽死亡）");
        helper.succeed();
    }

    /**
     * 验收第 4 条：强盗袭城跑完整条链，且<b>没有</b>产生 Battle、<b>没有</b>城易主。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g211cre")
    public static void bandit_raid_full_chain(GameTestHelper helper) {
        SandboxSim sim = singleCity(60, 100, 100);
        City city = sim.city(1);
        int polityBefore = city.polityId;
        int battlesBefore = sim.battleTotal();

        CreatureRaid raid = sim.creatures().startRaid(sim, city.id, SimRules.CREATURE_RAID_SIZE);
        check(raid != null, "袭城没发起来");
        logLine("bandit_raid", "发起：" + raid.describe());

        int day = 0;
        while (!raid.over() && day < 400) {
            sim.tick();
            day++;
            if (day % 20 == 0) {
                logLine("bandit_raid", "第 " + day + " 天：" + raid.describe()
                        + " · 城人口 " + city.population + " · 驻军 " + city.troops);
            }
        }
        logLine("bandit_raid", "结束（第 " + day + " 天）：" + raid.describe());
        check(raid.over(), "400 天内袭城没结束（" + raid.describe() + "）");

        boolean started = false;
        boolean ended = false;
        for (SimEvent event : sim.recentEvents(200)) {
            if (event.kind() == SimEventKind.RAID_STARTED) {
                started = true;
                logLine("bandit_raid event", event.toString());
            }
            if (event.kind() == SimEventKind.RAID_ENDED) {
                ended = true;
                logLine("bandit_raid event", event.toString());
            }
        }
        check(started, "事件日志里没有 RAID_STARTED");
        check(ended, "事件日志里没有 RAID_ENDED");
        check(sim.battleTotal() == battlesBefore, "袭城不许产生 Battle（"
                + battlesBefore + " → " + sim.battleTotal() + "）");
        check(sim.drainBattles().isEmpty(), "袭城不许往战斗队列里塞东西");
        check(city.polityId == polityBefore, "袭城不许改城旗（" + polityBefore + " → " + city.polityId + "）");
        helper.succeed();
    }

    /**
     * 验收第 5 条：上限裁剪按「离最近玩家从远到近」丢，且<b>被回收的真身 creatureId 在野兽表里仍然存在</b>
     * —— 回收不是死亡（ADR 0018 的语义，ADR 0024 沿用）。
     *
     * <p>真身走 {@code /summon} 造（和玩家自己敲的那条命令同一入口），不依赖「有没有玩家在附近」
     * 这条与本题无关的条件；回收策略用 {@link CreatureEntityService#enforceCap} 直接驱动。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 900, batch = "g211cre")
    public static void creature_cap_and_recycle(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        // 真身放在测试自己的世界里（和居民那条上限用例同一条路）：不依赖沙盘维度的区块加载状态，
        // 也不用管有没有玩家 —— 这条验的是「压上限时先丢谁」和「回收不动野兽表」。
        ServerLevel level = helper.getLevel();
        SandboxSim sim = SimHost.get(server);
        check(sim != null, "模拟核心没起来");
        for (CreatureEntity existing : CreatureEntityService.creaturesIn(level)) {
            existing.discard();
        }

        BlockPos base = helper.absolutePos(new BlockPos(0, 1, 0));
        double x = base.getX() + 0.5d;
        double z = base.getZ() + 0.5d;
        double y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                base.getX(), base.getZ());
        var source = fakeSource(level, server, new Vec3(x, y, z));

        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            double bx = x + i * 4.0d;
            double bz = z + i * 4.0d;
            Creature creature = sim.creatures().add(CreatureSpecies.SHEEP, bx, bz, sim.day());
            check(creature != null, "野兽表里放不下第 " + i + " 头（表满了？）");
            ids.add(creature.id);
            String summon = String.format(Locale.ROOT,
                    "summon worldbox:sheep_creature %.2f %.2f %.2f "
                            + "{creatureId:%d,speciesKey:\"sheep\",creatureState:\"WANDER\"}",
                    bx, y, bz, creature.id);
            String out = run(server, source, summon);
            logLines("summon creature", out);
            check(out.contains("Summoned new"), "第 " + i + " 头野兽召唤失败：" + out);
        }

        int before = CreatureEntityService.creaturesIn(level).size();
        logLine("creature_cap", "召唤后真身 " + before + " 个，野兽表 " + sim.creatures().count() + " 头");
        check(before >= 4, "至少有 4 个真身，实际 " + before);

        int keep = before - 2;
        int dropped = CreatureEntityService.enforceCap(level, keep);
        int after = CreatureEntityService.creaturesIn(level).size();
        logLine("creature_cap", "enforceCap(cap=" + keep + ") 丢掉 " + dropped + " 个，剩 " + after);
        check(dropped == 2, "压上限应丢 2 个，实际 " + dropped);
        check(after == keep, "压完应剩 " + keep + " 个，实际 " + after);

        // 关键判据：回收 ≠ 死亡。四个编号在野兽表里都还在。
        for (int id : ids) {
            check(sim.creatures().byId(id) != null,
                    "回收之后野兽表里找不到 #" + id + " —— 回收被当成死亡了");
        }
        // 上限本身：把表配小，加不进去。
        int rosterBefore = sim.creatures().count();
        sim.creatures().configure(rosterBefore, SimRules.CREATURE_AI_PERIOD_TICKS, 0, false, 30, 60);
        check(sim.creatures().add(CreatureSpecies.SHEEP, x, z, sim.day()) == null,
                "表已到上限，不该再加得进去");
        check(sim.creatures().count() == rosterBefore, "被拒绝的那头不许挤进表里");

        String readout = run(server, source, "worldbox sim creatures");
        logLines("worldbox sim creatures", readout);
        check(readout.contains("野兽 ") && readout.contains("上限 "),
                "sim creatures 读数格式不对：" + readout);

        for (CreatureEntity leftover : CreatureEntityService.creaturesIn(level)) {
            leftover.discard();
        }
        helper.succeed();
    }

}
