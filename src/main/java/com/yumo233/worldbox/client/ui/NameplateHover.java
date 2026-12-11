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

    /**
     * 一次悬停靶子应该是活的这么久：probe 收到之后留这么久，足够拍「展开帧」。
     *
     * <p>必须显著长于场景脚本等状态的上限（{@code probe_wait_state} 最多等 40 秒）：
     * 靶子一过期，{@code pointerDevice()} 就悄悄退回冻住的真鼠标，而真鼠标往往正压在角标上，
     * 「挪开鼠标」那一帧于是读出来还是展开的 —— 差值直接归零、像素判据假红。</p>
     */
    public static final int PROBE_TTL_TICKS = 2400;

    /** 靶子坐标（设备像素）与屏幕尺寸。 */
    private record Probe(String target, int deviceX, int deviceY, int screenWidth, int screenHeight,
            long expiresAtMillis) {}

    private static volatile boolean probeOn;
    private static volatile Probe probe;

    private NameplateHover() {
    }

    /**
     * 最近一次交互的来源（诊断行里报 {@code 来源=mouse|probe}）。
     *
     * <p>靶子过期后必须报 {@code mouse}：过期那一刻 {@code pointerDevice()} 已经不再用靶子坐标，
     * 改用真鼠标，这时再报 {@code probe} 就是骗判据（读数说「来源=probe」，实际用的是真鼠标）。</p>
     */
    public static String source() {
        return probeActive() ? "probe" : "mouse";
    }

    /** 云端人机注入的靶子还在不在生命周期里。 */
    public static boolean probeActive() {
        Probe current = probe;
        return probeOn && current != null && System.currentTimeMillis() < current.expiresAtMillis();
    }

    /** 收掉靶子（场景脚本关名单时调）。 */
    public static void clearProbe() {
        probeOn = false;
        probe = null;
    }

    /**
     * 把鼠标「挪到角落」：不让它落在任何 +N 角标上，但也不回到冻住的真鼠标位置。
     *
     * <p>为什么需要它：云端 Xvfb 的真鼠标会冻在窗口中心，而相机对准的那块牌的中心往往正好
     * 压着它的 +N 角标 —— 于是「折叠帧」也会是展开的、三帧读出来一模一样。折叠 / 关闭帧
     * 必须显式把鼠标挪开，这样「展开 vs 折叠」的差才只由「鼠标在不在角标上」决定。</p>
     */
    public static void parkPointer() {
        probe = new Probe("park", -1, -1, 0, 0, System.currentTimeMillis() + PROBE_TTL_TICKS * 50L);
        probeOn = true;
        NameplateRenderer.markAllyListDirty();
    }

    /**
     * 云端人机投递的「鼠标怼在这里」。
     *
     * @param target 靶子的文字标识（诊断用：城 id / 世界坐标）
     * @param deviceX, deviceY 屏幕点（设备像素；{@code < 0} 表示「把鼠标挪出窗口 / 挪到角落」，
     *        也就是「鼠标不在任何 +N 角标上」。云端 Xvfb 的真鼠标会冻在窗口中心，
     *        而中心往往正好压在某块牌的角标上 —— 折叠帧必须显式把它挪开，不然三帧全是展开的）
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
        if (!probeActive() || current == null) {
            return null;
        }
        // parkPointer 投的是 −1,−1：落在任何判定矩形之外（「鼠标不在角标上」）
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