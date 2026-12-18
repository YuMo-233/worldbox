package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.advisor.WorldVoice.CityRead;
import com.yumo233.worldbox.advisor.WorldVoice.EventRead;
import com.yumo233.worldbox.advisor.WorldVoice.Kind;
import com.yumo233.worldbox.advisor.WorldVoice.PolityRead;
import com.yumo233.worldbox.advisor.WorldVoice.Reading;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimTerrain;

/**
 * {@link WorldVoice} 的规则测试（Item 373 Phase 2A）。
 *
 * <p>钉死四件事：冷却 2 天、各阈值（renown 5 / happiness 30 与 70 / 事件种类）、
 * 句库每条模板都出句且填的是真实名字、候选取最重只出 1 句。全程纯读数，不碰 LLM。</p>
 */
class WorldVoiceTest {

    private static final int SELF = 1;
    private static final int FOE = 2;
    private static final int OTHER = 3;
    private static final String SELF_NAME = "赤国";
    private static final String FOE_NAME = "北原国";
    private static final String CITY = "赤岸城";
    private static final String FOE_CITY = "北原城";

    private static Reading frame(long day, int renown, int happiness) {
        return frame(day, renown, happiness, List.of());
    }

    private static Reading frame(long day, int renown, int happiness, List<EventRead> events) {
        return new Reading(day, SELF,
                List.of(new PolityRead(SELF, SELF_NAME, renown),
                        new PolityRead(FOE, FOE_NAME, 10),
                        new PolityRead(OTHER, "西邻国", 10)),
                List.of(new CityRead(11, SELF, CITY, happiness),
                        new CityRead(12, FOE, FOE_CITY, 50)),
                events);
    }

    @Test
    void firstReadingOnlyRecordsBaseline() {
        WorldVoice voice = new WorldVoice();
        assertTrue(voice.onReading(frame(10, 50, 80)).isEmpty(), "第一帧只记基线，不出句");
    }

    @Test
    void cooldownNeedsTwoDayGapBetweenTwoUtterances() {
        WorldVoice voice = new WorldVoice();
        voice.onReading(frame(10, 50, 80));

        Optional<String> first = voice.onReading(frame(11, 60, 80));
        assertTrue(first.isPresent(), "声望 +10，第一次出句不受冷却约束");
        assertTrue(first.get().contains(SELF_NAME), "句子里要用真实国名：" + first.get());

        assertTrue(voice.onReading(frame(12, 72, 80)).isEmpty(), "上一次出句在 day 11，day 12 差 1 天 < 2 不出句");
        Optional<String> again = voice.onReading(frame(13, 80, 80));
        assertTrue(again.isPresent(), "day 13 与 day 11 差 2 天，可以再出句");
        assertTrue(again.get().contains(SELF_NAME), "句子里要用真实国名：" + again.get());
    }

    @Test
    void renownChangeThresholdIsFiveInBothDirections() {
        WorldVoice below = new WorldVoice();
        below.onReading(frame(1, 50, 80));
        assertTrue(below.onReading(frame(3, 54, 80)).isEmpty(), "声望 +4 < 5 不触发");
        assertTrue(below.onReading(frame(5, 59, 80)).isPresent(), "相对上次读数 +5 触发");

        WorldVoice up = new WorldVoice();
        up.onReading(frame(1, 50, 80));
        Optional<String> rise = up.onReading(frame(3, 55, 80));
        assertTrue(rise.isPresent(), "声望 +5 触发");
        assertTrue(rise.get().contains(SELF_NAME), "用真实国名：" + rise.get());
        assertTrue(rise.get().contains("涨") || rise.get().contains("高"), "涨要说涨：" + rise.get());
        assertFalse(rise.get().contains("跌"), "涨不能写成跌：" + rise.get());

        WorldVoice down = new WorldVoice();
        down.onReading(frame(1, 50, 80));
        Optional<String> fall = down.onReading(frame(3, 45, 80));
        assertTrue(fall.isPresent(), "声望 -5 触发");
        assertTrue(fall.get().contains(SELF_NAME), "用真实国名：" + fall.get());
        assertTrue(fall.get().contains("跌") || fall.get().contains("落"), "跌要说跌：" + fall.get());
        assertFalse(fall.get().contains("涨"), "跌不能写成涨：" + fall.get());
    }

    @Test
    void happinessCrossesThirtyAndSeventyInBothDirections() {
        // <30 → >=30：民怨缓和
        String eased = speakHappiness(29, 30);
        assertTrue(eased.contains(CITY), "用真实城名：" + eased);
        assertTrue(eased.contains("缓和") || eased.contains("怨气散"), "民怨缓和：" + eased);

        // >=30 → <30：民怨起
        String angry = speakHappiness(30, 29);
        assertTrue(angry.contains(CITY), "用真实城名：" + angry);
        assertTrue(angry.contains("怨"), "民怨起：" + angry);

        // <70 → >=70：民喜
        String joy = speakHappiness(69, 70);
        assertTrue(joy.contains(CITY), "用真实城名：" + joy);
        assertTrue(joy.contains("喜"), "民喜：" + joy);

        // >=70 → <70：民喜退
        String joyGone = speakHappiness(70, 69);
        assertTrue(joyGone.contains(CITY), "用真实城名：" + joyGone);
        assertTrue(joyGone.contains("淡") || joyGone.contains("笑声少"), "民喜退：" + joyGone);

        // 没跨线：30→31、29→29、70→71、71→70 都不触发
        assertTrue(speakHappinessOptional(30, 31).isEmpty(), "30→31 没跨线");
        assertTrue(speakHappinessOptional(29, 29).isEmpty(), "29→29 没跨线");
        assertTrue(speakHappinessOptional(70, 71).isEmpty(), "70→71 没跨线");
        assertTrue(speakHappinessOptional(71, 70).isEmpty(), "71→70 没跨线");
    }

    private static String speakHappiness(int from, int to) {
        Optional<String> line = speakHappinessOptional(from, to);
        assertTrue(line.isPresent(), "happiness " + from + " → " + to + " 应该出句");
        return line.get();
    }

    private static Optional<String> speakHappinessOptional(int from, int to) {
        WorldVoice voice = new WorldVoice();
        voice.onReading(frame(1, 50, from));
        return voice.onReading(frame(3, 50, to));
    }

    @Test
    void newCityWithNoPreviousReadingIsIgnored() {
        WorldVoice voice = new WorldVoice();
        voice.onReading(frame(1, 50, 80));
        Reading next = new Reading(3, SELF,
                List.of(new PolityRead(SELF, SELF_NAME, 50)),
                List.of(new CityRead(11, SELF, CITY, 80),
                        new CityRead(99, SELF, "新城", 95)),
                List.of());
        assertTrue(voice.onReading(next).isEmpty(), "没上一帧读数的城不比阈值");
    }

    @Test
    void battleEventsGiveVictoryOrDefeatWithRealPolityName() {
        // 攻方是我方，伤亡 2 对 10，没破城：胜仗
        String win = speakEvent(new EventRead(3, SimEventKind.BATTLE, SELF, FOE,
                List.of("2", "10", "0")));
        assertTrue(win.contains(FOE_NAME), "用真实国名：" + win);
        assertTrue(win.contains("打赢"), "胜仗：" + win);
        assertFalse(win.contains("没打赢") || win.contains("失利"), "胜仗不能写成败仗：" + win);

        // 攻方是我方，伤亡 10 对 2，没破城：败仗
        String lose = speakEvent(new EventRead(3, SimEventKind.BATTLE, SELF, FOE,
                List.of("10", "2", "0")));
        assertTrue(lose.contains(FOE_NAME), "用真实国名：" + lose);
        assertTrue(lose.contains("没打赢") || lose.contains("失利"), "败仗：" + lose);

        // 我方守城被破：败仗
        String loseAsDefender = speakEvent(new EventRead(3, SimEventKind.BATTLE, FOE, SELF,
                List.of("1", "9", "1")));
        assertTrue(loseAsDefender.contains(FOE_NAME), "用真实国名：" + loseAsDefender);
        assertTrue(loseAsDefender.contains("没打赢") || loseAsDefender.contains("失利"),
                "守城被破算败仗：" + loseAsDefender);
    }

    @Test
    void cityCapturedEventGivesCityLostOrCityTaken() {
        String lost = speakEvent(new EventRead(3, SimEventKind.CITY_CAPTURED, FOE, SELF,
                List.of("望北城", FOE_NAME, SELF_NAME)));
        assertTrue(lost.contains("望北城"), "用真实城名：" + lost);
        assertTrue(lost.contains(FOE_NAME), "用真实国名：" + lost);
        assertTrue(lost.contains("陷落") || lost.contains("没能守住"), "城陷：" + lost);

        String taken = speakEvent(new EventRead(3, SimEventKind.CITY_CAPTURED, SELF, FOE,
                List.of("望北城", SELF_NAME, FOE_NAME)));
        assertTrue(taken.contains("望北城"), "用真实城名：" + taken);
        assertTrue(taken.contains(FOE_NAME), "用真实国名：" + taken);
        assertTrue(taken.contains("攻下") || taken.contains("城门已开"), "得城：" + taken);
    }

    @Test
    void warAllianceAndPeaceEventsSpeakWithRealPolityName() {
        String declared = speakEvent(new EventRead(3, SimEventKind.WAR_DECLARED, FOE, SELF,
                List.of(FOE_NAME, SELF_NAME)));
        assertTrue(declared.contains(FOE_NAME), "用真实国名：" + declared);
        assertTrue(declared.contains("战书") || declared.contains("开战"), "被宣战：" + declared);

        String sent = speakEvent(new EventRead(3, SimEventKind.WAR_DECLARED, SELF, FOE,
                List.of(SELF_NAME, FOE_NAME)));
        assertTrue(sent.contains(FOE_NAME), "用真实国名：" + sent);
        assertTrue(sent.contains("递了战书") || sent.contains("战书已经送出"), "我国宣战：" + sent);

        String alliance = speakEvent(new EventRead(3, SimEventKind.ALLIANCE_FORMED, SELF, FOE,
                List.of(SELF_NAME, FOE_NAME)));
        assertTrue(alliance.contains(FOE_NAME), "用真实国名：" + alliance);
        assertTrue(alliance.contains("盟"), "结盟：" + alliance);

        String peace = speakEvent(new EventRead(3, SimEventKind.WAR_ENDED, SELF, FOE,
                List.of(SELF_NAME, FOE_NAME)));
        assertTrue(peace.contains(FOE_NAME), "用真实国名：" + peace);
        assertTrue(peace.contains("罢了兵") || peace.contains("收了兵"), "和约：" + peace);
    }

    @Test
    void oldOrUnrelatedEventsDoNotTrigger() {
        WorldVoice voice = new WorldVoice();
        voice.onReading(frame(3, 50, 80));
        // 事件发生在上一次读数之前，不算「最近的新事件」
        Reading old = frame(5, 50, 80, List.of(new EventRead(2, SimEventKind.WAR_DECLARED, FOE, SELF,
                List.of(FOE_NAME, SELF_NAME))));
        assertTrue(voice.onReading(old).isEmpty(), "比上次读数旧的事件不再触发");

        // 别国之间的战争跟玩家无关，不触发
        WorldVoice other = new WorldVoice();
        other.onReading(frame(1, 50, 80));
        Reading unrelated = frame(3, 50, 80, List.of(new EventRead(3, SimEventKind.WAR_DECLARED,
                FOE, OTHER, List.of(FOE_NAME, "西邻国"))));
        assertTrue(other.onReading(unrelated).isEmpty(), "没牵涉玩家政体的事件不触发");
    }

    private static String speakEvent(EventRead event) {
        WorldVoice voice = new WorldVoice();
        voice.onReading(frame(1, 50, 80));
        Optional<String> line = voice.onReading(frame(event.day(), 50, 80, List.of(event)));
        assertTrue(line.isPresent(), event.kind() + " 应该出句");
        return line.get();
    }

    @Test
    void heaviestCandidateWinsAndOnlyOneSentenceIsSpoken() {
        WorldVoice voice = new WorldVoice();
        voice.onReading(frame(1, 50, 85));
        Reading heavy = new Reading(4, SELF,
                List.of(new PolityRead(SELF, SELF_NAME, 60), // 声望 +10
                        new PolityRead(FOE, FOE_NAME, 10)),
                List.of(new CityRead(11, SELF, CITY, 60)), // 85 → 60：民喜退
                List.of(new EventRead(4, SimEventKind.CITY_CAPTURED, FOE, SELF,
                        List.of("望北城", FOE_NAME, SELF_NAME)))); // 城陷
        Optional<String> line = voice.onReading(heavy);
        assertTrue(line.isPresent());
        assertTrue(line.get().contains("望北城"), "城陷最重，只出这一条：" + line.get());
        assertFalse(line.get().contains(CITY), "不能把民喜退或声望句也一起说：" + line.get());
        assertEquals(1, line.get().chars().filter(ch -> ch == '。').count(),
                "一次只出一句：" + line.get());
    }

    @Test
    void everyTemplateSpeaksWithRealNamesAndReadsLikePlainChinese() {
        assertTrue(WorldVoice.templateCount() >= 8, "句库至少 8 条模板，实际 " + WorldVoice.templateCount());
        String name = "赤岸城";
        String other = "北原国";
        for (Kind kind : Kind.values()) {
            List<String> templates = WorldVoice.templateTexts(kind);
            assertFalse(templates.isEmpty(), kind + " 必须有模板");
            for (int i = 0; i < templates.size(); i++) {
                String line = WorldVoice.format(kind, i, name, other);
                if (kind == Kind.CITY_LOST || kind == Kind.CITY_TAKEN) {
                    assertTrue(line.contains(name), kind + " 要填真实城名：" + line);
                    assertTrue(line.contains(other), kind + " 要填真实国名：" + line);
                } else {
                    assertTrue(line.contains(name), kind + " 要填真实名字：" + line);
                }
                assertFalse(line.contains("%s") || line.contains("{") || line.contains("}"),
                        "模板占位符没填干净：" + line);
                assertFalse(line.contains("？") || line.contains("?"), "不能是问句：" + line);
                assertFalse(line.contains("按钮") || line.contains("点击") || line.contains("选项"),
                        "不能带按钮或操作清单：" + line);
                assertFalse(line.contains("`") || line.contains("*") || line.contains("#")
                        || line.contains("[") || line.contains("]"), "不能带 markdown：" + line);
                assertEquals(1, line.chars().filter(ch -> ch == '。').count(),
                        "每句只有一个句号：" + line);
                assertTrue(line.codePoints().noneMatch(cp -> cp >= 0x1F000 || (cp >= 0x2600 && cp <= 0x27BF)),
                        "不能带 emoji：" + line);
            }
        }
    }

    @Test
    void readsRealSimViewWithoutAnyLlm() {
        SandboxSim sim = new SandboxSim(20261206L, 256, SimTerrain.allLand());
        sim.setSettleMinDistance(100);
        int self = sim.foundPolity(SELF_NAME, 0xFFCC3333);
        int foe = sim.foundPolity(FOE_NAME, 0xFF3366CC);
        assertTrue(sim.foundCity(self, 100, 100, 120, CITY) > 0, "赤岸城要建得起来");
        assertTrue(sim.foundCity(foe, 205, 100, 120, FOE_CITY) > 0, "北原城要建得起来");

        WorldVoice voice = new WorldVoice();
        assertTrue(voice.onReading(sim, self).isEmpty(), "第一帧只记基线");
        sim.polity(self).renown = 60;
        sim.tick();
        Optional<String> line = voice.onReading(sim, self);
        assertTrue(line.isPresent(), "声望涨了就该出句");
        assertTrue(line.get().contains(SELF_NAME), "读 SimView 拿到的真实国名：" + line.get());

        Reading reading = WorldVoice.read(sim, self);
        assertTrue(reading.polities().size() >= 2, "读数里要有各国");
        assertTrue(reading.cities().stream().anyMatch(c -> c.name().equals(CITY)), "读数里要有真实城名");
    }
}
