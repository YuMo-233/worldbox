package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import com.yumo233.worldbox.client.ui.LandInspection;
import com.yumo233.worldbox.net.CityTrendPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.SiteResources;
import com.yumo233.yumoai.core.YumoAiHistory;

class TrialDialogueTest {
    @Test void questionIsLastAndEarlierTextCannotBecomeCurrentFacts() {
        var previous = TrialDialogue.history(List.of(new YumoAiHistory.Entry(true, "咱们先干什么？"),
                new YumoAiHistory.Entry(false, "昨天有272粮。")));
        String prompt = TrialDialogue.prompt(previous, "幸福53，存粮143", "那大伙过得怎么样？");
        assertTrue(prompt.contains("昨天有272粮"));
        assertTrue(prompt.endsWith("那大伙过得怎么样？"));
        assertFalse(TrialDialogue.grounded("幸福53，存粮143", "现在有272粮。"));
        assertFalse(TrialDialogue.grounded("幸福53，存粮143", "已经派人种地。"));
        assertTrue(TrialDialogue.grounded("幸福53，存粮143", "幸福53，先看看这轮收成。"));
    }

    @Test void namesAnyOwnCityEvenWhenAnotherCityIsSelected() {
        var cities = List.of(policyCity(1, "东关", "expand", 8), policyCity(2, "西关", "expand", 6),
                policyCity(3, "南关", "expand", 5), policyCity(4, "北关", "expand", 7),
                policyCity(5, "北关新城", "defend", 11), policyCity(6, "河口", "muster", 9));
        var board = new SimSnapshot(42, 1, 256, 0, SimSnapshot.SELECT_CITY, 1, true, true, true, true,
                List.of(new SimSnapshot.PolityInfo(1, "山国", 0, 1, cities.size(), 46)), cities, List.of());
        var identity = new AdvisorDispatch.Identity(new PlanBinding.Scope(1, new Object(), 1, 1),
                new Object(), 1, 42);
        var binding = new FunctionIntentBinding.Context(1, 0, 1, 0, null, List.of(), List.of(), 42, 1);
        var named = new AdvisorDispatch.Turn(identity, board, SimSnapshot.SELECT_CITY, 1, null, null, "",
                "北关新城和河口现在各是什么城策，有多少驻军？", List.of(), binding);
        assertEquals(List.of(cities.get(4), cities.get(5)), TrialDialogue.namedCities(cities, named.words()));
        var facts = TrialDialogue.state(named);
        assertTrue(facts.contains("玩家点名本国北关新城"));
        assertTrue(facts.contains("当前长期城策守城，当前驻军11人"));
        assertTrue(facts.contains("当前长期城策征兵，当前驻军9人"));
        assertFalse(facts.contains("东关") || facts.contains("北关（"));
        assertTrue(facts.contains("扩张档才允许居民自行迁居分城"));
        assertTrue(facts.contains("守城和征兵档都不触发此行为"));
        assertTrue(facts.contains("不自动出击") && facts.contains("无需先改城策"));
        assertTrue(facts.contains("全国停建开关和当前临时任务是否存在未从快照核实"));

        var referred = new AdvisorDispatch.Turn(identity, board, SimSnapshot.SELECT_CITY, 1, null, null, "",
                "这城的驻军多少？", List.of(), binding);
        assertTrue(TrialDialogue.state(referred).contains("本轮所指首都东关"));
        var research = new AdvisorDispatch.Turn(identity, board, SimSnapshot.SELECT_CITY, 1, null, null, "",
                "把这座城的发展重点改成科研", List.of(), binding);
        String researchFacts = TrialDialogue.state(research);
        String researchFallback = TrialDialogue.fallbackCurrentPolicy(research, "未知");
        assertTrue(researchFallback.contains("不用改城策"), "科研是独立发展方向，不能说要先换城策");
        assertTrue(researchFallback.contains("玩家工具") && researchFallback.contains("“优先科研”"),
                "只读回退应指向玩家工具里现存的优先科研入口");
        assertTrue(researchFacts.contains("优先科研是城市的发展方向，与扩张、守城、征兵这三种长期城策独立"));
        assertTrue(researchFacts.contains("玩家确认后设置科研方向，无需切换城策"));
        assertTrue(researchFacts.contains("余粮，是额外研究加点的条件之一"));
        assertTrue(TrialDialogue.prompt("", researchFacts, research.words()).endsWith(research.words()));
        assertEquals("不确定", TrialDialogue.fallbackCurrentPolicy(named, "不确定"));
        assertTrue(TrialDialogue.fallbackCurrentPolicy(referred, "不确定").startsWith("东关现在是扩张，有8名驻军"));
        var question = new AdvisorDispatch.Turn(identity, board, SimSnapshot.SELECT_CITY, 1, null, null, "",
                "咱们这城现在什么情况啊，我想让守军平时就留在城里，你会怎么安排？", List.of(), binding);
        assertTrue(TrialDialogue.fallbackCurrentPolicy(question, "不确定").contains("可以改成守城"));
        var historical = new AdvisorDispatch.Turn(identity, board, SimSnapshot.SELECT_CITY, 1, null, null, "",
                "上次让东关改成守城，改完时有多少驻军？", List.of(), binding);
        assertEquals("未找到回执", TrialDialogue.fallbackCurrentPolicy(historical, "未找到回执"));

        var food = new AdvisorDispatch.Turn(identity, board, SimSnapshot.SELECT_CITY, 1, null, null, "",
                "北关新城现在还有多少粮？", List.of(), binding);
        String supply = TrialDialogue.state(food, "supply");
        assertTrue(supply.startsWith("北关新城"));
        assertFalse(supply.contains("东关") || supply.contains("第42天"));
        String auto = TrialDialogue.state(food, "auto");
        assertTrue(auto.startsWith("北关新城当前城策为守城"));
        assertFalse(TrialDialogue.grounded(auto, "因为守军不会自行出兵，所以这里不会分城。"));
        assertTrue(TrialDialogue.grounded(auto, "北关新城当前是守城，居民不会自行迁居分城。"));
    }

    @Test void aHistoricalPolicyChangeAndTheCurrentPolicyAreSeparate() {
        var oldChange = TrialDialogue.history(List.of(new YumoAiHistory.Entry(true, "上次请把北关改成守城。")));
        var latest = TrialDialogue.city(policyCity(3, "北关", "expand", 7));
        var prompt = TrialDialogue.prompt(oldChange, latest, "现在还是守城吗？");
        assertTrue(prompt.contains("前几轮对话，仅供理解追问"));
        assertTrue(prompt.contains("现在还是守城吗？"));
        assertTrue(latest.contains("当前长期城策扩张，当前驻军7人"));
        assertFalse(latest.contains("守城"));
        assertTrue(TrialDialogue.ROLE.contains("问上次有没有改、改了什么，用对应游戏凭据"));
    }

    private static SimSnapshot.CityInfo policyCity(int id, String name, String policy, int troops) {
        return new SimSnapshot.CityInfo(id, 1, name, id, 0, 80, 400, troops, 53, 0, 2, 2, 5, policy);
    }

    @Test void automaticSortiesDoNotDependOnColonization() {
        var city = policyCity(3, "北关", "defend", 10);
        String facts = TrialDialogue.sortieFacts(city, "这座城还会自己出兵吗？");
        assertTrue(facts.contains("守军不自动出击"));
        assertTrue(TrialDialogue.grounded(facts, "不会，北关守军不会自动出击。"));
        assertFalse(TrialDialogue.grounded(facts, "不会，主动出击要满足分城条件。"));
        assertFalse(TrialDialogue.grounded(facts, "这座城会自己派兵。"));
        assertEquals("", TrialDialogue.sortieFacts(city, "自己出兵和分城都停了吗？"));
        assertEquals("", TrialDialogue.sortieFacts(city, "如果改成扩张会自己出兵吗？"));
    }

    @Test void comparesTheSameCityAndSeparatesFoodBeforeAndAfterDinner() {
        var city = new SimSnapshot.CityInfo(1, 1, "南城", 21, 40, 80, 272, 8, 53, 0, 2, 2, 5);
        String facts = TrialDialogue.city(city) + TrialDialogue.comparison(city, "改成守城会多耗多少？留种还够吗？");
        assertTrue(facts.contains("扩张每天耗粮64，假如改成守城则每天耗粮60，每天少4粮"));
        assertTrue(facts.contains("扣一天口粮64后剩208粮。扣粮后留种线是160粮，扣粮前总量才是224粮"));
        assertFalse(TrialDialogue.grounded(facts, "若需留种，需确保扣口粮后剩余至少224粮。"));
        assertFalse(TrialDialogue.grounded(facts, "可以考虑守城，请确认是否接受。"));
        assertFalse(TrialDialogue.grounded(facts + "守城加强城防", "建议改成守城，但会多耗粮。"));
        assertTrue(TrialDialogue.grounded(facts, "改成守城后每天能少吃4粮。"));
        assertTrue(TrialDialogue.grounded(facts, "现在每天吃64粮，改成守城后每天吃60粮。"));
        assertFalse(TrialDialogue.grounded(facts, "现在每天吃60粮，改成守城后每天吃64粮。"));
        assertFalse(TrialDialogue.grounded(facts, "改成守城后每天吃64粮。"));
        assertEquals("", TrialDialogue.comparison(city, "现在几点了？"));
        String current = facts + TrialDialogue.holdingFacts(city);
        assertTrue(current.contains("整天数不变"));
        assertFalse(TrialDialogue.grounded(current, "改守城能多撑1天。"));
        assertFalse(TrialDialogue.grounded(current, "守城模式已锁定。"));
        assertFalse(TrialDialogue.grounded(current, "当前城策为扩张，守军不会自动出击。"));
        assertTrue(TrialDialogue.grounded(current, "改成守城后守军不会自动出击。"));
        assertFalse(PolicyAdvice.clarification("让北关自己守着，别派兵出去打").isEmpty());
        assertTrue(PolicyAdvice.clarification("想让城里的人守着，别出击，该怎么安排？").isEmpty());
    }

    @Test void distinguishesReserveFromHungerAndFutureFromPast() {
        var city = new SimSnapshot.CityInfo(1, 1, "南城", 21, 40, 80, 143, 8, 53, 0, 2, 2, 5);
        String facts = TrialDialogue.city(city);
        assertTrue(facts.contains("幸福53"));
        assertTrue(facts.contains("每日消耗64"));
        assertTrue(facts.contains("若到日结"));
        assertFalse(facts.contains("断粮"));
    }

    @Test void separatesDailyNeedsSeedReserveAndConfirmation() {
        var city = new SimSnapshot.CityInfo(1, 1, "南城", 21, 40, 80, 400, 8, 50, 0, 2, 2, 5);
        String facts = TrialDialogue.city(city);
        assertTrue(facts.contains("能吃6整天"));
        assertTrue(facts.contains("留种需要160粮"));
        assertTrue(facts.contains("至少有224粮才能在扣掉口粮后仍够留种"));
        String example = "按你说的量，够吃一天。吃完不够留种，也不会因此扣幸福。";
        assertFalse(TrialDialogue.grounded(facts, example));
        assertTrue(TrialDialogue.grounded(facts + TrialDialogue.estimate(city, "只有一百粮"), example));
        assertTrue(TrialDialogue.grounded(facts, "不算新收成，够吃6整天。"));
        assertTrue(TrialDialogue.grounded(facts, "目前存粮 400，够吃 6 天。"));
        assertFalse(TrialDialogue.grounded(facts, "目前存粮 160，够吃 6 天。"));
        assertFalse(TrialDialogue.grounded(facts, "留种线为224粮。"));
        assertTrue(TrialDialogue.grounded(facts, "留种线是160粮。"));
        assertFalse(TrialDialogue.grounded(facts, "立刻执行守城令。"));
        assertFalse(TrialDialogue.grounded(facts, "幸福值卡在50点涨不上去。"));
        assertFalse(TrialDialogue.grounded(facts, "尚未达到留种标准。"));
        assertFalse(TrialDialogue.grounded(facts, "已确认将南城的城策从扩张改为守城。"));
        assertFalse(TrialDialogue.grounded(facts, "**已 确 认**"));
    }

    @Test void adviceCannotInventFoodOrPromiseTheNextHarvest() {
        String facts = "本地食物只来自麦田收割和狩猎入库。下次收获时间和数量未知。";
        assertFalse(TrialDialogue.grounded(facts, "建议派人去采集野果。"));
        assertFalse(TrialDialogue.grounded(facts, "肯定赶得上收成。"));
        assertTrue(TrialDialogue.grounded(facts, "还不知道下批麦子何时成熟，先看有没有熟麦可收。"));
    }

    @Test void validatesMeaningOfKnownGrainNumbers() {
        var city = new SimSnapshot.CityInfo(1, 1, "南城", 21, 40, 80, 196, 8, 50, 0, 2, 2, 5);
        String facts = TrialDialogue.city(city);
        assertTrue(TrialDialogue.grounded(facts, "粮食库存是196，留种线是160粮。"));
        assertTrue(TrialDialogue.grounded(facts, "日结前至少有224粮，才能吃完还够留种。"));
        assertFalse(TrialDialogue.grounded(facts, "粮食库存是160。"));
        assertFalse(TrialDialogue.grounded(facts, "留种线是196粮。"));
        assertFalse(TrialDialogue.grounded(facts, "日结前至少有160粮，才能吃完还够留种。"));
        assertFalse(TrialDialogue.grounded(facts, "每天吃196粮。"));
    }

    @Test void topicalFallbackUsesOnlyTheFirstTwoVerifiedSentences() {
        String facts = "地表有铁矿。到矿点的路还没查清。随队记录详情。";
        assertEquals("地表有铁矿。到矿点的路还没查清。", TrialDialogue.fallback("mine", facts));
        assertEquals("这次还没查到科研进度。", TrialDialogue.fallback("research", ""));
        assertEquals("矿点情况尚未核实。", TrialDialogue.fallback("mine", "矿点情况尚未核实"));
        assertEquals("这次还没查到你问的情况。", TrialDialogue.fallback(null, null));
    }

    @Test void rejectsUnsupportedResearchMiningAndSowingClaims() {
        assertFalse(TrialDialogue.grounded("", "设为科研方向需要满足和平、人口和粮食条件。"));
        assertFalse(TrialDialogue.grounded("", "当前长期城策为扩张，无法直接切换为科研。科研需单独下达指令，但需满足留足口粮与种粮、有余粮等条件，且受当前城策限制。"));
        assertTrue(TrialDialogue.grounded("", "优先科研不受当前城策限制。"));
        assertFalse(TrialDialogue.grounded("", "当前长期城策为扩张，无法直接切换为科研。"));
        assertTrue(TrialDialogue.grounded("", "并非不能直接改成科研。"));
        assertTrue(TrialDialogue.grounded("", "设置科研方向不需要和平。日结有余粮时才可能额外加点。"));
        assertTrue(TrialDialogue.grounded("", "优先科研无需换城策。自主分城仍需要和平和留粮。"));
        assertFalse(TrialDialogue.grounded("当前科技点2。", "再研究就能解锁科技树。"));
        assertFalse(TrialDialogue.grounded("当前科技点2。", "可以建造研究院提升科研。"));
        assertTrue(TrialDialogue.grounded("当前科技点2。", "目前不能解锁科技树。"));
        assertFalse(TrialDialogue.grounded("矿点只讨论矿物。", "建议先开田。"));
        assertTrue(TrialDialogue.grounded("矿点只讨论矿物。", "矿点得先查通路，不建议开田。"));
        assertFalse(TrialDialogue.grounded("查到露天铁矿。", "建议建造矿井。"));
        assertFalse(TrialDialogue.grounded("有空田可以补种。", "补种马上就能补充粮食。"));
        assertTrue(TrialDialogue.grounded("有空田可以补种。", "补种不能马上补粮，要等麦子成熟。"));
        assertFalse(TrialDialogue.grounded("地表有煤。", "我无法回答你的问题。"));
    }

    @Test void readingAConfirmationRequirementDoesNotSelectAnOlderReceipt() {
        var withdrawn = new TrialReceipts.View("改守城", TrialReceipts.State.WITHDRAWN, "");
        String facts = "现场仍需确认矿物和通路。";
        var checked = TrialReply.check(facts, "矿点还需现场核实，请先确认通路。", List.of(withdrawn), false);
        assertTrue(checked.issue().isEmpty());
        assertNull(checked.retry());
        assertFalse(TrialReply.check(facts, "【进度9】已撤回。", List.of(withdrawn), false).issue().isEmpty());
        assertTrue(TrialReply.check(facts, "守城已撤回。", List.of(withdrawn), false).issue().isEmpty());
    }

    @Test void usesOnlyOwnCompletedDaysAndNeverCallsMissingDataZero() {
        var city = new CityTrend(2, "南城", List.of(
                new CityTrend.Day(1, 80, 336, 8, 0, 64, List.of()),
                new CityTrend.Day(2, 80, 400, 8, 128, 64, List.of()),
                new CityTrend.Day(3, 80, 648, 8, 312, 64, List.of())));
        var result = new CityTrendPayload.Result(CityTrendPayload.Status.OK, 1, List.of(city), false);
        String ledger = TrialDialogue.ledger(result, 1, 2, 2);
        assertTrue(ledger.contains("实际收粮128，应扣口粮64") && ledger.contains("平均每天约收64、应扣64"));
        assertFalse(ledger.contains("312"));
        assertEquals("", TrialDialogue.ledger(result, 1, 2, 0));
        assertEquals("", TrialDialogue.ledger(result, 2, 2, 2));
        assertEquals("", TrialDialogue.ledger(result, 1, 1, 2));
        assertEquals("", TrialDialogue.ledger(null, 1, 2, 2));
        String trend = TrialDialogue.trend(result, 1, 2, 1);
        assertTrue(trend.contains("第 2 天") && trend.contains("产粮 128"));
        assertFalse(trend.contains("312") || trend.contains("336"));
        assertEquals("", TrialDialogue.trend(result, 2, 2, 1));
    }

    @Test void grainComparisonUsesTheClosingBalanceWithoutChangingTheSnapshot() {
        var c = new SimSnapshot.CityInfo(1, 1, "南城", 21, 40, 80, 400, 8, 50, 0, 2, 2, 5);
        var sample = TrialDialogue.estimate(c, "要是只有一百粮，够这八十口人吃一天吗？");
        assertTrue(sample.contains("够吃一天，余36粮，未达留种线，粮食项幸福不变"));
        assertFalse(TrialDialogue.grounded(sample, "够吃一天，但会因口粮不足扣掉两点幸福。"));
        assertTrue(TrialDialogue.grounded(sample, "够吃一天，余36粮，不扣幸福。"));
        assertTrue(TrialDialogue.estimate(c, "63 份粮").contains("缺1粮"));
        assertTrue(TrialDialogue.estimate(c, "64粮").contains("余0粮，未达留种线"));
        assertTrue(TrialDialogue.estimate(c, "224粮").contains("余160粮，够留种"));
        assertEquals("", TrialDialogue.estimate(c, "我有100粮还是120粮？"));
        assertEquals("", TrialDialogue.estimate(c, "-20粮"));
        assertEquals("", TrialDialogue.estimate(c, "八十口人"));
        assertEquals(400, c.food());
    }

    @Test void clockIsAutomaticAndSeedShortfallDoesNotImplyFamine() {
        String facts = TrialDialogue.clock(1) + "不足留种不等于断粮";
        assertTrue(TrialDialogue.clock(0).contains("继续游戏"));
        assertFalse(TrialDialogue.grounded(facts, "点 Dev 城即可推进一天。"));
        assertFalse(TrialDialogue.grounded(facts, "我会明天告诉你。"));
        assertFalse(TrialDialogue.grounded(facts, "若不足则断粮。"));
        assertTrue(TrialDialogue.grounded(facts, "等时钟走到明天，再问我收了多少就行。"));
    }

    @Test void distinguishesNearbyWaterFromConfirmedIrrigation() {
        var unknown = OptionalInt.empty();
        var reading = new LandInspection.Reading(15, 36, LandInspection.Terrain.GRASS,
                Optional.of(new SiteResources(3, 0, 0)), unknown, unknown, unknown, unknown);
        String ground = TrialDialogue.land(reading);
        assertTrue(ground.contains("草地"));
        assertTrue(ground.contains("约3格"));
        assertTrue(ground.contains("现场核实"));
        assertTrue(TrialDialogue.land(new LandInspection.Reading(2, 2, LandInspection.Terrain.WATER,
                Optional.empty(), unknown, unknown, unknown, unknown)).contains("不能在水面"));
    }
}
