package com.yumo233.worldbox.sim;

/** 居民自身的可遗传外观。玩家皮肤仍由所属王国决定。 */
public final class ResidentAppearance {
    // 枚举顺序参与存档与网络编码。
    public enum HairStyle { CROPPED, SWEPT, CURLY, LONG }

    public enum HairColor {
        DARK(0x362a27), CHESTNUT(0x714127), COPPER(0xad552e), FLAX(0xd4a757);

        private final int rgb;

        HairColor(int rgb) {
            this.rgb = rgb;
        }

        public int rgb() {
            return rgb;
        }
    }

    private static final HairStyle[] STYLES = HairStyle.values();
    private static final HairColor[] COLORS = HairColor.values();
    private static final ResidentAppearance[] VARIANTS = new ResidentAppearance[STYLES.length * COLORS.length];

    static {
        for (int i = 0; i < VARIANTS.length; i++) {
            int style = i / COLORS.length;
            int color = i % COLORS.length;
            VARIANTS[i] = new ResidentAppearance((style << 4) | (color + 1), STYLES[style], COLORS[color]);
        }
    }

    private final int packed;
    private final HairStyle hairStyle;
    private final HairColor hairColor;

    private ResidentAppearance(int packed, HairStyle hairStyle, HairColor hairColor) {
        this.packed = packed;
        this.hairStyle = hairStyle;
        this.hairColor = hairColor;
    }

    public static ResidentAppearance of(HairStyle style, HairColor color) {
        return VARIANTS[style.ordinal() * COLORS.length + color.ordinal()];
    }

    /** 初始居民与旧数据缺省外观。编号不随迁居改变，各层可独立得到同一结果。 */
    public static ResidentAppearance founder(int residentId) {
        return VARIANTS[Math.floorMod(mix(residentId), VARIANTS.length)];
    }

    /** 颜色与发型分别继承自一位双亲。兄弟姐妹的选择由各自编号决定。 */
    public static ResidentAppearance inherit(int residentId, ResidentAppearance first, ResidentAppearance second) {
        int choices = mix(residentId ^ 0x4c157e59);
        HairStyle style = (choices & 1) == 0 ? first.hairStyle : second.hairStyle;
        HairColor color = (choices & 2) == 0 ? first.hairColor : second.hairColor;
        return of(style, color);
    }

    /** 高四位是发型，低四位是从 1 起的发色。缺省或无效值由居民编号补齐。 */
    public static ResidentAppearance decode(int packed, int residentId) {
        int style = packed >>> 4;
        int color = (packed & 15) - 1;
        return style < STYLES.length && color >= 0 && color < COLORS.length
                ? of(STYLES[style], COLORS[color]) : founder(residentId);
    }

    public int packed() {
        return packed;
    }

    public HairStyle hairStyle() {
        return hairStyle;
    }

    public HairColor hairColor() {
        return hairColor;
    }

    private static int mix(int value) {
        value = (value ^ value >>> 16) * 0x7feb352d;
        value = (value ^ value >>> 15) * 0x846ca68b;
        return value ^ value >>> 16;
    }
}
