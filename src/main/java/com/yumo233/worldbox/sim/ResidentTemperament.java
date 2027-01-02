package com.yumo233.worldbox.sim;

/** 影响成家间隔的家族性格。用现有的遗传外观作为稳定的家族标记。 */
public enum ResidentTemperament {
    WARM(0),
    EVEN_TEMPERED(1),
    INDEPENDENT(2),
    RESERVED(3);

    private final int birthIntervalOffset;

    ResidentTemperament(int birthIntervalOffset) {
        this.birthIntervalOffset = birthIntervalOffset;
    }

    public int birthInterval() {
        return Resident.BIRTH_INTERVAL + birthIntervalOffset;
    }

    static ResidentTemperament fromFamily(ResidentAppearance.HairStyle style) {
        return switch (style) {
            case CROPPED -> WARM;
            case SWEPT -> EVEN_TEMPERED;
            case CURLY -> INDEPENDENT;
            case LONG -> RESERVED;
        };
    }
}
