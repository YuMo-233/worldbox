package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimAchievement;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.Stance;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Comparator;
import java.util.List;

/**
 * item 302「轻量终局 + 成就」的 GameTest。
 *
 * <p>纯 sim 用例：直接 {@code SimHost.detachedSandbox} 推天，不碰沙盘世界。三条用例各钉一件事：</p>
 * <ul>
 *   <li>G302a：三王国打到只剩一个 → {@code LAST_POLITY} 终局、排行榜、world_united / war_victor；</li>
 *   <li>G302b：走满天数上限 → {@code TIME_UP} 终局、排行榜排序口径、time_survivor；</li>
 *   <li>G302c：存档往返（v9）与 v8 老档补 0 路径。</li>
 * </ul>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class Item302EndingGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;

    // ------------------------------------------------------------ G302a

    /** G302a：只剩一个王国 → LAST_POLITY 终局冻结，world_united / war_victor 记解锁日。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g302a")
    public static void ending_last_polity_freezes_game(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int alpha = sim.foundPolity("甲", 0xFFFF0000);
        int beta = sim.foundPolity("乙", 0xFF0000FF);
        int gamma = sim.foundPolity("丙", 0xFF00FF00);
        int alphaCity = sim.foundCityForce(alpha, 20, 20, 1000, "甲城");
        sim.foundCityForce(beta, 100, 100, 20, "乙城");
        sim.foundCityForce(gamma, 180, 180, 20, "丙城");
        sim.setSpeed(1);

        // 还没开打：没有终局，5 条成就里只有「人口大城」够格（甲城 1000 人）
        check(sim.ending() == null, "三个王国都活着不该有终局：" + sim.ending());
        check(sim.achievements().size() == SimAchievement.COUNT, "成就应固定 5 条");
        sim.tick();
        check(sim.ending() == null, "第 1 天不该有终局");
        SimAchievement great = achievement(sim, SimAchievement.GREAT_CITY);
        check(great.unlocked(), "甲城 1000 人应解锁大城成就");
        check(great.unlockedDay() == sim.day(), "大城成就解锁日应是当天：" + great);
        check(!achievement(sim, SimAchievement.WAR_VICTOR).unlocked(), "还没打仗不该有战胜成就");

        // 灭掉丙：只剩两个王国，仍没有终局
        assault(sim, alpha, gamma, 180, 180);
        sim.tick();
        check(sim.polity(gamma) == null, "丙应该被灭了");
        check(sim.ending() == null, "还剩两个王国不该有终局：" + sim.ending());
        SimAchievement victor = achievement(sim, SimAchievement.WAR_VICTOR);
        check(victor.unlocked(), "灭国应解锁战胜成就");
        check(victor.unlockedDay() == sim.day(), "战胜成就解锁日应是灭国当天：" + victor);

        // 灭掉乙：只剩甲 → LAST_POLITY
        assault(sim, alpha, beta, 100, 100);
        sim.tick();
        check(sim.polities().size() == 1, "应该只剩一个王国，实际 " + sim.polities().size());
        SimEnding ending = sim.ending();
        check(ending != null, "只剩一个王国应产生终局");
        check(ending.kind() == SimEnding.Kind.LAST_POLITY, "终局类型应是 LAST_POLITY：" + ending.kind());
        check(ending.day() == sim.day(), "终局日应是当天：" + ending.day() + " vs " + sim.day());
        check(ending.victorPolityId() == alpha, "胜者应是甲：" + ending.victorPolityId());
        check("甲".equals(ending.victorName()), "胜者名应是甲：" + ending.victorName());
        check(ending.lastRivalPolityId() == beta, "宿敌应是最后被灭的乙：" + ending.lastRivalPolityId());
        check("乙".equals(ending.lastRivalName()), "宿敌名应是乙：" + ending.lastRivalName());
        check(ending.scoreboard().size() == 1, "只剩一个王国时排行榜只有一行");
        SimEnding.ScoreRow top = ending.scoreboard().get(0);
        check(top.rank() == 1 && top.polityId() == alpha, "排行榜头名应是甲");
        check(top.score() == top.population() + top.cityCount() * SimControl.SCORE_PER_CITY,
                "分数应是总人口 + 城数×100：" + top);
        check(ending.topScore() == top.score(), "topScore 应等于头名分数：" + ending.topScore());
        check(ending.chronicle().size() > 0, "编年史不该是空的");

        check(sim.speed() == 0, "终局后时间应该按停（速度 0），实际 " + sim.speed());
        check(achievement(sim, SimAchievement.WORLD_UNITED).unlocked(), "应解锁统一世界成就");
        check(achievement(sim, SimAchievement.WORLD_UNITED).unlockedDay() == ending.day(),
                "统一世界成就解锁日应是终局当天");

        // 终局冻结：再推一天也不能改掉已经定下的终局
        sim.tick();
        check(sim.ending() == ending || ending.equals(sim.ending()), "终局产生后不该再变：" + sim.ending());
        check(sim.ending().day() == ending.day(), "终局日不该被后面的 tick 改掉");

        done(helper, "ending_last_polity_freezes_game");
    }

    // ------------------------------------------------------------ G302b

    /** G302b：走满天数上限 → TIME_UP 终局；排行榜按分数降序，规则写死。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g302b")
    public static void ending_time_up_scores_and_order(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int alpha = sim.foundPolity("甲", 0xFFFF0000);
        int beta = sim.foundPolity("乙", 0xFF0000FF);
        int gamma = sim.foundPolity("丙", 0xFF00FF00);
        sim.foundCityForce(alpha, 20, 20, 500, "甲城");
        sim.foundCityForce(beta, 100, 100, 300, "乙城");
        sim.foundCityForce(gamma, 180, 180, 100, "丙城");
        sim.setMaxGameDays(2);
        sim.setSpeed(1);

        check(sim.maxGameDays() == 2, "天数上限应灌进去了：" + sim.maxGameDays());
        sim.tick();
        check(sim.ending() == null, "还没到天数上限不该有终局");
        sim.tick();
        SimEnding ending = sim.ending();
        check(ending != null, "走满天数上限应产生终局");
        check(ending.kind() == SimEnding.Kind.TIME_UP, "终局类型应是 TIME_UP：" + ending.kind());
        check(ending.day() == 2, "终局日应是上限那天：" + ending.day());
        List<SimEnding.ScoreRow> board = ending.scoreboard();
        check(board.size() == 3, "三个王国都在榜上，实际 " + board.size());
        for (int i = 0; i < board.size(); i++) {
            SimEnding.ScoreRow row = board.get(i);
            check(row.rank() == i + 1, "名次应从 1 起连续：" + row);
            check(row.score() == row.population() + row.cityCount() * SimControl.SCORE_PER_CITY,
                    "分数应是总人口 + 城数×100：" + row);
            if (i > 0) {
                SimEnding.ScoreRow prev = board.get(i - 1);
                check(prev.score() >= row.score(), "排行榜应按分数降序：" + prev + " / " + row);
                if (prev.score() == row.score()) {
                    check(prev.population() >= row.population(), "同分应按人口降序：" + prev + " / " + row);
                    if (prev.population() == row.population()) {
                        check(prev.polityId() < row.polityId(), "再同就按王国 id 升序：" + prev + " / " + row);
                    }
                }
            }
        }
        check(ending.victorPolityId() == board.get(0).polityId(),
                "TIME_UP 的胜者应是榜首：" + ending.victorPolityId());
        check(ending.lastRivalPolityId() == board.get(1).polityId(),
                "TIME_UP 的宿敌应是第二名：" + ending.lastRivalPolityId());
        check(ending.topScore() == board.get(0).score(), "topScore 应是榜首分数");
        check(achievement(sim, SimAchievement.TIME_SURVIVOR).unlocked(), "走满天数应解锁 time_survivor");
        check(achievement(sim, SimAchievement.TIME_SURVIVOR).unlockedDay() == ending.day(),
                "time_survivor 解锁日应是终局当天");
        check(sim.speed() == 0, "终局后时间应该按停（速度 0）");

        // 上限为 0（不限）时永远不该 TIME_UP
        SimControl open = SimHost.detachedSandbox(SEED, SIZE);
        open.setSettleMinDistance(16);
        int o1 = open.foundPolity("甲", 0xFFFF0000);
        int o2 = open.foundPolity("乙", 0xFF0000FF);
        open.foundCityForce(o1, 20, 20, 200, "甲城");
        open.foundCityForce(o2, 180, 180, 200, "乙城");
        check(open.maxGameDays() == 0, "默认应是不限天数：" + open.maxGameDays());
        open.setSpeed(1);
        for (int i = 0; i < 5; i++) {
            open.tick();
        }
        check(open.ending() == null, "不限天数的世界不该 TIME_UP：" + open.ending());

        done(helper, "ending_time_up_scores_and_order");
    }

    // ------------------------------------------------------------ G302c

    /** G302c：终局 + 5 条成就过一遍存档（v9），以及 v8 老档读回来按「还没打完 + 全未解锁」补。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g302c")
    public static void ending_and_achievements_survive_save_load(GameTestHelper helper) {
        SimControl sim = endingScene();
        SimEnding ending = sim.ending();
        check(ending != null, "前置场景应已经有终局");
        check(achievement(sim, SimAchievement.TIME_SURVIVOR).unlocked(), "前置场景应有 time_survivor");

        SimStateRecord record = sim.currentState();
        check(record.dataVersion == SimStateRecord.DATA_VERSION, "存档版本应是 " + SimStateRecord.DATA_VERSION);
        byte[] bytes = record.encode();
        SimStateRecord decodedBytes = SimStateRecord.decode(bytes);
        check(decodedBytes.endingKind == ending.kind().ordinal(), "终局类型没存下来：" + decodedBytes.endingKind);

        SimControl reloaded = SimHost.detachedSandbox(SEED, SIZE);
        reloaded.restoreState(decodedBytes);
        check(ending.equals(reloaded.ending()), "重载后的终局应与存档前一致：" + reloaded.ending());
        check(reloaded.achievements().equals(sim.achievements()),
                "重载后的 5 条成就应与存档前一致：" + reloaded.achievements());
        check(reloaded.achievements().size() == SimAchievement.COUNT, "成就应固定 5 条");
        for (int i = 0; i < SimAchievement.COUNT; i++) {
            SimAchievement a = reloaded.achievements().get(i);
            check(a.id().equals(SimAchievement.IDS.get(i)), "成就顺序应按固定表：" + a);
        }
        check(reloaded.ending().scoreboard().equals(ending.scoreboard()), "排行榜应逐项一致");
        check(reloaded.ending().chronicle().equals(ending.chronicle()), "编年史应逐项一致");

        // v8 老档：把版本写回 8 再编（encode 按 dataVersion 决定写不写 v9 块）→ 读回来应补 0
        record.dataVersion = 8;
        record.endingKind = -1;
        SimStateRecord legacy = SimStateRecord.decode(record.encode());
        check(legacy.dataVersion == 8, "v8 老档版本应保留：" + legacy.dataVersion);
        check(legacy.endingKind == -1, "v8 老档没有终局，应补 -1：" + legacy.endingKind);
        check(legacy.achievements.isEmpty(), "v8 老档没有成就块，应是空表：" + legacy.achievements.size());
        SimControl legacySim = SimHost.detachedSandbox(SEED, SIZE);
        legacySim.restoreState(legacy);
        check(legacySim.ending() == null, "v8 老档读回来应按「还没打完」：" + legacySim.ending());
        check(legacySim.achievements().size() == SimAchievement.COUNT, "老档也要有 5 条成就位");
        for (SimAchievement a : legacySim.achievements()) {
            check(!a.unlocked() && a.unlockedDay() == 0, "老档的成就应全部未解锁：" + a);
        }

        done(helper, "ending_and_achievements_survive_save_load");
    }

    // ------------------------------------------------------------ 场景与助手

    /** 三王国场景：甲 1000 人（大城）、乙丙各 20 人，天数上限 3 —— 推满 3 天拿到 TIME_UP。 */
    private static SimControl endingScene() {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int alpha = sim.foundPolity("甲", 0xFFFF0000);
        int beta = sim.foundPolity("乙", 0xFF0000FF);
        int gamma = sim.foundPolity("丙", 0xFF00FF00);
        sim.foundCityForce(alpha, 20, 20, 1000, "甲城");
        sim.foundCityForce(beta, 100, 100, 20, "乙城");
        sim.foundCityForce(gamma, 180, 180, 20, "丙城");
        sim.setMaxGameDays(3);
        sim.setSpeed(1);
        for (int i = 0; i < 3; i++) {
            sim.tick();
        }
        return sim;
    }

    /** 拿某个王国驻军最多的那座城，全军压到 targetCityId 上（下一 tick 结算战斗）。 */
    private static void assault(SimControl sim, int polityId, int targetPolityId, int x, int z) {
        sim.setStance(polityId, targetPolityId, Stance.WAR);
        City src = sim.cities().stream()
                .filter(c -> c.polityId == polityId && c.troops > 0)
                .max(Comparator.comparingInt(c -> c.troops))
                .orElse(null);
        check(src != null, "王国 " + polityId + " 没有可出兵的城");
        int targetCityId = sim.cities().stream()
                .filter(c -> c.polityId == targetPolityId)
                .mapToInt(c -> c.id).findFirst().orElse(0);
        check(targetCityId > 0, "目标王国 " + targetPolityId + " 没有城");
        int armyId = sim.spawnArmy(src.id, src.troops);
        var army = sim.army(armyId);
        army.x = x;
        army.z = z;
        army.targetCityId = targetCityId;
        army.marching = true;
    }

    private static SimAchievement achievement(SimControl sim, String id) {
        for (SimAchievement achievement : sim.achievements()) {
            if (achievement.id().equals(id)) {
                return achievement;
            }
        }
        throw new AssertionError("找不到成就：" + id);
    }

    private static void done(GameTestHelper helper, String name) {
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", name);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
