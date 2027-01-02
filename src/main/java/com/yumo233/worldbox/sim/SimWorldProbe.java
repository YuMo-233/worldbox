package com.yumo233.worldbox.sim;

/**
 * Item 435：模拟核心读世界方块的端口（纯 Java，不 import net.minecraft）。
 *
 * <p>实现由 {@code SimHost} 以真实服务端维度提供；没有世界（detached / 单测）时读不到方块，
 * 一律返回安全。</p>
 */
public interface SimWorldProbe {

    /** 没有世界时的安全实现。 */
    SimWorldProbe SAFE = new SimWorldProbe() {
        @Override
        public SimHazardRules.Kind hazardAt(int blockX, int blockZ) {
            return SimHazardRules.Kind.SAFE;
        }
    };

    /** 这一列（世界方块坐标 x,z）地表附近的环境危害种类。 */
    SimHazardRules.Kind hazardAt(int blockX, int blockZ);

    /** 居民踩到炉火会受伤，但炉火本身不构成城市火灾。 */
    default SimHazardRules.Kind settlementHazardAt(int x, int z) {
        return hazardAt(x, z);
    }

    /** 这一列地表高度（格）；用于悬崖落差判定。没有世界时返回 0。 */
    default int surfaceY(int blockX, int blockZ) {
        return 0;
    }

    /** 地表脚高。真实世界缺少可靠地形时返回 NaN。 */
    default double contactFeet(int x, int z) {
        return surfaceY(x, z) + 1.0;
    }

    /** 两个世界坐标之间没有遮挡。无世界的平面模拟保持畅通。 */
    default boolean clearContactLine(double x, double y, double z, double targetX, double targetY, double targetZ) {
        return true;
    }
}
