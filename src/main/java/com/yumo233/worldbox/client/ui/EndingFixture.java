package com.yumo233.worldbox.client.ui;

import java.util.List;

import com.yumo233.worldbox.client.ui.EndingData.ChronicleRow;
import com.yumo233.worldbox.client.ui.EndingData.ScoreRow;

/**
 * <b>截图夹具（临时代码）</b>：造几份假结算数据，好让终局结算界面在字段接入之前也能拍到两种
 * {@code kind}。
 *
 * <p><b>删掉条件</b>：Item 302 把 {@code ending} / {@code achievements} 字段接进 payload、
 * {@link EndingClientState#accept} 有真调用方之后，整个文件连同 {@code EndingClientState} 里的
 * {@code preview} 一段、{@link EndingCommands} 的 {@code preview} / {@code demo} 子命令一起删。
 * 判据很简单：真数据能拍出同样的图，夹具就没用了。</p>
 *
 * <p>假数据都用语言键里的占位国名（{@code worldbox.ending.demo.nameN}），不在代码里写死中文；
 * 面板上会挂「预览」角标，谁看图都知道这不是真读数。</p>
 */
public final class EndingFixture {

    private EndingFixture() {}

    /** 末国结算：只剩甲国，乙国是最后的对手。 */
    public static EndingData lastPolity() {
        return new EndingData(
                EndingData.KIND_LAST_POLITY,
                137,
                1,
                HudText.tr("worldbox.ending.demo.name1"),
                2,
                HudText.tr("worldbox.ending.demo.name2"),
                0,
                List.of(),
                List.of(
                        new ChronicleRow(12, "city_founded", 1, HudText.tr("worldbox.ending.demo.name1")),
                        new ChronicleRow(84, "war_declared", 2, HudText.tr("worldbox.ending.demo.name2")),
                        new ChronicleRow(137, "last_polity", 1, HudText.tr("worldbox.ending.demo.name1"))));
    }

    /** 时限到：按积分排名，甲国榜首 980 分。 */
    public static EndingData timeUp() {
        return new EndingData(
                EndingData.KIND_TIME_UP,
                300,
                1,
                HudText.tr("worldbox.ending.demo.name1"),
                0,
                "",
                980,
                List.of(
                        new ScoreRow(1, 1, HudText.tr("worldbox.ending.demo.name1"), 980, 412, 7),
                        new ScoreRow(2, 2, HudText.tr("worldbox.ending.demo.name2"), 740, 366, 6),
                        new ScoreRow(3, 3, HudText.tr("worldbox.ending.demo.name3"), 512, 240, 4),
                        new ScoreRow(4, 4, HudText.tr("worldbox.ending.demo.name4"), 288, 150, 3),
                        new ScoreRow(5, 5, HudText.tr("worldbox.ending.demo.name4"), 96, 62, 1)),
                List.of(
                        new ChronicleRow(20, "city_founded", 3, HudText.tr("worldbox.ending.demo.name3")),
                        new ChronicleRow(95, "alliance", 1, HudText.tr("worldbox.ending.demo.name1")),
                        new ChronicleRow(180, "city_captured", 2, HudText.tr("worldbox.ending.demo.name2")),
                        new ChronicleRow(300, "time_up", 1, HudText.tr("worldbox.ending.demo.name1"))));
    }

    /** 成就：达成 2 项，其余置灰。 */
    public static List<AchievementInfo> achievements() {
        return List.of(
                new AchievementInfo("world_united", true, 137),
                new AchievementInfo("time_survivor", false, 0),
                new AchievementInfo("great_city", true, 60),
                new AchievementInfo("first_alliance", false, 0),
                new AchievementInfo("war_victor", false, 0));
    }
}
