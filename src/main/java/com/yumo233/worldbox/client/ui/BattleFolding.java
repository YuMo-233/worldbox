package com.yumo233.worldbox.client.ui;

import java.util.Locale;

import net.minecraft.network.chat.Component;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.AllianceBonuses;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimRules;

/**
 * 战果折算（Item 296）：把 {@code SandboxSim#resolveBattle} 里那条算式原样搬到客户端做「可读化」。
 *
 * <p>守方：{@code troops × (1 + WALL_DEFENSE_BONUS × walls) × 联盟防御 × 城策系数 × jitter}；
 * 攻方：{@code strength × 联盟攻击 × jitter}。jitter 在模拟里是每场随机取
 * {@code [1 - COMBAT_JITTER, 1 + COMBAT_JITTER]}，这边只能给出区间，不猜一个具体值装成确定数。</p>
 *
 * <p>数据全部来自现有快照字段（{@code CityInfo.walls/troops/policy/tier}、
 * {@code ArmyInfo.strength}、{@code PolityInfo.allianceLevel()}），不为这块面板加网络字段。</p>
 */
public final class BattleFolding {

    /**
     * 一次折算的分解式。
     *
     * @param base      基数（兵力 / 驻军）
     * @param wall      城墙倍率（攻方恒 1.0）
     * @param policy    城策倍率（攻方恒 1.0）
     * @param alliance  联盟倍率
     * @param value     不含 jitter 的折算值
     * @param low       jitter 下限
     * @param high      jitter 上限
     * @param label     这一侧的名字（城名 / 军队来源城名）
     */
    public record Fold(String label, int base, double wall, double policy, double alliance,
                       double value, double low, double high) {}

    private BattleFolding() {}

    /** 守方折算：和 {@code resolveBattle} 的 defense 同一串乘数，只是不掷 jitter。 */
    public static Fold defense(SimSnapshot.CityInfo city, int allianceLevel) {
        double wall = 1.0d + SimRules.WALL_DEFENSE_BONUS * city.walls();
        double policy = SimRules.defenseMultiplier(CityPolicy.fromIdOrDefault(city.policy()));
        double alliance = AllianceBonuses.forLevel(allianceLevel).defenseMultiplier();
        double value = city.troops() * wall * policy * alliance;
        return new Fold(city.name(), city.troops(), wall, policy, alliance, value,
                value * (1.0d - SimRules.COMBAT_JITTER), value * (1.0d + SimRules.COMBAT_JITTER));
    }

    /** 攻方折算：和 {@code resolveBattle} 的 attack 同一串乘数。 */
    public static Fold attack(SimSnapshot.ArmyInfo army, String label, int allianceLevel) {
        double alliance = AllianceBonuses.forLevel(allianceLevel).attackMultiplier();
        double value = army.strength() * alliance;
        return new Fold(label == null ? "" : label, army.strength(), 1.0d, 1.0d, alliance, value,
                value * (1.0d - SimRules.COMBAT_JITTER), value * (1.0d + SimRules.COMBAT_JITTER));
    }

    /** 倍率明细：{@code 城墙 ×1.90 · 城策 ×1.15 · 联盟 ×1.10 · 扰动 ±20%}。 */
    public static String factors(Fold fold) {
        return Component.translatable("worldbox.panel.factors_value",
                fixed(fold.wall()), fixed(fold.policy()), fixed(fold.alliance()),
                Math.round(SimRules.COMBAT_JITTER * 100.0d)).getString();
    }

    /** 折算值：{@code 120 × 2.09 = 251（201~301）}。 */
    public static String value(Fold fold) {
        return Component.translatable("worldbox.panel.fold_value",
                Integer.toString(fold.base()), fixed(fold.wall() * fold.policy() * fold.alliance()),
                Integer.toString((int) Math.round(fold.value())),
                Integer.toString((int) Math.round(fold.low())),
                Integer.toString((int) Math.round(fold.high()))).getString();
    }

    /** 一行读数：{@code 攻 251（201~301）}，面板「攻 / 防折算」那一行用。 */
    public static String brief(String sideKey, Fold fold) {
        return Component.translatable(sideKey,
                Integer.toString((int) Math.round(fold.value())),
                Integer.toString((int) Math.round(fold.low())),
                Integer.toString((int) Math.round(fold.high()))).getString();
    }

    /** 人话战报：两侧都有就给胜负，只有一侧就给单侧折算说明。 */
    public static String report(Fold attack, Fold defense) {
        if (attack == null && defense == null) {
            return Component.translatable("worldbox.panel.report_none").getString();
        }
        if (attack == null) {
            return Component.translatable("worldbox.panel.report_defense",
                    defense.label(), Integer.toString(defense.base()),
                    factors(defense), Integer.toString((int) Math.round(defense.value()))).getString();
        }
        if (defense == null) {
            return Component.translatable("worldbox.panel.report_attack",
                    attack.label(), Integer.toString(attack.base()),
                    factors(attack), Integer.toString((int) Math.round(attack.value()))).getString();
        }
        // jitter 区间一重叠，胜负就不该说死（±20% 的抖动能把结论翻过来）
        boolean overlap = attack.low() <= defense.high() && defense.low() <= attack.high();
        String verdict = Component.translatable(overlap ? "worldbox.panel.verdict_uncertain"
                : attack.value() >= defense.value()
                ? "worldbox.panel.verdict_attack" : "worldbox.panel.verdict_defense").getString();
        return Component.translatable("worldbox.panel.report_both",
                attack.label(), Integer.toString(attack.base()),
                factors(attack), Integer.toString((int) Math.round(attack.value())),
                defense.label(), Integer.toString(defense.base()),
                factors(defense), Integer.toString((int) Math.round(defense.value())),
                verdict).getString();
    }

    /**
     * 同上，但把「有没有点目标城」单独传进来（item 296 复核）。
     *
     * <p>只给攻方一侧时，以前一律写「还没挑目标城」—— 可军队明明点了城，只是那座城现在归
     * 自己（{@link SelectionPanel} 对自家城不给守方折算），文案于是成了假话。两种「没有守方」
     * 必须分开说：真没点目标 vs 点了但是自己的城。</p>
     */
    public static String report(Fold attack, Fold defense, boolean targetPicked) {
        if (attack != null && defense == null && targetPicked) {
            return Component.translatable("worldbox.panel.report_attack_friendly",
                    attack.label(), Integer.toString(attack.base()),
                    factors(attack), Integer.toString((int) Math.round(attack.value()))).getString();
        }
        return report(attack, defense);
    }

    private static String fixed(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }
}
