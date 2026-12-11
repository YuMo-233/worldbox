package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.Window;

import net.minecraft.client.Minecraft;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 名牌上的鼠标交互（Item 220：「+N」悬停展开名单；顺带给云端人机一个<b>真投递</b>的入口）。
 *
 * <p><b>为什么不是「读一下鼠标坐标」就完了</b>：云端拍图跑在 Xvfb 里，鼠标坐标恒在窗口外，
 * 悬停这种交互在云端将永远验不到 —— 判据会变成「本地能过、云端永远红」。所以这里有两路：</p>
 * <ul>
 *   <li>{@code mouse}：真鼠标在 GUI 像素窗口里（{@code /api/input/probe} 没指定目标时的默认路）；</li>
 *   <li>{@code probe}：scaffold 的 {@code /api/input/probe} 把<b>靶子</b>（世界坐标或城/军 id）
 *       投递进来，这里把它投影成屏幕点，再喂给同一条 {@link NameplateRenderer#pickAllyBadge} 判定。
 *       靶子落在屏幕外 / 投影失败就退回真实鼠标位置。</li>
 * </ul>
 *
 * <p>两层都是「真的画出来的那一块牌」才算：{@code pickAllyBadge} 吃的就是 GUI 层画名单用的那份版面。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class NameplateHover {

    /** 一次悬停靶子应该是活的这么久：probe 收到之后留这么久，足够拍「展开帧」。 */
    public static final int PROBE_TTL_TICKS = 400;

    /** 靶子坐标（设备像素）与屏幕尺寸。 */
    private record Probe(String target, int deviceX, int deviceY, int screenWidth, int screenHeight,
            long expiresAtMillis) {}

    private static volatile boolean probeOn;
    private static volatile Probe probe;

    private NameplateHover() {
    }

    /** 最近一次交互的来源（诊断行里报 {@code 来源=mouse|probe}）。 */
    public static String source() {
        return probeOn && probe != null ? "probe" : "mouse";
    }

    /** 云端人机注入的靶子还在不在生命周期里。 */
    public static boolean probeActive() {
        Probe current = probe;
        return probeOn && current != null && System.currentTimeMillis() < current.expiresAtMillis();
    }

    /** 收掉靶子（场景脚本关名单时调）。 */
    public static void clearProbe() {
        probeOn = false;
    }

    /**
     * 云端人机投递的「鼠标怼在这里」。
     *
     * @param target 靶子的文字标识（诊断用：城 id / 世界坐标）
     * @param deviceX, deviceY 屏幕点（设备像素；{@code < 0} 表示没有点，退回真实鼠标）
     */
    public static void probe(String target, int deviceX, int deviceY) {
        Minecraft minecraft = Minecraft.getInstance();
        Window window = minecraft.getWindow();
        int guiScale = Math.max(1, (int) Math.round(window.getGuiScale()));
        int screenWidth = window.getGuiScaledWidth() * guiScale;
        int screenHeight = window.getGuiScaledHeight() * guiScale;
        probe = new Probe(target == null ? "" : target, deviceX, deviceY, screenWidth, screenHeight,
                System.currentTimeMillis() + PROBE_TTL_TICKS * 50L);
        probeOn = true;
    }

    /**
     * 靶子换算出来的鼠标位置（设备像素）；没有活着的靶子 / 靶子不在屏幕内时返回 {@code null}。
     *
     * <p>口径与 {@link NameplateRenderer#pointerDevice()} 完全一样：换算是「GUI 像素 × GUI 缩放」，
     * 所以它和真鼠标走的是同一条命中判定，不是另一套坐标。</p>
     */
    public static int[] pointerDevice() {
        Probe current = probe;
        if (!probeActive() || current == null || current.deviceX() < 0 || current.deviceY() < 0) {
            return null;
        }
        if (current.deviceX() >= current.screenWidth() || current.deviceY() >= current.screenHeight()) {
            return null;
        }
        return new int[] {current.deviceX(), current.deviceY()};
    }

    /**
     * 给诊断 / 测试看的「镜头对着谁」列表（世界坐标 → 屏幕点）。
     *
     * <p>这里不猜：{@link NameplateRenderer} 每帧把画出来的牌报一遍，probe 靶子由场景脚本按
     * 「哪块牌的盟友数 = 期望值」自己挑（见场景脚本 {@code item220-allylist.sh}）。</p>
     */
    public static List<String> probeLog() {
        Probe current = probe;
        if (current == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>(1);
        out.add("[allylist] 靶子=" + current.target() + " 点=" + current.deviceX() + ","
                + current.deviceY() + " 存活=" + probeActive());
        return out;
    }
}