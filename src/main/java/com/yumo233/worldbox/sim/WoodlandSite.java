package com.yumo233.worldbox.sim;

/** 只读勘察结果，派遣时仍走正常的开拓校验。 */
public record WoodlandSite(int x, int z, int woodland, int steps) {
    public String encode() {
        return x + "," + z + "," + woodland + "," + steps;
    }

    public static WoodlandSite decode(String value) {
        String[] parts = value.split(",", -1);
        if (parts.length != 4) throw new IllegalArgumentException("林地勘察结果不完整");
        return new WoodlandSite(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
    }

    public String description() {
        return "城址 (" + x + "," + z + ")，附近林地占 " + woodland + "%，陆路 " + steps + " 格";
    }
}
