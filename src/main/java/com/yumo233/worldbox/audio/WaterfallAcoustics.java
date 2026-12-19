package com.yumo233.worldbox.audio;

import com.yumo233.worldbox.sandbox.SandboxParams;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 瀑布环境音的纯 Java 声学模型（Item 427）。
 *
 * <p>只算「玩家在世界坐标的某处，该听到多大音量、低通多少、两层各占多少」。</p>
 *
 * <p>声源位置：世界域（地图边界 / 海洋外沿）四条边的中点，高度取海平面
 * {@link SandboxParams#seaLevel()}。世界域几何不在代码里写死，全部由
 * {@link SandboxParams#worldMinBlock(int)} / {@link SandboxParams#worldMaxBlock(int)} 现算，
 * 因此 512 / 1024 两种沙盘通用。</p>
 *
 * <p>距离取玩家位置到最近锚点的 3D 欧氏距离 d：</p>
 * <ul>
 *   <li>d ≤ {@link #FULL_RANGE}：音量 1，低通 20000 Hz；</li>
 *   <li>d ≥ {@link #MAX_RANGE}：静音；</li>
 *   <li>中间 t = (d - FULL_RANGE) / (MAX_RANGE - FULL_RANGE) ∈ (0,1)：
 *       音量 = cos(t·π/2)（等功率淡出），低通 cutoff = 20000 × (500/20000)^t，
 *       混音比例 mix = t；亮层（雨声）音量 = 音量×(1-t)，暗层（水下环境音）音量 = 音量×t，
 *       两层交叉淡出用来近似低通滤波（MC 的 SoundEngine 没有逐实例滤波器）。</li>
 * </ul>
 */
public final class WaterfallAcoustics {
    /** 满音量半径（格）。 */
    public static final double FULL_RANGE = 16.0D;
    /** 可听半径（格），超出后静音。 */
    public static final double MAX_RANGE = 128.0D;
    /** 低通开放截止频率（Hz）：贴近瀑布时。 */
    public static final double OPEN_CUTOFF_HZ = 20000.0D;
    /** 低通最闷截止频率（Hz）：可听半径外沿。 */
    public static final double MUFFLED_CUTOFF_HZ = 500.0D;

    private WaterfallAcoustics() {
    }

    /** 一个瀑布锚点（世界坐标）。 */
    public record Anchor(double x, double y, double z) {
    }

    /** 一次完整读数：既驱动声音，也直接作为调试命令输出与日志断言原文。 */
    public record Reading(boolean hasWaterfall, String reason, int anchorIndex, double distance,
                          double volume, double cutoffHz, double mix,
                          double brightVolume, double darkVolume) {

        /** 实际是否在出声（有瀑布且音量 > 0）。 */
        public boolean audible() {
            return this.hasWaterfall && this.volume > 0.0D;
        }

        /** 固定字段的一行读数文本（Locale.ROOT，门禁直接 grep/解析）。 */
        public String logLine() {
            return String.format(Locale.ROOT,
                    "[worldbox] audio waterfall active=%s reason=%s anchor=%d dist=%.2f vol=%.3f cutoff=%.1f mix=%.3f bright=%.3f dark=%.3f",
                    this.audible() ? "true" : "false", this.reason, this.anchorIndex, this.distance,
                    this.volume, this.cutoffHz, this.mix, this.brightVolume, this.darkVolume);
        }
    }

    /** 没有瀑布（锚点为空）时的静音读数。 */
    public static Reading silent() {
        return silent("no-waterfall");
    }

    /** 指定原因（no-waterfall / not-sandbox 等）的静音读数。 */
    public static Reading silent(String reason) {
        return new Reading(false, reason, -1, -1.0D, 0.0D, 0.0D, 1.0D, 0.0D, 0.0D);
    }

    /** 瀑布锚点：世界域四条边的中点，y = 海平面。 */
    public static List<Anchor> anchors(SandboxParams params) {
        int size = params.size();
        double min = SandboxParams.worldMinBlock(size);
        double max = SandboxParams.worldMaxBlock(size);
        double mid = (min + max) / 2.0D;
        double y = params.seaLevel();
        List<Anchor> out = new ArrayList<>(4);
        out.add(new Anchor(mid, y, min));
        out.add(new Anchor(mid, y, max));
        out.add(new Anchor(min, y, mid));
        out.add(new Anchor(max, y, mid));
        return List.copyOf(out);
    }

    /** 归一化距离 t ∈ [0,1]：FULL_RANGE 以内为 0，MAX_RANGE 以外为 1。 */
    public static double normalized(double distance) {
        if (distance <= FULL_RANGE) {
            return 0.0D;
        }
        if (distance >= MAX_RANGE) {
            return 1.0D;
        }
        return (distance - FULL_RANGE) / (MAX_RANGE - FULL_RANGE);
    }

    /** 距离 d 处的总音量（0..1）。 */
    public static double volumeAt(double distance) {
        if (distance >= MAX_RANGE) {
            return 0.0D;
        }
        return Math.cos(normalized(distance) * Math.PI / 2.0D);
    }

    /** 距离 d 处的低通截止频率（Hz），随距离单调下降。 */
    public static double cutoffAt(double distance) {
        return OPEN_CUTOFF_HZ * Math.pow(MUFFLED_CUTOFF_HZ / OPEN_CUTOFF_HZ, normalized(distance));
    }

    /** 距离 d 处的暗层混音比例（0 = 全亮层、1 = 全暗层）。 */
    public static double mixAt(double distance) {
        return normalized(distance);
    }

    /** 按最近锚点对世界坐标 (x, y, z) 求读数；锚点为空时返回静音读数。 */
    public static Reading evaluate(List<Anchor> anchors, double x, double y, double z) {
        if (anchors == null || anchors.isEmpty()) {
            return silent();
        }
        int best = -1;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int i = 0; i < anchors.size(); i++) {
            Anchor a = anchors.get(i);
            double dx = x - a.x();
            double dy = y - a.y();
            double dz = z - a.z();
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d < bestDistance) {
                bestDistance = d;
                best = i;
            }
        }
        if (bestDistance >= MAX_RANGE) {
            return new Reading(true, "out-of-range", best, bestDistance,
                    0.0D, MUFFLED_CUTOFF_HZ, 1.0D, 0.0D, 0.0D);
        }
        double t = normalized(bestDistance);
        double volume = volumeAt(bestDistance);
        return new Reading(true, "playing", best, bestDistance,
                volume, cutoffAt(bestDistance), t, volume * (1.0D - t), volume * t);
    }
}
