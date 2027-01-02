package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import com.yumo233.worldbox.sim.CreatureRaid;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import static com.yumo233.worldbox.gametest.GameTestSupport.check;
import static com.yumo233.worldbox.gametest.GameTestSupport.fakeSource;
import static com.yumo233.worldbox.gametest.GameTestSupport.logLine;
import static com.yumo233.worldbox.gametest.GameTestSupport.logLines;
import static com.yumo233.worldbox.gametest.GameTestSupport.run;

/**
 * ADR 0024 验收第 1 ~ 5 条的判定（野兽层 C1）。
 *
 * <p>前四条跑的是<b>纯模拟层</b>（自己 new 一个 {@link SimControl} 定死 512 盘，直接推 day），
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
    private static SimControl singleCity(int population, int x, int z) {
        SimControl sim = SimHost.detachedSandbox(SEED, BOARD);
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
        SimControl sim = singleCity(40, 100, 100);
        var ledger = sim.creatures();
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
        SimControl control = singleCity(40, 100, 100);
        SimControl withWolf = singleCity(40, 100, 100);
        City wolfCity = withWolf.city(1);
        check(withWolf.residentsOf(wolfCity.id).size() == 40, "开局名册应 40 人");

        // 狼直接放在最近的那个居民身上：城门口的驻军会砍它，放在半路上它就可能在咬到人之前先死，
        // 那样这条用例验的就不是「咬死居民」而是「驻军反应快」了。
        var nearest = withWolf.nearestResident(wolfCity.x, wolfCity.z, 24.0d);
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

    /** 验收第 3 条：驻军在接触距离内击杀狼，离得远时双方保持原状。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g211cre")
    public static void soldier_kills_wolf(GameTestHelper helper) {
        var sim = (SandboxSim) singleCity(60, 100, 100);
        City city = sim.city(1);
        sim.syncResidentDuties();
        var soldiers = sim.residentsOf(city.id).stream()
                .filter(resident -> resident.duty == ResidentDuty.SOLDIER).toList();
        int troops = city.troops;
        check(troops > 0 && !soldiers.isEmpty(), "开局应有驻军");
        for (var soldier : soldiers) {
            check(sim.nearby().moveUnobservedResident(city, soldier, city.x - 12, 64, city.z,
                    ResidentActivity.RESTING), "无法把士兵放到远处");
        }

        var ledger = sim.creatures();
        // 先结算当天生态，再放狼。后续只检查接触，隔开饥饿、成长和士兵重分配。
        ledger.tick(sim, 0);
        Creature wolf = ledger.add(CreatureSpecies.WOLF, city.x + 5, city.z, sim.day());
        check(wolf != null, "狼没放进去");
        float startHealth = 2 * SimRules.CREATURE_HIT_DAMAGE;
        ledger.setHealth(wolf, startHealth);

        ledger.tick(sim, 0);
        check(wolf.health == startHealth && ledger.byId(wolf.id) == wolf,
                "狼虽靠近城中心，远处的驻军也不能命中它");
        check(city.troops == troops && city.population == 60, "隔远不能造成名册伤亡");

        var guard = soldiers.getFirst();
        check(sim.nearby().moveUnobservedResident(city, guard, city.x + 6, 64, city.z,
                ResidentActivity.RESTING), "无法把守军放到狼身边");
        ledger.tick(sim, 0);
        check(wolf.health == SimRules.CREATURE_HIT_DAMAGE, "接触后狼应受一次命中伤害");
        ledger.tick(sim, 0);
        check(ledger.byId(wolf.id) == null, "第二次接触命中后狼应从名册移除");
        check(city.troops == troops && city.population == 60 && sim.resident(guard.id) == guard,
                "守军击杀后仍应在名册上");

        long killed = sim.recentEvents(200).stream()
                .filter(event -> event.kind() == SimEventKind.CREATURE_KILLED).count();
        check(killed == 1, "应记录一次野兽死亡，实际 " + killed);
        logLine("soldier_kills_wolf", "远处无伤害，接触两次击杀狼，守军存活");
        helper.succeed();
    }

    /**
     * 验收第 4 条：强盗袭城跑完整条链，且<b>没有</b>产生 Battle、<b>没有</b>城易主。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g211cre")
    public static void bandit_raid_full_chain(GameTestHelper helper) {
        SimControl sim = singleCity(60, 100, 100);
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
        SimControl sim = SimHost.control(server);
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

    /**
     * 袭城的「轮换 / 预警 / 被抢」三条语义（Item 321）。<b>断言的是语义，不是坐标与不崩。</b>
     *
     * <ol>
     *   <li><b>轮换</b>：连开三场袭城，目标必须是三座不同的城；且第一场<b>不是</b>人口最多的那座
     *       —— 旧逻辑固定挑人口最多的城，这一条就是冲着它去的。</li>
     *   <li><b>预警</b>：每场都得先在 {@code MUSTERING} 停满 {@link SimRules#CREATURE_RAID_WARN_DAYS} 天，
     *       这段时间场上一个强盗都没有；到点才切 {@code APPROACH} 上路。日志里也要有 {@code RAID_WARNED}。</li>
     *   <li><b>被抢真能发生</b>：驻军扛不住的那座小城，最后结果必须真的是 {@code SACKED}（不是「永远击退」）。</li>
     * </ol>
     *
     * <p>三座城都摆到棋盘角上：强盗从「穿过城心那条线打到边缘」的地方入场，角城离入场点最近，
     * 行军只要两三天，用例才不至于在赶路上耗掉几百天（那会把人口养大、把小城的驻军养过阈值）。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g211cre")
    public static void raid_rotates_warns_and_sacks(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, BOARD);
        int polity = sim.foundPolity("强盗测试王国", 0xFF884422);
        sim.setPlayerPolity(polity);
        // 小城人口最少（驻军 20/10=2，扛不住 6 个强盗）、编号最小（第一场就打它）；
        // 另两座人口多、驻军厚，是「击退」那一侧。
        int smallId = sim.foundCityForce(polity, 20, 20, 20, "小城");
        sim.foundCityForce(polity, 492, 20, 120, "中城");
        sim.foundCityForce(polity, 20, 492, 300, "大城");
        // 袭城打开：第 1 天就可能来，一场打完隔一天排下一场。
        sim.creatures().configure(SimRules.CREATURE_ROSTER_CAP, SimRules.CREATURE_AI_PERIOD_TICKS,
                0, true, 1, 1);

        int maxPopCityId = 0;
        int maxPop = -1;
        for (City city : sim.cities()) {
            if (city.population > maxPop) {
                maxPop = city.population;
                maxPopCityId = city.id;
            }
        }
        logLine("raid_rotate", "开局三城，人口最多的是 #" + maxPopCityId + "（" + maxPop + " 人）");

        Map<Integer, Long> flippedDay = new LinkedHashMap<>();
        Map<Integer, Integer> banditsWhileMustering = new LinkedHashMap<>();
        List<Integer> targetOrder = new ArrayList<>();

        int day = 0;
        // 跑到前三场袭城都结束为止（后两场要走完，第三场才排得出来）。
        while (day < 3000 && !(sim.creatures().raids().size() >= 3
                && sim.creatures().raids().get(0).over()
                && sim.creatures().raids().get(1).over()
                && sim.creatures().raids().get(2).over())) {
            sim.tick();
            day++;
            List<CreatureRaid> raidsNow = sim.creatures().raids();
            // 按「第几场」逐个记目标城，重复也要记下来 —— 轮换就是拿这串顺序判的。
            while (targetOrder.size() < raidsNow.size()) {
                CreatureRaid fresh = raidsNow.get(targetOrder.size());
                targetOrder.add(fresh.targetCityId);
                logLine("raid_rotate", "第 " + day + " 天排上第 #" + fresh.id
                        + " 场袭城，目标城 #" + fresh.targetCityId);
            }
            for (CreatureRaid raid : raidsNow) {
                if (raid.mustering()) {
                    int bandits = 0;
                    for (Creature c : sim.creatures().all()) {
                        if (c.species == CreatureSpecies.BANDIT && c.targetCityId == raid.targetCityId) {
                            bandits++;
                        }
                    }
                    Integer prevBandits = banditsWhileMustering.get(raid.id);
                    if (prevBandits == null || bandits > prevBandits) {
                        banditsWhileMustering.put(raid.id, bandits);
                    }
                } else if (!raid.over() && !flippedDay.containsKey(raid.id)
                        && raid.stage == CreatureRaid.RaidStage.APPROACH) {
                    flippedDay.put(raid.id, sim.day());
                    logLine("raid_rotate", "第 " + sim.day() + " 天 #" + raid.id
                            + " 预警结束、队伍上路：预警提前 " + (sim.day() - raid.startDay) + " 天");
                }
            }
        }

        // 1) 轮换：前三场目标互不相同，且第一场不是人口最多的那座。
        check(targetOrder.size() >= 3, "3000 天内没排满 3 场袭城，实际 " + targetOrder.size()
                + " 场：" + targetOrder);
        List<Integer> firstThree = new ArrayList<>(targetOrder.subList(0, 3));
        check(new HashSet<>(firstThree).size() == 3,
                "前三场袭城的目标应互不相同（轮换），实际 " + firstThree);
        check(firstThree.get(0) != maxPopCityId,
                "第一场袭城不该再挑人口最多的城（目标 #" + firstThree.get(0)
                        + "，人口最多的是 #" + maxPopCityId + "）");

        // 2) 预警：三场都在 MUSTERING 停够了提前量、期间没有强盗，日志里各有 RAID_WARNED。
        for (CreatureRaid raid : sim.creatures().raids().subList(0, 3)) {
            Integer bandits = banditsWhileMustering.get(raid.id);
            check(bandits != null, "第 #" + raid.id + " 场袭城没有预警期（没在 MUSTERING 待过）");
            check(bandits == 0, "第 #" + raid.id + " 场预警期间场上不该有强盗，实际 " + bandits);
            Long flip = flippedDay.get(raid.id);
            check(flip != null, "第 #" + raid.id + " 场袭城没从预警切到上路");
            long lead = flip - raid.startDay;
            check(lead >= SimRules.CREATURE_RAID_WARN_DAYS,
                    "第 #" + raid.id + " 场预警只提前了 " + lead + " 天，要求至少 "
                            + SimRules.CREATURE_RAID_WARN_DAYS);
        }
        int warned = 0;
        int started = 0;
        for (SimEvent event : sim.recentEvents(600)) {
            if (event.kind() == SimEventKind.RAID_WARNED) {
                warned++;
            }
            if (event.kind() == SimEventKind.RAID_STARTED) {
                started++;
            }
        }
        // 事件环形缓冲只有 200 条，早期条目可能已被挤掉，所以这里只钉「预警事件确实发出来了」。
        // 「提前了 8 天、期间没有强盗」这些硬语义由上面对每场袭城的 MUSTERING / lead 断言把住。
        check(warned >= 1, "事件日志里一条 RAID_WARNED 都没有（预警没进事件流）");
        check(started >= 1, "事件日志里一条 RAID_STARTED 都没有（队伍到场没进事件流）");

        // 3) 被抢真能发生：那座只有 2 个兵的小城，结局必须是 SACKED。
        CreatureRaid smallRaid = null;
        for (CreatureRaid raid : sim.creatures().raids()) {
            if (raid.targetCityId == smallId) {
                smallRaid = raid;
                break;
            }
        }
        check(smallRaid != null, "小城 #" + smallId + " 从头到尾没挨过抢");
        check(smallRaid.outcome == CreatureRaid.RaidOutcome.SACKED,
                "驻军 2 的小城被 6 个强盗打，结果应是 SACKED（被抢），实际 " + smallRaid.outcome
                        + " —— 被抢结局还是够不着");
        logLine("raid_rotate", "小城 #" + smallId + " 结局：" + smallRaid.describe());

        helper.succeed();
    }


}
