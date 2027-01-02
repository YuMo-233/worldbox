package com.yumo233.worldbox.sim;

/** 玩家落点、地图矩形或市民自主搜寻范围。BOX 只用于识别旧档选区。 */
public record CivicArea(String source, int x0, int z0, int x1, int z1) {
    public CivicArea {
        boolean point = "POINT".equals(source) || "PHOTO".equals(source);
        if ((!point && !"NEAR".equals(source) && !"AREA".equals(source) && !"BOX".equals(source)
                && !"CONFIRMED_AREA".equals(source)) || x0 > x1 || z0 > z1
                || point && (x0 != x1 || z0 != z1)) throw new IllegalArgumentException("请重新标出目标。");
    }

    public boolean contains(int x, int z) { return x0 <= x && x <= x1 && z0 <= z && z <= z1; }
    public boolean legacySelection() { return source.equals("BOX"); }
    public boolean point() { return source.equals("POINT") || source.equals("PHOTO"); }
    boolean retainsTarget() { return point() || source.equals("CONFIRMED_AREA"); }
    public CivicArea confirmed() { return point() ? this : new CivicArea("CONFIRMED_AREA", x0, z0, x1, z1); }
    public static CivicArea near(City c) { return new CivicArea("NEAR", c.x - 88, c.z - 88, c.x + 88, c.z + 88); }
}
