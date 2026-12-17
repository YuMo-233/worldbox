package com.yumo233.worldbox.advisor;

/**
 * 文字方位解析纯函数（Item 373 · 玩法深度 Phase 1 · 活 B）。
 *
 * <p>「东南那个城」里的「东南」→ 八向之一；同时负责把两格之差换算成方位。
 * 沙盘坐标约定：+x 是东、+z 是南（跟 Minecraft 一致），玩家都城为原点。</p>
 */
public final class Direction {

    /** 八向，含中文标签。 */
    public enum Dir {
        E("东"), SE("东南"), S("南"), SW("西南"), W("西"), NW("西北"), N("北"), NE("东北");

        private final String label;

        Dir(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 角度扇区顺序：0° 东、45° 东南、90° 南……（+z 为南）。 */
    private static final Dir[] BY_SECTOR = {
            Dir.E, Dir.SE, Dir.S, Dir.SW, Dir.W, Dir.NW, Dir.N, Dir.NE
    };

    private Direction() {}

    /**
     * 从一句话里抠出方位词，没提方位返回 {@code null}。
     *
     * <p>两字词先匹配，「东南」不会被「东」抢走。</p>
     */
    public static Dir parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        if (text.contains("东南")) {
            return Dir.SE;
        }
        if (text.contains("东北")) {
            return Dir.NE;
        }
        if (text.contains("西南")) {
            return Dir.SW;
        }
        if (text.contains("西北")) {
            return Dir.NW;
        }
        if (text.contains("东")) {
            return Dir.E;
        }
        if (text.contains("南")) {
            return Dir.S;
        }
        if (text.contains("西")) {
            return Dir.W;
        }
        if (text.contains("北")) {
            return Dir.N;
        }
        return null;
    }

    /**
     * 相对位移 → 八向 45° 扇区；两格重合（dx=dz=0）返回 {@code null}。
     */
    public static Dir of(int dx, int dz) {
        if (dx == 0 && dz == 0) {
            return null;
        }
        double degrees = Math.toDegrees(Math.atan2(dz, dx));
        int sector = (int) Math.floor((degrees + 22.5d) / 45.0d);
        sector = ((sector % 8) + 8) % 8;
        return BY_SECTOR[sector];
    }
}
