package com.yumo233.worldbox.client.setup;

import com.yumo233.worldbox.net.SetupGridInbox;
import com.yumo233.worldbox.net.SetupGridPayload;
import com.yumo233.worldbox.sandbox.SetupSites;

/**
 * 客户端选点状态：最新一份合法性栅格 + 鼠标悬停格（M6）。
 *
 * <p>栅格是服务端一次性推下来的，客户端只读不猜；悬停格每帧用 {@link ScreenRay}
 * 从鼠标位置反查地面。整个类只在客户端加载。</p>
 */
public final class SetupClientState {

    private static SetupGridPayload grid;
    private static int hoverX = Integer.MIN_VALUE;
    private static int hoverZ = Integer.MIN_VALUE;
    private static long revision;

    private SetupClientState() {}

    /** 每帧把网络线程收到的栅格搬进来（只留最新一份）。 */
    public static void frame() {
        SetupGridPayload incoming = SetupGridInbox.poll();
        if (incoming != null) {
            grid = incoming.selecting() ? incoming : null;
            revision++;
            if (grid == null) {
                clearHover();
                // 选点结束（已落定 / 阶段切走）：二次确认的预览也一起撤，不留 stale 落点
                PlacementConfirm.reset();
            }
        }
    }

    /** 当前是否在选点模式。 */
    public static boolean selecting() {
        return grid != null;
    }

    /** 当前栅格（不在选点模式返回 {@code null}）。 */
    public static SetupGridPayload grid() {
        return grid;
    }

    /** 栅格版本号：变了说明要重画。 */
    public static long revision() {
        return revision;
    }

    public static void setHover(int x, int z) {
        hoverX = x;
        hoverZ = z;
    }

    public static void clearHover() {
        hoverX = Integer.MIN_VALUE;
        hoverZ = Integer.MIN_VALUE;
    }

    public static boolean hasHover() {
        return grid != null && hoverX != Integer.MIN_VALUE;
    }

    public static int hoverX() {
        return hoverX;
    }

    public static int hoverZ() {
        return hoverZ;
    }

    /** 悬停格的原因（没有悬停 / 不在选点返回 {@code null}）。 */
    public static SetupSites.Reason hoverReason() {
        if (!hasHover()) {
            return null;
        }
        return PlacementOverlay.reasonAt(hoverX, hoverZ);
    }

    /** 悬停提示文案（没有悬停返回空串）。 */
    public static String hoverHint() {
        if (!hasHover()) {
            return "";
        }
        SetupSites.Reason reason = PlacementOverlay.reasonAt(hoverX, hoverZ);
        return SetupHint.of(reason, grid.settleMinDistance(), grid.settleMinDistance());
    }

    /** 退出世界时清干净。 */
    public static void reset() {
        grid = null;
        revision++;
        clearHover();
        PlacementConfirm.reset();
    }
}
