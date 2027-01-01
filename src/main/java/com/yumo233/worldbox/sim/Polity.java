package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 一个王国（城邦联盟 / 王国 / 部落）。契约 §「Polity」定稿。
 *
 * <p>{@link #colorArgb} 是 ABGR 还是 ARGB 在 M4 再定；这里只存数字，M3/M5 渲染时再解释。</p>
 *
 * <p>Item 65 只<b>加字段</b>：{@link #race}（名牌头像用哪套种族贴图）和 {@link #playerUuid}
 * （人类王国取玩家皮肤）。这两个字段不参与任何模拟计算，改它们不会让同 seed 的结果变样。</p>
 */
public final class Polity {

    public final int id;
    public String name;

    /** 旗帜 / 主色，一个打包好的颜色值。 */
    public int colorArgb;

    /** 首都城 id，0 表示还没有城。 */
    public int capitalCityId;

    /**
     * 种族 id（对应 {@code worldbox/races/*.json} 的文件名），默认 {@code human}。
     * 只给界面挑头像用，模拟逻辑一律不看它。
     */
    public String race = RACE_HUMAN;

    /**
     * 人类王国的玩家 UUID（36 位字符串，空串表示没有）；名牌的人类头像用它去拉玩家皮肤。
     * 只给界面用，模拟逻辑一律不看它。
     */
    public String playerUuid = "";

    /** 默认种族。 */
    public static final String RACE_HUMAN = "human";

    /** Item 402：国策人格 id。默认仁君，行为与改造前逐位一致。 */
    public static final String DOCTRINE_BENEVOLENT = "benevolent";
    public static final String DOCTRINE_HEGEMON = "hegemon";
    public static final String DOCTRINE_GUARDIAN = "guardian";
    public static final String DOCTRINE_DIPLOMAT = "diplomat";

    /** 当前国策人格（决定 AI 倾向与宣战措辞）。 */
    public String doctrine = DOCTRINE_BENEVOLENT;

    /** 名下所有城 id，用 {@link LinkedHashSet} 保持插入顺序（确定性）。 */
    public final Set<Integer> cityIds = new LinkedHashSet<>();

    /**
     * 国内总兵力（各城驻军之和，不含在外行军的军队）。
     * 由 {@link SandboxSim} 每天重算并写入，别在外部改。
     */
    public int troops;

    /**
     * 声望（renown）。外交门槛全靠它：宣战 50、结盟 60（见 {@link SimRules#WAR_RENOWN_MIN}）。
     * 每天自然涨 {@link SimRules#RENOWN_PER_DAY} 点，上限 {@link SimRules#RENOWN_MAX}；
     * 背盟 / 造反再扣 {@link SimRules#BETRAY_RENOWN_PENALTY}。要存档，改它会影响外交判定。
     */
    public int renown = 0;

    /**
     * 宗主国 id，0 表示不是附庸（原版 WorldBox 没有附庸，这是自造的）。
     * 只有附庸自己是附庸；宗主那边不记反向表，要查「谁是我的附庸」遍历 polities 即可。
     */
    public int vassalOf = 0;

    /** 只禁止新的开拓队出发。与城策、已有队伍的行军无关。 */
    public boolean expansionPaused;

    public Polity(int id, String name, int colorArgb, int capitalCityId) {
        this.id = id;
        this.name = name;
        this.colorArgb = colorArgb;
        this.capitalCityId = capitalCityId;
    }

    /** 深拷贝，给 {@link SimView#snapshot()} 用。 */
    public Polity(Polity other) {
        this.id = other.id;
        this.name = other.name;
        this.colorArgb = other.colorArgb;
        this.capitalCityId = other.capitalCityId;
        this.troops = other.troops;
        this.race = other.race;
        this.playerUuid = other.playerUuid;
        this.renown = other.renown;
        this.vassalOf = other.vassalOf;
        this.doctrine = other.doctrine;
        this.cityIds.addAll(other.cityIds);
    }

    /** 总兵力：所有城的驻军之和（不含在外行军中的军队）。 */
    public int totalTroops() {
        return troops;
    }

    /** 只读视图，给 M4 界面用。 */
    Set<Integer> cityIdsView() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(cityIds));
    }

    /** 一行文字描述，给调试指令、日志、测试断言用。 */
    public String describe() {
        return "国#" + id + " " + name
                + " 城" + cityIds
                + " 兵" + totalTroops();
    }

    @Override
    public String toString() {
        return describe();
    }
}
