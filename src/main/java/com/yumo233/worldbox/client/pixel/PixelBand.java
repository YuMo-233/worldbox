package com.yumo233.worldbox.client.pixel;

/**
 * 沙盘俯瞰（正交）段的<b>像素档位</b>：按「正交视野半高 viewHalfHeight」分近 / 中远 / 最远三档。
 *
 * <p>本类<b>不引用任何 {@code net.minecraft} 类型</b>（也不碰 JOML / GL），纯算术，单测直接喂数字。
 * 切点照原版 WorldBox 的 240 / 400（单位是「世界格」，就是 {@code ProjectionMorph.viewHalfHeight}
 * 算出来的那个数），参数由 {@code worldbox-common.toml} 的 {@code sandbox.pixelBand*} 三项给出。</p>
 *
 * <p>三档各自怎么画，见 {@link SandboxPixelRenderer}：</p>
 * <ul>
 *   <li>{@link Band#NEAR}：画布 = 屏幕分辨率 / 4（一格 4 物理像素），和改动前一致；</li>
 *   <li>{@link Band#MID}：画布跟世界锁死 —— 宽高 = 地图格数，一格一像素，相机缩放它，精灵照画；</li>
 *   <li>{@link Band#FAR}：同一张世界锁死画布，但精灵层不画；一格投影不足 1 屏幕像素时改平滑采样。</li>
 * </ul>
 *
 * <p><b>为什么要迟滞</b>：正交视野半高是相机高度的连续函数，相机在切点附近上下晃（滚轮、缓动、水面
 * 浮动）会让档位每帧翻一次，每翻一次画布就从「屏幕 / 4」跳到「地图格数」再跳回来 —— 离屏缓冲反复
 * resize、精灵层反复重建，帧率直接塌。所以切点带 {@code hysteresis} 的相对滞回带：往外走要越过
 * {@code 切点 × (1 + h)}，往回走要低于 {@code 切点 × (1 - h)}。</p>
 */
public final class PixelBand {

    /** 三档。名字里的 NEAR / MID / FAR 指的是「正交视野由近到远」，和 {@code ViewState.Phase} 无关。 */
    public enum Band {
        /** 近段：{@code vhh <= nearMax}。 */
        NEAR("近段", "NEAR"),
        /** 中远段：{@code nearMax < vhh <= midMax}。 */
        MID("中远段", "MID"),
        /** 最远段：{@code vhh > midMax}。 */
        FAR("最远段", "FAR");

        private final String cn;
        private final String id;

        Band(String cn, String id) {
            this.cn = cn;
            this.id = id;
        }

        /** 给人看的中文名（`/worldbox view pixel` 与日志用）。 */
        public String cn() {
            return this.cn;
        }

        /** 稳定英文 id（日志 / 报告 / 测试断言用，别本地化）。 */
        public String id() {
            return this.id;
        }
    }

    /** 原版 WorldBox 的近段上限（世界格）。配置项 {@code sandbox.pixelBandNearMax} 的默认值。 */
    public static final double DEFAULT_NEAR_MAX = 240.0;
    /** 原版 WorldBox 的中远段上限（世界格）。配置项 {@code sandbox.pixelBandMidMax} 的默认值。 */
    public static final double DEFAULT_MID_MAX = 400.0;
    /** 默认相对滞回带（8%）：切点两侧各留这么多，相机小抖不翻档。 */
    public static final double DEFAULT_HYSTERESIS = 0.08;
    /** 一格投影不足这么多屏幕像素就改平滑采样（工单：不足 1 像素时取消像素网格）。 */
    public static final double SMOOTH_BELOW_PIXELS = 1.0;

    private PixelBand() {
    }

    /**
     * 不带迟滞的裸切点：{@code vhh <= nearMax} 近段，{@code <= midMax} 中远段，再往上最远段。
     *
     * <p>边界口径照工单：240 还算近段、241 进中远段；400 还算中远段、401 进最远段。</p>
     */
    public static Band raw(double viewHalfHeight, double nearMax, double midMax) {
        if (viewHalfHeight <= nearMax) {
            return Band.NEAR;
        }
        return viewHalfHeight <= midMax ? Band.MID : Band.FAR;
    }

    /**
     * 带迟滞的档位判定：{@code previous} 是上一帧的档位（{@code null} = 第一次算，等价于裸切点）。
     *
     * <p>规则（{@code h} = 相对滞回带，配置项 {@code sandbox.pixelBandHysteresis}）：</p>
     * <ul>
     *   <li>上一帧近段：越过 {@code nearMax × (1+h)} 才进中远段，越过 {@code midMax × (1+h)} 直接进最远段；</li>
     *   <li>上一帧中远段：低于 {@code nearMax × (1-h)} 才算回近段，越过 {@code midMax × (1+h)} 才进最远段；</li>
     *   <li>上一帧最远段：低于 {@code midMax × (1-h)} 才算回中远段，低于 {@code nearMax × (1-h)} 直接算近段。</li>
     * </ul>
     *
     * <p>同一次调用里最多跨一档（除非相机被瞬移：那也没关系，档位本来就是相机高度的函数），
     * 并且「同一个 vhh 值反复喂进来，结果永远不变」——这就是不抖的判据。</p>
     */
    public static Band resolve(double viewHalfHeight, Band previous, double nearMax, double midMax, double hysteresis) {
        if (previous == null) {
            return raw(viewHalfHeight, nearMax, midMax);
        }
        double h = clampHysteresis(hysteresis);
        double nearUp = nearMax * (1.0 + h);
        double nearDown = nearMax * (1.0 - h);
        double midUp = midMax * (1.0 + h);
        double midDown = midMax * (1.0 - h);
        return switch (previous) {
            case NEAR -> {
                if (viewHalfHeight > midUp) {
                    yield Band.FAR;
                }
                yield viewHalfHeight > nearUp ? Band.MID : Band.NEAR;
            }
            case MID -> {
                if (viewHalfHeight > midUp) {
                    yield Band.FAR;
                }
                yield viewHalfHeight < nearDown ? Band.NEAR : Band.MID;
            }
            case FAR -> {
                if (viewHalfHeight < nearDown) {
                    yield Band.NEAR;
                }
                yield viewHalfHeight < midDown ? Band.MID : Band.FAR;
            }
        };
    }

    /**
     * 世界锁死的画布尺寸：一格一像素，所以宽高都等于地图格数。
     *
     * @param boardSize 棋盘边长（格），来自高度图 / 棋盘参数，不许硬写 1024
     */
    public static int worldLockedCanvas(int boardSize) {
        return Math.max(1, boardSize);
    }

    /**
     * 近段（或像素档不生效时）的画布尺寸：屏幕分辨率 / {@code artScale}，和改动前一致。
     *
     * @param screenSize 屏幕宽或高（物理像素）
     * @param artScale   一个艺术像素几个设备像素（{@code SandboxPixelRenderer.scale()}）
     */
    public static int screenCanvas(int screenSize, int artScale) {
        int scale = Math.max(1, artScale);
        return Math.max(1, Math.round(screenSize / (float) scale));
    }

    /**
     * 一格（一个世界方块）在屏幕上投影像素数。
     *
     * <p>正交投影下屏幕纵向覆盖 {@code 2 × vhh} 格，所以 {@code 屏幕高 / (2 × vhh)}。
     * 这个数 &lt; {@link #SMOOTH_BELOW_PIXELS} 时一格连一个屏幕像素都占不满，再按像素网格画只会
     * 抖成噪点，于是取消像素网格、改平滑采样（见 {@link #smooth}）。</p>
     */
    public static double pixelsPerCell(double screenHeight, double viewHalfHeight) {
        if (!(viewHalfHeight > 0.0)) {
            return 0.0;
        }
        return screenHeight / (2.0 * viewHalfHeight);
    }

    /** 这一档要不要改平滑采样（取消像素网格）。 */
    public static boolean smooth(Band band, double pixelsPerCell) {
        return band == Band.FAR && pixelsPerCell < SMOOTH_BELOW_PIXELS;
    }

    /** 最远段关精灵（工单 §3：最远段精灵不画）。 */
    public static boolean spritesVisible(Band band) {
        return band != Band.FAR;
    }

    /** 档位要不要走「画布跟世界锁死」那条路（中远 / 最远）。 */
    public static boolean worldLocked(Band band) {
        return band == Band.MID || band == Band.FAR;
    }

    private static double clampHysteresis(double hysteresis) {
        if (!(hysteresis > 0.0)) {
            return 0.0;
        }
        return Math.min(hysteresis, 0.5);
    }

    /**
     * 一帧的档位状态机：记住上一帧的档位，其余全是纯函数。
     *
     * <p>放在客户端渲染线程用（单线程），所以不加锁。</p>
     */
    public static final class Tracker {
        private Band current;

        /** 上一帧的档位（还没算过是 {@code null}）。 */
        public Band current() {
            return this.current;
        }

        /** 喂一个 vhh，返回这一帧的档位。 */
        public Band update(double viewHalfHeight, double nearMax, double midMax, double hysteresis) {
            this.current = resolve(viewHalfHeight, this.current, nearMax, midMax, hysteresis);
            return this.current;
        }

        /** 离开俯瞰段 / 卸载世界时清掉，下次重新按裸切点定档。 */
        public void reset() {
            this.current = null;
        }
    }
}
