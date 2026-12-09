package com.yumo233.worldbox.client.ui;

import java.util.Objects;

import com.yumo233.worldbox.client.FarTerrainClient;

import com.yumo233.worldbox.client.ui.TerritoryClaim.Height;

/**
 * 疆域高度源的统一开关（工单 Item 166 第 7 条：A/B 用同一套开关）。
 *
 * <p>默认用 {@link FarTerrainClient#renderedTopYAt(int, int)}（像素精灵贴地的渲染顶面）：
 * 用 {@code surfaceYAt} 会站到格内低处，被凸出地皮挡住，俯瞰时填充格被地形挡掉的像素偏多。</p>
 *
 * <p>A/B 验证时切回旧口径，两个入口都行：</p>
 * <ul>
 *   <li>启动参数 {@code -Dworldbox.territory.height=raw}；</li>
 *   <li>运行期指令 {@code /worldbox territory height raw|rendered}，同一机位当场换口径重拍，
 *       世界与相机都不用重开 —— 云端 A/B 图就是这么做出来的（指令只改系统属性，
 *       本类读到值变了就换查询，几何签名里也带了口径名，下一帧强制重建）。</li>
 * </ul>
 */
public final class TerritoryGround {

    /** 系统属性名。取值 {@code raw} / {@code surface} = 旧口径（{@code surfaceYAt}），其它 = 渲染顶面。 */
    public static final String PROPERTY = "worldbox.territory.height";

    /** 旧口径：原始高度图（{@link FarTerrainClient#surfaceYAt(int, int)}）。 */
    private static final Height RAW = (x, z) -> FarTerrainClient.surfaceYAt(x, z);

    private static final Height RENDERED = (x, z) -> FarTerrainClient.renderedTopYAt(x, z);

    /** 上次解析用的属性原文（null = 没设过）。属性值变了就重新解析，见 {@link #height()}。 */
    private static volatile String resolvedFrom;

    private static volatile Height resolved = RENDERED;

    private TerritoryGround() {
    }

    /** 疆域用的高度查询。属性（运行期指令改的就是它）变了会自动换口径。 */
    public static Height height() {
        String value = System.getProperty(PROPERTY);
        if (!Objects.equals(value, resolvedFrom)) {
            resolvedFrom = value;
            resolved = resolve(value);
        }
        return resolved;
    }

    /** 当前口径的名字，写进重建日志方便 A/B 对上。 */
    public static String name() {
        return height() == RAW ? "surfaceYAt" : "renderedTopYAt";
    }

    /** 属性值能不能认出（给指令回执用，不改任何状态）。 */
    public static boolean known(String value) {
        if (value == null) {
            return false;
        }
        String normalized = value.trim().toLowerCase(java.util.Locale.ROOT);
        return normalized.equals("raw") || normalized.equals("surface")
                || normalized.equals("rendered") || normalized.equals("top");
    }

    private static Height resolve(String value) {
        if (value != null) {
            String normalized = value.trim().toLowerCase(java.util.Locale.ROOT);
            if (normalized.equals("raw") || normalized.equals("surface")) {
                return RAW;
            }
            if (!normalized.equals("rendered") && !normalized.equals("top")) {
                System.out.println("[worldbox] 疆域高度属性 " + PROPERTY + "=" + value
                        + " 无法识别，用渲染顶面（可取值 raw / surface / rendered）");
            }
        }
        return RENDERED;
    }
}
