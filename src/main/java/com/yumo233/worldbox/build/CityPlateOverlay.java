package com.yumo233.worldbox.build;

import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.sandbox.HeightmapOverlay;
import com.yumo233.worldbox.sandbox.SandboxParams;

import net.minecraft.server.level.ServerLevel;

import java.util.List;

/**
 * 城市地坪进「远景高度图」的那一条覆盖层（交付 B §5）：把城市整平后的地坪接进
 * {@link SandboxHeightmapSender} 的装饰链。
 *
 * <p>沙盘里真正长出来的地表 = 生成器地形 + 城市把这块地整平后的高度。远景体素只吃高度图
 * （建筑体积和屋顶颜色走像素精灵，不进高度图），所以城市要给高度图一个「相对生成器地表的高度」：
 * 平台内一列加 {@code 1 + columnDelta}，其余列不管。</p>
 *
 * <p>纯逻辑（抬高量表、矩形队列、和雕塑链的先后）在 {@link HeightmapOverlay}——那边不碰 MC，
 * 单测直接跑；本类只做「平台 → 抬高量」的换算，并把它挂到服务端高度图上。两条链的
 * <b>顺序是「先雕塑、后城市」</b>：雕塑答了绝不会被城市盖掉。</p>
 */
public final class CityPlateOverlay implements SandboxHeightmapSender.ColumnPlate {
    private static final CityPlateOverlay INSTANCE = new CityPlateOverlay();

    private CityPlateOverlay() {
    }

    public static CityPlateOverlay get() {
        return INSTANCE;
    }

    /**
     * 登记/更新一座城的地坪。{@code platform == null}（tier 1/2 没有平台）按撤除处理。
     *
     * <p>只记地盘、不铺方块：真正落到高度图上的时间是装饰层被增量刷新的那一刻
     * （见 {@code CityPlateRefresher}）。</p>
     */
    public static void put(int cityId, int centerX, int centerZ, CityLayout.Platform platform) {
        if (platform == null) {
            HeightmapOverlay.remove(cityId);
            return;
        }
        HeightmapOverlay.resize(SandboxParams.get().size());
        HeightmapOverlay.put(cityId, centerX, centerZ, platform.columnDelta());
    }

    /** 拆城：把它占的那几列还给生成器地形。 */
    public static void remove(int cityId) {
        HeightmapOverlay.remove(cityId);
    }

    /** 世界停了：全清。 */
    public static void clearAll() {
        HeightmapOverlay.clearAll();
    }

    /** 有没有待重算的城占地。 */
    public static boolean hasPending() {
        return HeightmapOverlay.hasPending();
    }

    /** 待重算矩形快照（不清队列）。 */
    public static List<int[]> pendingRects() {
        return HeightmapOverlay.pendingRects();
    }

    /** 重算完了，把队列清掉。 */
    public static void takeChanges() {
        HeightmapOverlay.takeChanges();
    }

    /** 当前登记了几座城。 */
    public static int cityCount() {
        return HeightmapOverlay.cityCount();
    }

    @Override
    public int topDelta(ServerLevel level, int x, int z) {
        return HeightmapOverlay.topDelta(x, z);
    }
}
