package com.yumo233.worldbox.sim;

/**
 * Item 435：环境危害的显式规则表。
 *
 * <p>寻路避让、日结伤害/死亡、原版死因归类共用这一张表。所有阈值与判定都集中在这里，
 * 不在 {@code SandboxSim} / {@code SimPathGrid} 里散落魔法数字。</p>
 */
public final class SimHazardRules {

    /** 居民模拟层的环境生命值（只受 {@link #dailyDamage()} 影响）。 */
    public static final float RESIDENT_ENV_HEALTH = 20.0f;

    /** 落差达到这个格数按悬崖/坠落处理。 */
    public static final int CLIFF_DROP = 4;

    /** 路径避让检查的最大半径（各危害自己的 {@link Kind#avoidRadius()} ≤ 它）。 */
    public static final int MAX_AVOID_RADIUS = 3;

    /**
     * 危害种类。
     *
     * <p>{@code blocksPath} 表示寻路必须绕开；{@code avoidRadius} 是危险格向外的安全
     * 边距（格）；{@code lethal} 表示碰到即死；{@code dailyDamage} 是日结每次扣的模拟血。</p>
     */
    public enum Kind {
        SAFE("safe", "安全", false, 0, false, 0.0f),
        LAVA("lava", "岩浆", true, 3, true, 20.0f),
        FIRE("fire", "火", true, 2, false, 5.0f),
        WATER("water", "溺水", true, 1, false, 4.0f),
        CLIFF("cliff", "悬崖坠落", true, 1, false, 20.0f),
        TNT("tnt", "TNT 爆炸", false, 0, true, 20.0f),
        ENDER_DRAGON("ender_dragon", "末影龙破坏", false, 0, true, 20.0f),
        WITHER("wither", "凋零破坏", false, 0, true, 20.0f);

        private final String id;
        private final String label;
        private final boolean blocksPath;
        private final int avoidRadius;
        private final boolean lethal;
        private final float dailyDamage;

        Kind(String id, String label, boolean blocksPath, int avoidRadius,
             boolean lethal, float dailyDamage) {
            this.id = id;
            this.label = label;
            this.blocksPath = blocksPath;
            this.avoidRadius = avoidRadius;
            this.lethal = lethal;
            this.dailyDamage = dailyDamage;
        }

        /** 稳定的规则 id（存档/日志/断言用）。 */
        public String id() { return this.id; }

        /** 中文读数名。 */
        public String label() { return this.label; }

        /** 寻路是否绕开。 */
        public boolean blocksPath() { return this.blocksPath; }

        /** 危险格向外的安全边距（格）。 */
        public int avoidRadius() { return this.avoidRadius; }

        /** 碰到即死。 */
        public boolean lethal() { return this.lethal; }

        /** 日结伤害（模拟血）。 */
        public float dailyDamage() { return this.dailyDamage; }
    }

    private SimHazardRules() {
    }

    /** 原版伤害类型注册名 → 同一套规则；认不出的普通伤害返回 {@link Kind#SAFE}（不归环境规则管）。 */
    public static Kind forDamageCause(String cause) {
        if (cause == null) {
            return Kind.SAFE;
        }
        return switch (cause) {
            case "lava" -> Kind.LAVA;
            case "in_fire", "on_fire", "hot_floor", "campfire", "in_wall" -> Kind.FIRE;
            case "drown" -> Kind.WATER;
            case "fall", "stalagmite", "fly_into_wall" -> Kind.CLIFF;
            case "explosion", "player_explosion", "tnt" -> Kind.TNT;
            case "dragon_breath", "sonic_boom" -> Kind.ENDER_DRAGON;
            case "wither", "wither_skull" -> Kind.WITHER;
            default -> Kind.SAFE;
        };
    }

    /**
     * 死亡账本统计与展示用的归并死因：同一环境危害在实体层记的是原版伤害类型注册名
     * （in_fire / drown / fall / explosion / dragon_breath …），模拟层记的是 {@link Kind#id()}
     * （fire / water / cliff / tnt / ender_dragon …）。这里把两边都折成 {@link Kind#id()}；
     * 认不出的普通伤害与已有的非环境死因原样返回。只用于归并，不改账本里保存的原值。
     */
    public static String canonicalCause(String cause) {
        if (cause == null) {
            return "";
        }
        Kind kind = forDamageCause(cause);
        return kind == Kind.SAFE ? cause : kind.id();
    }

    /** 这次命中扣多少模拟血。 */
    public static float hitDamage(Kind kind) {
        if (kind == null || kind == Kind.SAFE) {
            return 0.0f;
        }
        return kind.lethal() ? RESIDENT_ENV_HEALTH * 2.0f : kind.dailyDamage();
    }
}
