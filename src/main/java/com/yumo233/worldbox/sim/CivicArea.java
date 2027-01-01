package com.yumo233.worldbox.sim;

/** 玩家发出命令时固定的原始格或闭区间；无指代时才按母城生成范围。 */
public record CivicArea(String source, int x0, int z0, int x1, int z1) {
    public CivicArea {
        boolean point = "POINT".equals(source) || "PHOTO".equals(source);
        if ((!point && !"NEAR".equals(source) && !"BOX".equals(source)) || x0 > x1 || z0 > z1
                || point && (x0 != x1 || z0 != z1)) throw new IllegalArgumentException("请重新标出目标。");
    }

    public boolean contains(int x, int z) { return x0 <= x && x <= x1 && z0 <= z && z <= z1; }
    public boolean point() { return source.equals("POINT") || source.equals("PHOTO"); }
    public static CivicArea near(City c) { return new CivicArea("NEAR", c.x - 88, c.z - 88, c.x + 88, c.z + 88); }
}
