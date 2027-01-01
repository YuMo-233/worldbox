package com.yumo233.worldbox.advisor;

import java.util.List;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.yumo233.worldbox.advisor.PlayerGoals.*;

class PlayerGoalsTest {
    @Test void ordinarySpeechKeepsLocalWorkSeparateFromSettling() {
        assertTrue(AdvisorTurn.verifyUnconfirmed("臣已在您城里安排开始伐木作业，无需外出，材料即刻产出。").contains("没有取得"));
        assertEquals(WOOD, parse("帮我备一批造房用的原料，先从城外的林子里弄些来。"));
        assertEquals(ADVICE, parse("水边不行就往内陆看看，有没有走得到的地方能让咱们建个新村？"));
        assertEquals(MINE_REPORT, parse("从雷鸣堡出发的小队到铁矿了吗，矿现在归咱们了吗？"));
        assertEquals(MINE, parse("现在再找找城附近有没有能占的矿，有的话就占下来。"));
        assertEquals(WOOD, parse("伐木"));
        assertEquals(HUNT, parse("打猎"));
        assertEquals(FARM, parse("种田"));
        assertEquals(RELIEF, parse("救荒"));
        assertEquals(MINE, parse("占矿"));
        assertEquals(HUNT_REPORT, parse("刚才出去打猎的人回来了吗，有没有带回肉？"));
        assertEquals(HELP, parse("我们干什么好"));
        assertEquals(HELP, parse("那我们到底能干啥啊"));
        assertEquals(WOOD, parse("帮我把附近的树砍一下"));
        assertEquals(WOOD, parse("清除旁边的树木"));
        assertEquals(FARM, parse("让粮食增产"));
        assertEquals(RELIEF, parse("你到底能干什么快点救一下我们呀我们的纯粮都要没了我们要饿死了"));
        assertEquals(EXPAND, parse("你帮我把最近的肥沃土弟给占了然后在上面开垦"));
        assertEquals(EXPAND, parse("我要扩张城市"));
        assertEquals(HUNT, parse("出去打几只羊回来"));
        assertEquals(HUNT, parse("狩猎"));
        assertEquals(FARM, parse("军师，咱们这水边能不能先想办法让庄稼多收一点？"));
        assertEquals(HUNT, parse("再叫几个会打猎的去城外转转，看看能不能带些肉回来。"));
        assertEquals(MINE, parse("占领一个矿点"));
        assertEquals(DIPLOMACY, parse("向山国宣战"));
        assertEquals(DIPLOMACY, parse("要求海国成为我们的附庸"));
        assertEquals(DIPLOMACY, parse("攻打云港"));
        assertEquals(DIPLOMACY, parse("和山国结盟"));
    }

    @Test void legacyMiningOrdersAndCivilianTrialWorkUseSeparateIntents() {
        assertEquals(MINE, parse("请派兵保护采矿点"));
        assertEquals(MINE_REPORT, parse("采矿了吗？"));
        assertFalse(jobs.contains("采矿"));
        assertTrue(jobs.contains("占矿"));

        String civilianOrder = "请派居民去采铁";
        assertNull(parse(civilianOrder));
        assertEquals(civilianOrder, CivicOrders.authorize(CivicIntent.Action.ORE, civilianOrder));
    }

    @Test void noOrdersForDiscussionOrNegatives() {
        for (String words : List.of("不要砍树", "暂时别去打猎", "如果粮够就砍树", "先不占矿点",
                "明天再打猎", "怎么打猎？", "砍树需要什么？", "我们要不要攻打云港", "你为什么不去砍树",
                "你说的打猎什么意思", "等到明天才砍树", "你能不能给我讲讲打猎？", "你说可以砍树吗？")) {
            var g = parse(words);
            assertTrue(g == null || g == HELP || g == ADVICE || g == CLARIFY, words + " => " + g);
        }
    }

    @Test void goalBindsToRoundAndHomeAndReportsNoNegativeInventory() {
        var sim = new SandboxSim(9L, 512);
        int self = sim.foundPolity("山国", 1), other = sim.foundPolity("海国", 2);
        var home = sim.city(sim.foundCityForce(self, 50, 60, 80, "云港"));
        int foreign = sim.foundCityForce(other, 400, 390, 80, "花城");
        home.food = -27;
        assertSame(home, home(sim, self, "清除旁边的树木", 0));
        assertThrows(IllegalArgumentException.class, () -> home(sim, self, "伐木", foreign));
        assertThrows(IllegalArgumentException.class, () -> home(sim, self, "花城去砍树", 0));
        var args = List.of("3", "1", "0", "我们干什么好", AiActionService.CONFIRMED);
        String advice = run(null, sim, self, 3, args);
        assertTrue(advice.contains("缺口 27") && !advice.contains("-27"));
        assertThrows(IllegalArgumentException.class, () -> run(null, sim, self, 4, args));
        assertThrows(IllegalArgumentException.class, () -> run(null, sim, other, 3, args));
        assertThrows(IllegalArgumentException.class, () -> run(null, sim, self, 3, args.subList(0,4)));
        sim.foundCityForce(self, 220, 260, 80, "星港");
        assertThrows(IllegalArgumentException.class, () -> home(sim, self, "伐木", 0));
        assertSame(home, home(sim, self, "让云港去伐木", 0));
    }

    @Test void cityReferenceRequiresTheFrozenLocalCity() {
        var sim = new SandboxSim(9L, 512);
        int self = sim.foundPolity("山国", 1), other = sim.foundPolity("海国", 2);
        var home = sim.city(sim.foundCityForce(self, 50, 60, 80, "云港"));
        int foreign = sim.foundCityForce(other, 400, 390, 80, "花城");
        for (String reference : List.of("这座城", "那座城", "刚才那座城", "另一座城", "另外一座城")) {
            String words = "请让" + reference + "派人打猎";
            assertSame(home, home(sim, self, words, home.id));
            var problem = assertThrows(IllegalArgumentException.class, () -> home(sim, self, words, 0));
            assertTrue(problem.getMessage().contains("点一下"));
            assertThrows(IllegalArgumentException.class, () -> home(sim, self, words, foreign));
        }
        int second = sim.foundCityForce(self, 220, 260, 80, "星港");
        assertThrows(IllegalArgumentException.class, () -> home(sim, self, "让这座城云港派人伐木", second));
        assertSame(home, home(sim, self, "从城#" + home.id + "派人伐木", home.id));
        assertThrows(IllegalArgumentException.class, () -> home(sim, self, "让青岚城暂停开拓", home.id));
    }
}
