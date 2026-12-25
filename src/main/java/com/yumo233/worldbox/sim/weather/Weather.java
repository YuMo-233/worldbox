package com.yumo233.worldbox.sim.weather;

/**
 * 天气种类（Item 694 bucket：658 天气系统整体不存在）。
 *
 * <p>顺序不能改：快照按 {@link #ordinal()} 记。新增追加在末尾。</p>
 */
public enum Weather {
    /** 晴。 */
    CLEAR("clear", "晴"),
    /** 雨：灭火、浇水、促生长。 */
    RAIN("rain", "雨"),
    /** 暴风雨：灭火更快、可能引发涝。 */
    STORM("storm", "暴风雨"),
    /** 雪：低温、水结冰。 */
    SNOW("snow", "雪"),
    /** 雾：能见度低（观感）。 */
    FOG("fog", "雾"),
    /** 热浪：加速干旱、火更旺。 */
    HEAT("heat", "热浪");

    private final String id;
    private final String label;

    Weather(String id, String label) {
        this.id = id;
        this.label = label;
    }

    public String id() { return this.id; }

    public String label() { return this.label; }

    /** 是否带水（雨/暴风雨/雪都算湿）。 */
    public boolean wet() {
        return this == RAIN || this == STORM || this == SNOW;
    }

    /** 灭火强度（0 = 不灭火）。 */
    public float extinguishPower() {
        return switch (this) {
            case RAIN -> 0.35f;
            case STORM -> 0.6f;
            case SNOW -> 0.2f;
            default -> 0.0f;
        };
    }

    /** 生长加成（湿 > 0 促生长，热浪为负）。 */
    public float growthBonus() {
        return switch (this) {
            case RAIN -> 0.5f;
            case STORM -> 0.3f;
            case SNOW -> 0.1f;
            case HEAT -> -0.4f;
            default -> 0.0f;
        };
    }

    /** 认 id，认不出返回 {@link #CLEAR}。 */
    public static Weather fromId(String id) {
        if (id == null) {
            return CLEAR;
        }
        for (Weather w : values()) {
            if (w.id.equals(id)) {
                return w;
            }
        }
        return CLEAR;
    }
}
