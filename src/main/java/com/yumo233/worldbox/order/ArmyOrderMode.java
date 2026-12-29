package com.yumo233.worldbox.order;

/** 军令的目的，由确认前的指令确定，执行时不能随目标归属变化。 */
public enum ArmyOrderMode {
    ATTACK("attack", "攻打城"),
    REINFORCE("reinforce", "增援城"),
    RETURN_HOME("return_home", "撤回母城"),
    HOLD("hold", "原地驻守");

    private final String id;
    private final String label;

    ArmyOrderMode(String id, String label) {
        this.id = id;
        this.label = label;
    }

    public String id() {
        return id;
    }

    public boolean friendly() {
        return this == REINFORCE || this == RETURN_HOME;
    }

    public String label(int targetCityId) {
        return this == HOLD ? label : label + " #" + targetCityId;
    }

    public static ArmyOrderMode parse(String id) {
        for (ArmyOrderMode mode : values()) {
            if (mode.id.equals(id)) return mode;
        }
        throw new IllegalArgumentException("不认识的军令类型：" + id);
    }

    public static ArmyOrderMode legacy(int targetCityId) {
        return targetCityId == 0 ? HOLD : ATTACK;
    }

    /** 旧参数没有动作类型；确认后的攻城指令可带预计目标所属国。 */
    public record Guard(ArmyOrderMode mode, int expectedPolityId) {
        public Guard {
            if (mode == null || expectedPolityId < 0 || (mode != ATTACK && expectedPolityId != 0)) {
                throw new IllegalArgumentException("军令的目标王国参数不合法");
            }
        }

        public String encode() {
            return expectedPolityId == 0 ? mode.id() : mode.id() + ":" + expectedPolityId;
        }

        public static Guard decode(int targetCityId, String raw) {
            if (raw == null) return new Guard(legacy(targetCityId), 0);
            int separator = raw.indexOf(':');
            if (separator < 0) return new Guard(parse(raw), 0);
            int owner = Integer.parseInt(raw.substring(separator + 1));
            if (owner <= 0) throw new IllegalArgumentException("军令的目标王国编号须为正整数");
            return new Guard(parse(raw.substring(0, separator)), owner);
        }
    }
}
