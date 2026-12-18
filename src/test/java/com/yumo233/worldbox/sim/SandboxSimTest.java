package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.CityGrowth;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * 模拟核心的纯数据测试（契约 §6）。全部不碰 Minecraft：直接 new SandboxSim 跑。
 *
 * <p>地形靠 {@link SimTerrain} 换假实现，所以不需要真世界也能测「分城要空地」这类规则。</p>
 */
class SandboxSimTest  {

    private static final int SIZE = 256;

    // ---------------------------------------------------------------- determinism

    /** 同 seed + 同指令 + 同 tick 数 → 状态逐字段相同。 */
    @Test
    void determinism() {
        SimRun a = runScripted(20261114L, 200);
        SimRun b = runScripted(20261114L, 200);

        assertEquals(a.dump, b.dump, "同 seed 同指令跑 200 tick，两份状态必须逐字段相同");
        assertEquals(a.events.toString(), b.events.toString(), "事件队列也必须一模一样");
        assertTrue(a.dump.contains("city "), "脚本应该至少造出一座城");

        // 反向对照：换个 seed 结果就该不一样，说明 seed 真的参与了决策
        SimRun c = runScripted(20261115L, 200);
        assertNotEquals(a.dump, c.dump, "不同 seed 不该得到完全一样的世界");
    }

    /** 一段固定剧本：两个王国、三座城、一次明确攻击指令，跑满 tick 后把状态与事件都收好。 */
    private static SimRun runScripted(long seed, int ticks) {
        SandboxSim sim = new SandboxSim(seed, SIZE);
        sim.setSettleMinDistance(60);
        int red = sim.foundPolity("赤", 0xFFFF5555);
        int blue = sim.foundPolity("蓝", 0xFF5555FF);
        int redCity = sim.foundCity(red, 90, 90, 200, "赤城");
        sim.foundCity(red, 90, 150, 80, "赤二城");
        int blueCity = sim.foundCity(blue, 150, 90, 200, "蓝城");
        sim.setStance(red, blue, Stance.WAR);
        sim.orderAttack(redCity, blueCity);

        List<String> events = new ArrayList<>();
        for (int i = 0; i < ticks; i++) {
            sim.tick();
            for (CityGrowth g : sim.drainGrowth()) {
                events.add("D" + sim.day() + " " + g.describe());
            }
            for (Battle b : sim.drainBattles()) {
                events.add("D" + sim.day() + " " + b.describe());
            }
        }
        return new SimRun(dump(sim), events);
    }

    private static final class SimRun {
        final String dump;
        final List<String> events;

        SimRun(String dump, List<String> events) {
            this.dump = dump;
            this.events = events;
        }
    }

    /** 把整份状态摊平成可比较的字符串（字段全带上，顺便固定了遍历顺序）。 */
    private static String dump(SandboxSim view) {
        StringBuilder sb = new StringBuilder(8192);
        sb.append("day=").append(view.day())
                .append(" size=").append(view.size())
                .append(" speed=").append(view.speed())
                .append(" minDist=").append(view.settleMinDistance())
                .append('\n');
        for (City c : view.cities()) {
            sb.append("city ").append(c.id).append('|').append(c.polityId).append('|')
                    .append(c.x).append('|').append(c.z).append('|').append(c.name).append('|')
                    .append(c.population).append('|').append(c.food).append('|')
                    .append(c.troops).append('|').append(c.happiness).append('|')
                    .append(c.tech).append('|').append(c.tier).append('|').append(c.walls).append('|')
                    .append(c.foundedDay).append('\n');
        }
        for (Army a : view.armies()) {
            sb.append("army ").append(a.id).append('|').append(a.polityId).append('|')
                    .append(a.homeCityId).append('|').append(a.x).append('|').append(a.z).append('|')
                    .append(a.strength).append('|').append(a.targetCityId).append('|')
                    .append(a.marching).append('\n');
        }
        for (Polity p : view.polities()) {
            sb.append("polity ").append(p.id).append('|').append(p.name).append('|')
                    .append(Integer.toHexString(p.colorArgb)).append('|').append(p.capitalCityId)
                    .append('|').append(p.troops).append('|').append(p.cityIds).append('\n');
        }
        List<Polity> all = new ArrayList<>(view.polities());
        for (Polity a : all) {
            for (Polity b : all) {
                sb.append("stance ").append(a.id).append(',').append(b.id).append('=')
                        .append(view.stance(a.id, b.id)).append('\n');
            }
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- growth

    /** 粮食充足跑 50 tick：人口只涨不跌，tier 只在越过阈值时变一次。 */
    @Test
    void growth() {
        // 只有这一格能建城：分城永远找不到空地，人口曲线不会被迁走的人打断
        SimTerrain oneCell = (x, z) -> x == 128 && z == 128;
        SandboxSim sim = new SandboxSim(7L, SIZE, oneCell);
        int polity = sim.foundPolity("云起", 0xFF4FA3FF);
        int cityId = sim.foundCity(polity, 128, 128, 20, "云起城");

        int lastPop = sim.city(cityId).population;
        assertEquals(20, lastPop, "初始人口照传的来");
        int tierChanges = 0;
        int lastTier = sim.city(cityId).tier;
        for (int day = 1; day <= 50; day++) {
            sim.tick();
            City city = sim.city(cityId);
            assertTrue(city.population >= lastPop,
                    "第 " + day + " 天人口不能跌：" + lastPop + " → " + city.population);
            assertTrue(city.food > 0, "第 " + day + " 天粮食应该还有结余");
            assertEquals(SimRules.tierForPopulation(city.population), city.tier,
                    "tier 必须始终跟着人口映射");
            if (city.tier != lastTier) {
                tierChanges++;
                lastTier = city.tier;
            }
            lastPop = city.population;
        }
        List<CityGrowth> growth = sim.drainGrowth();
        assertTrue(lastPop > 20, "50 天人口应该涨了，实际 " + lastPop);
        assertTrue(tierChanges >= 1, "人口从 20 涨过 50，tier 至少升一次");
        assertTrue(tierChanges <= 2, "50 天只该跨 50 这一道坎，tier 变化次数 " + tierChanges);
        assertTrue(growth.stream().anyMatch(g -> g.tierChanged()),
                "tier 变了必须发 CityGrowth 事件，实际事件：" + growth);

        // 科技：改按天攒整数点（满幸福 20 天 1 点、阈值 100 = 2000 天到顶，见 GamePaceProbeTest），
        // 50 天只够攒个位数，绝不可能摸到阈值：这里 50 天是短测，整局的到顶天数在探针里钉。
        int techAfter50 = sim.city(cityId).tech;
        assertTrue(techAfter50 >= 1, "50 天科技应该攒到至少 1 点，实际 " + techAfter50);
        assertTrue(techAfter50 < sim.techFoodThreshold(),
                "50 天科技不该到顶（满幸福要 2000 天），实际 " + techAfter50);
    }

    // ---------------------------------------------------------------- famine

    /** 把粮食扣光跑 50 tick：人口跌但不 < 1，幸福不为负。 */
    @Test
    void famine() {
        // 地不产粮：产出 0，每天白吃 0.8/人
        SimTerrain barren = new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) {
                return true;
            }

            @Override
            public double foodYield(int x, int z) {
                return 0.0d;
            }
        };
        SandboxSim sim = new SandboxSim(11L, SIZE, barren);
        int polity = sim.foundPolity("旱地", 0xFFAA8844);
        int cityId = sim.foundCity(polity, 128, 128, 100, "旱城");

        int startPop = sim.city(cityId).population;
        for (int day = 1; day <= 50; day++) {
            sim.tick();
            City city = sim.city(cityId);
            assertTrue(city.population >= 1, "第 " + day + " 天人口不能 < 1，实际 " + city.population);
            assertTrue(city.happiness >= 0 && city.happiness <= 100,
                    "第 " + day + " 天幸福必须夹在 0..100，实际 " + city.happiness);
            assertEquals(SimRules.tierForPopulation(city.population), city.tier, "tier 跟人口映射");
        }
        City city = sim.city(cityId);
        assertTrue(city.population < startPop, "饿 50 天人口必须跌：" + startPop + " → " + city.population);
        assertTrue(city.food < 0, "饥荒期库存记成负数，实际 " + city.food);
        assertEquals(0, city.happiness, "一直挨饿幸福应该跌到 0");
    }

    // ---------------------------------------------------------------- colonize

    /** 人口过阈值 + 有空地 → 自动分城，新城与旧城距离 ≥ settleMinDistance。 */
    @Test
    void colonize() {
        SandboxSim sim = new SandboxSim(4242L, SIZE);
        int polity = sim.foundPolity("拓荒", 0xFF66AA66);
        int motherId = sim.foundCity(polity, 128, 128, 200, "母城");
        int minDist = sim.settleMinDistance();
        assertEquals(SandboxSim.DEFAULT_SETTLE_MIN_DISTANCE, minDist, "默认间距应是 100 格");

        int citiesAfter = 1;
        int motherPopBeforeSplit = sim.city(motherId).population;
        int splitDay = -1;
        // 自动分城每 EXPAND_CHECK_PERIOD(50) 天检查一次（(day + cityId) % 50 == 0），第一次分城最晚
        // 落在第 50 天，20 天等不到。
        for (int day = 1; day <= 60 && citiesAfter < 2; day++) {
            motherPopBeforeSplit = sim.city(motherId).population;
            sim.tick();
            citiesAfter = sim.cities().size();
            splitDay = day;
        }
        assertTrue(citiesAfter >= 2, "人口 200、有空地，60 天内该自动分出一座新城");
        assertTrue(citiesAfter <= sim.maxCities(), "城数不该越过上限 " + sim.maxCities());

        City mother = sim.city(motherId);
        City child = null;
        for (City c : sim.cities()) {
            if (c.id != motherId) {
                child = c;
            }
        }
        assertTrue(child != null, "应该有新城");
        long dx = child.x - mother.x;
        long dz = child.z - mother.z;
        double distance = Math.sqrt((double) (dx * dx + dz * dz));
        assertTrue(distance >= minDist,
                "新城离母城 " + String.format("%.1f", distance) + " 格，必须 ≥ " + minDist);
        assertEquals(polity, child.polityId, "新城归母城的王国");
        assertTrue(child.population > 0, "新城人口应该是迁过去的那批，实际 " + child.population);
        // 母城每天还在自己长人口，所以不能拿开局的 200 当基准，要看「分城那一天的隔夜掉落」。
        assertTrue(mother.population < motherPopBeforeSplit,
                "迁走的人要从母城扣：分城前一天 " + motherPopBeforeSplit + "，分城后第 " + splitDay
                        + " 天 " + mother.population);
    }

    // ---------------------------------------------------------------- warAndBattle

    /** 两城宣战 → 出兵 → 若干 tick 内出 Battle 事件，败方人口/驻军减少。 */
    @Test
    void warAndBattle() {
        // 只留两格能建城：既堵住 AI 自动分城（分城会把它总兵力推过 10，AI 就自己出兵了，
        // 城里守军被抽空 → 出现 0 伤亡的破城），也保证这场仗只由我们下的那道命令产生。
        SimTerrain twoSites = (x, z) -> (x == 100 && z == 100) || (x == 130 && z == 100);
        SandboxSim sim = new SandboxSim(99L, SIZE, twoSites);
        sim.setSettleMinDistance(20); // 让两座城能挨近点，不然 100 格要走 100 天
        int red = sim.foundPolity("赤", 0xFFFF3333);
        int blue = sim.foundPolity("蓝", 0xFF3333FF);
        // 人口压在 AI_ATTACK_MIN_TROOPS(10) 以下：守军刚好够出兵下限(5)，AI 不会自己派人
        int redCityId = sim.foundCity(red, 100, 100, 50, "赤城");
        int blueCityId = sim.foundCity(blue, 130, 100, 50, "蓝城");

        sim.setStance(red, blue, Stance.WAR);
        assertEquals(Stance.WAR, sim.stance(red, blue), "宣战要写进去");
        assertEquals(Stance.WAR, sim.stance(blue, red), "关系必须对称");
        assertEquals(Stance.ALLIANCE, sim.stance(red, red), "自己跟自己永远 ALLIANCE");

        City blueCity = sim.city(blueCityId);
        int garrisonBefore = blueCity.troops;
        assertTrue(garrisonBefore >= SimRules.ATTACK_MIN_STRENGTH, "守军至少够得着出兵下限");

        sim.orderAttack(redCityId, blueCityId);
        assertEquals(1, sim.armies().size(), "出征的驻军编成一支军队");
        assertEquals(0, sim.city(redCityId).troops, "兵都走了，城里驻军清零");

        Battle battle = null;
        int popBeforeBattle = 0;
        int peakArmyStrength = 0;
        for (int i = 0; i < 60 && battle == null; i++) {
            for (Army a : sim.armies()) {
                peakArmyStrength = Math.max(peakArmyStrength, a.strength);
            }
            popBeforeBattle = sim.city(blueCityId).population;
            sim.tick();
            List<Battle> today = sim.drainBattles();
            if (!today.isEmpty()) {
                battle = today.get(0);
            }
        }
        assertTrue(battle != null, "30 格、默认 4 格/天，60 天内必须打起来");
        assertEquals(red, battle.attackerPolityId(), "攻方王国");
        assertEquals(blue, battle.defenderPolityId(), "守方王国");
        assertTrue(battle.attackerLosses() > 0 || battle.defenderLosses() > 0,
                "至少有一边掉兵，实际 " + battle.describe());

        City after = sim.city(blueCityId);
        if (battle.cityCaptured()) {
            assertEquals(red, after.polityId, "城破了就该易主给攻方");
            assertEquals(blue, battle.defenderPolityId(), "事件里记的仍是原来的守方");
        } else {
            assertEquals(blue, after.polityId, "没打下来，城还是蓝的");
            // 守军当时有多少兵只有模拟自己知道（人口在长，驻军跟着长），
            // 所以这里断言「确实掉了兵」，而不是跟开局那个数字比。
            assertTrue(battle.defenderLosses() > 0,
                    "没破城说明守军扛住了，但必须真掉兵：" + battle.describe());
        }
        // 败方人口要跟着掉。蓝方赢了的话它没有伤亡，人口照样涨（攻方是流寇，没有城可掉人口）
        if (battle.defenderLosses() > 0) {
            assertTrue(after.population < popBeforeBattle,
                    "败方人口要跟着掉：" + popBeforeBattle + " → " + after.population);
        } else {
            assertEquals(red, after.polityId, "守方没掉兵，城就该被攻方拿下");
        }
        assertTrue(peakArmyStrength > 0, "出征的军队一开始得有兵");

        // 打完的军队要么打光了消失，要么还剩兵继续站着（不变量 2 管着 strength > 0）
        for (Army a : sim.armies()) {
            assertTrue(a.strength > 0, "军队兵力必须恒 > 0");
        }
    }

    // ---------------------------------------------------------------- marchSpeed

    /**
     * 行军速度配置项：同一场景（城距 100 格）下，接敌天数 ≈ 城距 / 速度。
     * 4 格/天 → 25 天，8 格/天 → 13 天（100/8 向上取整）。
     */
    @Test
    void marchSpeed() {
        int contactAt4 = daysToContact(4);
        int contactAt8 = daysToContact(8);

        assertEquals((int) Math.ceil(100.0d / 4.0d), contactAt4, "100 格、4 格/天 → 25 天接敌");
        assertEquals((int) Math.ceil(100.0d / 8.0d), contactAt8, "100 格、8 格/天 → 13 天接敌");
        assertTrue(contactAt8 < contactAt4, "速度翻倍，接敌天数必须变短：" + contactAt8 + " vs " + contactAt4);

        // 默认值 = 4，范围 1~16，非法值走 IllegalArgumentException
        SandboxSim sim = new SandboxSim(7L, SIZE);
        assertEquals(SimRules.MARCH_SPEED_DEFAULT, sim.marchSpeed(), "默认行军 4 格/天");
        assertEquals(4, SimRules.MARCH_SPEED_DEFAULT, "契约定案：默认 4 格/天");
        sim.setMarchSpeed(1);
        assertEquals(1, sim.marchSpeed(), "设得进去");
        sim.setMarchSpeed(SimRules.MARCH_SPEED_MAX);
        assertEquals(SimRules.MARCH_SPEED_MAX, sim.marchSpeed(), "上限能设");
        assertThrows(IllegalArgumentException.class, () -> sim.setMarchSpeed(0), "0 格/天必须被拒");
        assertThrows(IllegalArgumentException.class,
                () -> sim.setMarchSpeed(SimRules.MARCH_SPEED_MAX + 1),
                (SimRules.MARCH_SPEED_MAX + 1) + " 格/天必须被拒");
        assertEquals(SimRules.MARCH_SPEED_MAX, sim.marchSpeed(), "被拒之后值不能被改坏");
    }

    /** 两城相距 100 格，出兵后第几天见到第一场战斗（见不到返回 -1）。 */
    private static int daysToContact(int marchSpeed) {
        SimTerrain twoSites = (x, z) -> (x == 100 && z == 100) || (x == 200 && z == 100);
        SandboxSim sim = new SandboxSim(99L, SIZE, twoSites);
        assertEquals(SandboxSim.DEFAULT_SETTLE_MIN_DISTANCE, sim.settleMinDistance(), "M2-6 按默认城间距跑");

        int red = sim.foundPolity("赤", 0xFFFF3333);
        int blue = sim.foundPolity("蓝", 0xFF3333FF);
        int redCityId = sim.foundCity(red, 100, 100, 50, "赤城");
        int blueCityId = sim.foundCity(blue, 200, 100, 50, "蓝城");
        sim.setMarchSpeed(marchSpeed);
        sim.setStance(red, blue, Stance.WAR);

        sim.orderAttack(redCityId, blueCityId);
        assertEquals(1, sim.armies().size(), "驻军全体出征");
        assertEquals(100, Math.abs(sim.city(blueCityId).x - sim.city(redCityId).x), "城距 100 格");

        for (int day = 1; day <= 60; day++) {
            sim.tick();
            if (!sim.drainBattles().isEmpty()) {
                return day;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- stability

    /** 无指令跑 1000 tick：不抛异常，契约 §5 七条不变量全成立。 */
    @Test
    void stability() {
        SandboxSim sim = new SandboxSim(1357L, SIZE);
        sim.setSettleMinDistance(50);
        int a = sim.foundPolity("甲", 0xFFDD8844);
        int b = sim.foundPolity("乙", 0xFF4488DD);
        int c = sim.foundPolity("丙", 0xFF44DD88);
        sim.foundCity(a, 60, 60, 120, "甲城");
        sim.foundCity(a, 60, 120, 120, "甲二城");
        sim.foundCity(b, 140, 60, 120, "乙城");
        sim.foundCity(b, 140, 140, 120, "乙二城");
        sim.foundCity(c, 60, 190, 120, "丙城");
        sim.foundCity(c, 200, 190, 120, "丙二城");

        // 一条指令都不下，纯看 AI 自己折腾
        for (int day = 1; day <= 1000; day++) {
            sim.tick();
            if (day % 50 == 0) {
                assertInvariants(sim, day);
            }
        }
        assertInvariants(sim, 1000);

        // snapshot 必须是深拷贝：主线程接着 tick，快照里的东西不能变
        SimView snap = sim.snapshot();
        long snapDay = snap.day();
        int snapCities = snap.cities().size();
        City snapFirst = snap.cities().isEmpty() ? null : snap.cities().iterator().next();
        int snapPop = snapFirst == null ? -1 : snapFirst.population;
        sim.tick();
        assertEquals(snapDay, snap.day(), "快照的 day 不能跟着主线程走");
        assertEquals(snapCities, snap.cities().size(), "快照的城数不能被主线程改");
        if (snapFirst != null) {
            assertEquals(snapPop, snapFirst.population, "快照里的城不能被主线程改");
        }

        // 不变量 7：drain 取完即清，连调两次第二次必空
        sim.drainGrowth();
        assertTrue(sim.drainGrowth().isEmpty(), "drainGrowth 第二次必须空");
        sim.drainBattles();
        assertTrue(sim.drainBattles().isEmpty(), "drainBattles 第二次必须空");
    }

    /** 契约 §5 的七条不变量，一条不落地查一遍。 */
    private static void assertInvariants(SandboxSim sim, int day) {
        // 1. city.polityId 指向存在的王国
        for (City city : sim.cities()) {
            assertTrue(sim.polity(city.polityId) != null,
                    "第 " + day + " 天城 #" + city.id + " 指向不存在的王国 " + city.polityId);
            assertTrue(sim.polity(city.polityId).cityIds.contains(city.id),
                    "第 " + day + " 天城 #" + city.id + " 没登记在王国名下");
        }
        for (Polity polity : sim.polities()) {
            for (int cityId : polity.cityIds) {
                City city = sim.city(cityId);
                assertTrue(city != null, "第 " + day + " 天王国 #" + polity.id + " 名下有悬空城 " + cityId);
                assertEquals(polity.id, city.polityId, "第 " + day + " 天城 #" + cityId + " 归属不一致");
            }
        }

        // 2. army.strength > 0；军队的王国和家城都在
        for (Army army : sim.armies()) {
            assertTrue(army.strength > 0, "第 " + day + " 天军队 #" + army.id + " 兵力 " + army.strength);
            assertTrue(sim.polity(army.polityId) != null, "第 " + day + " 天军队指向不存在的王国");
            if (army.targetCityId != 0) {
                assertTrue(sim.city(army.targetCityId) != null,
                        "第 " + day + " 天军队 #" + army.id + " 目标城不存在");
            }
        }

        // 3. 关系对称 + 自己跟自己是 ALLIANCE
        List<Polity> all = new ArrayList<>(sim.polities());
        for (Polity x : all) {
            assertEquals(Stance.ALLIANCE, sim.stance(x.id, x.id), "第 " + day + " 天 stance(x,x) 必须是 ALLIANCE");
            for (Polity y : all) {
                assertEquals(sim.stance(x.id, y.id), sim.stance(y.id, x.id),
                        "第 " + day + " 天 stance 不对称：" + x.id + "/" + y.id);
            }
        }

        // 4. 人口 / 幸福 / tier 映射
        for (City city : sim.cities()) {
            assertTrue(city.population >= 1, "第 " + day + " 天城 #" + city.id + " 人口 " + city.population);
            assertTrue(city.happiness >= 0 && city.happiness <= 100,
                    "第 " + day + " 天城 #" + city.id + " 幸福 " + city.happiness);
            assertEquals(SimRules.tierForPopulation(city.population), city.tier,
                    "第 " + day + " 天城 #" + city.id + " tier 跟人口对不上");
            assertEquals(SimRules.wallsForTier(city.tier), city.walls,
                    "第 " + day + " 天城 #" + city.id + " 城墙跟 tier 对不上");
        }

        // 5. 同一格最多一座城，且城间距 ≥ settleMinDistance
        Set<Long> positions = new HashSet<>();
        List<City> cities = new ArrayList<>(sim.cities());
        for (City city : cities) {
            long key = ((long) city.x << 32) | (city.z & 0xFFFFFFFFL);
            assertTrue(positions.add(key),
                    "第 " + day + " 天 (" + city.x + "," + city.z + ") 上不止一座城");
        }
        for (int i = 0; i < cities.size(); i++) {
            for (int j = i + 1; j < cities.size(); j++) {
                City one = cities.get(i);
                City two = cities.get(j);
                long dx = one.x - two.x;
                long dz = one.z - two.z;
                double distance = Math.sqrt((double) (dx * dx + dz * dz));
                assertTrue(distance >= sim.settleMinDistance(),
                        "第 " + day + " 天城 #" + one.id + " 与 #" + two.id + " 只隔 "
                                + String.format("%.1f", distance) + " 格，小于 " + sim.settleMinDistance());
            }
        }

        // 6. 无悬空 id（城 / 军 / 王国 / 关系表）——能走到这里就说明 tick 没抛异常
        assertTrue(sim.day() == day, "第 " + day + " 天，day 计数对不上：" + sim.day());
    }

    // ---------------------------------------------------------------- perf

    /**
     * 相对性能门禁：平均 tick() 不得超过同机校准负载的 K 倍。
     *
     * <p>原来是「平均 tick() &lt; 2 ms」的墙钟绝对值，机器一忙就假红（2026-12-09 实测抖动
     * 2.089–2.919 ms，连 origin/master 基线自跑都红）。墙钟绝对值在这台机器上本来就贴着阈值，
     * 换个机器/加点负载就没意义了，所以改成<b>相对基线</b>：同一 JVM、同一线程里先跑一段固定校准
     * 负载量出「当下这台机器有多快」，再拿 tick 的实际耗时跟它比。机器忙时两者一起变慢，比值基本
     * 不变，红绿不再由负载决定。</p>
     *
     * <p>K 取值依据见 {@code docs/reports/flaky-wallclock-gates.md}（空载与加载两档各连跑多轮的
     * 实测比值区间，取 4 倍余量）。</p>
     */
    private static final double PERF_RATIO_LIMIT = 4.0d;

    /** 校准负载的单轮迭代数：调到单轮跟 64 城一 tick 的实际耗时同量级（本机实测见报告）。 */
    private static final int CALIBRATION_ITERATIONS = 480_000;

    /** 校准负载单轮取样数（取中位数，躲开偶发的一次 GC / 调度尖峰）。 */
    private static final int CALIBRATION_SAMPLES = 5;

    /** 校准负载的校验和：写进 volatile 字段，免得 JIT 把整段当死代码删掉。 */
    private static volatile long calibrationSink;

    /** 64 城 8 军队跑 1000 tick，正确性 + 相对性能（不得超过同机校准基线的 {@link #PERF_RATIO_LIMIT} 倍）。 */
    @Test
    void perf() {
        final int boardSize = 1024;
        final int grid = 8;            // 8×8 = 64 座城
        final int spacing = 100;
        final int origin = 150;

        // 只有这 64 个格子能建城：自动分城会一直找不到空地，城数稳定在 64
        Set<Long> allowed = new HashSet<>();
        for (int i = 0; i < grid; i++) {
            for (int j = 0; j < grid; j++) {
                allowed.add(((long) (origin + i * spacing) << 32)
                        | ((origin + j * spacing) & 0xFFFFFFFFL));
            }
        }
        SimTerrain gridTerrain = new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) {
                return allowed.contains(((long) x << 32) | (z & 0xFFFFFFFFL));
            }
        };

        SandboxSim sim = new SandboxSim(8888L, boardSize, gridTerrain);
        sim.setSettleMinDistance(50);
        int[] polities = new int[8];
        for (int p = 0; p < polities.length; p++) {
            polities[p] = sim.foundPolity("测国" + p, 0xFF000000 | (p * 0x1F1F1F));
        }
        int cityCount = 0;
        for (int i = 0; i < grid; i++) {
            for (int j = 0; j < grid; j++) {
                int x = origin + i * spacing;
                int z = origin + j * spacing;
                sim.foundCity(polities[cityCount % polities.length], x, z, 300, null);
                cityCount++;
            }
        }
        assertEquals(64, sim.cities().size(), "先摆好 64 座城");

        // 8 支军队：从 8 座不同的城各抽 20 兵，原地待命
        int armies = 0;
        for (City city : sim.cities()) {
            if (armies >= 8) {
                break;
            }
            sim.spawnArmy(city.id, 20);
            armies++;
        }
        assertEquals(8, sim.armies().size(), "先摆好 8 支军队");

        // 预热：JIT 编译、HashSet 缓存都热起来再计时
        for (int i = 0; i < 200; i++) {
            sim.tick();
        }

        int measureTicks = 1000;
        long totalNanos = 0L;
        long slowestNanos = 0L;
        int maxCities = sim.cities().size();
        int maxArmies = sim.armies().size();
        for (int i = 0; i < measureTicks; i++) {
            long start = System.nanoTime();
            sim.tick();
            long took = System.nanoTime() - start;
            totalNanos += took;
            slowestNanos = Math.max(slowestNanos, took);
            maxCities = Math.max(maxCities, sim.cities().size());
            maxArmies = Math.max(maxArmies, sim.armies().size());
        }
        double averageMillis = totalNanos / 1_000_000.0d / measureTicks;
        double slowestMillis = slowestNanos / 1_000_000.0d;

        // 相对基线：tick 测完之后立刻在同一线程里量一次「这台机器现在多快」。
        // 同一 JVM、同一循环、预热后再测；取中位数，躲开偶发的一次 GC / 线程调度尖峰。
        double baseMillis = calibrationBaselineMillis();
        double ratio = averageMillis / baseMillis;

        System.out.printf(
                "[perf] %d 城 / %d 军队，%d tick 平均 %.3f ms，最慢 %.3f ms"
                        + "（期间城数最多 %d，军队最多 %d）%n",
                sim.cities().size(), sim.armies().size(), measureTicks, averageMillis, slowestMillis,
                maxCities, maxArmies);
        System.out.printf("[perf] 实际 %.3f ms / 基准 %.3f ms = %.3f 倍（上限 K=%.1f，校准负载 %d 次迭代）%n",
                averageMillis, baseMillis, ratio, PERF_RATIO_LIMIT, CALIBRATION_ITERATIONS);
        assertTrue(averageMillis <= baseMillis * PERF_RATIO_LIMIT,
                String.format("平均 tick() %.3f ms 超过同机校准基线的 %.1f 倍："
                                + "实际 %.3f ms / 基准 %.3f ms = %.3f 倍，上限 %.1f 倍",
                        averageMillis, PERF_RATIO_LIMIT, averageMillis, baseMillis, ratio, PERF_RATIO_LIMIT));
    }

    /**
     * 量一次固定的校准负载耗时（毫秒）。
     *
     * <p>负载是定长数组上的 xorshift 混合 + 读写，跟 tick 一样吃整数运算和缓存命中，
     * 所以「机器忙 / CPU 降频 / 换台机器」时它与 tick 一起变慢，比值才是稳定量。</p>
     */
    private static double calibrationBaselineMillis() {
        int[] table = new int[4096];
        for (int i = 0; i < table.length; i++) {
            table[i] = i * 0x9E3779B1;
        }
        // 预热：跑两轮让 JIT 把这段循环编译好，读数不算进结果
        calibrationSink = calibrationWorkload(table, CALIBRATION_ITERATIONS);
        calibrationSink += calibrationWorkload(table, CALIBRATION_ITERATIONS);

        double[] samples = new double[CALIBRATION_SAMPLES];
        for (int sample = 0; sample < samples.length; sample++) {
            long start = System.nanoTime();
            calibrationSink = calibrationWorkload(table, CALIBRATION_ITERATIONS);
            samples[sample] = (System.nanoTime() - start) / 1_000_000.0d;
        }
        java.util.Arrays.sort(samples);
        return samples[samples.length / 2];
    }

    /** 固定迭代数的校准负载：定长数组 + xorshift，结果由调用方写进 volatile 字段防 DCE。 */
    private static long calibrationWorkload(int[] table, int iterations) {
        int mask = table.length - 1;
        long acc = 0x2545F4914F6CDD1DL;
        for (int i = 0; i < iterations; i++) {
            acc ^= acc << 13;
            acc ^= acc >>> 7;
            acc ^= acc << 17;
            int index = (int) acc & mask;
            table[index] += i;
            acc += table[(index * 31) & mask];
        }
        return acc;
    }
}
