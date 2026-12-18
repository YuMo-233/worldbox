package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 名牌的纯数学部分：两套朝向怎么切、牌面多大、谁能上屏、基向量怎么摆进 4×4 矩阵。
 *
 * <p>这个类<b>不 import 任何 net.minecraft</b>，JUnit 直接 new 出来测。真正画几何的是
 * {@link NameplateRenderer}。工单 §3.2 / §3.3 / §3.4 的规矩都落在这里，改数值只改这一个文件。</p>
 *
 * <p>牌面形状（item 184 照原作重做）：一条单行文字的深色细飘带。左端是半径 = 半高的圆
 * （纹章盘扣在上面），右端是一个尖角。飘带宽度随文字长度自适应，高度固定。</p>
 */
public final class NameplateLayout {

    /** 牌面朝向：透视段是真 billboard（世界里面向相机），正交段是屏幕对齐（像地图上的字）。 */
    public enum Mode {
        PERSPECTIVE,
        ORTHO
    }

    /**
     * 相机俯角 ≥ 这个值就当「正俯视」进正交段，≤ 另一个值才退回透视段，
     * 中间留 10° 滞回，免得在阈值附近来回抖。
     */
    public static final double PITCH_ENTER_ORTHO_DEGREES = 78.0;
    public static final double PITCH_LEAVE_ORTHO_DEGREES = 68.0;

    /** 距离 {@link #REFERENCE_DISTANCE} 格时，1 个牌面像素投影成屏幕像素的倍数（=字多大）。 */
    public static final double SCREEN_SCALE = 1.25;
    public static final double REFERENCE_DISTANCE = 32.0;
    /** 再近也别比这个倍数更小，不然牌面挤成一条线。 */
    public static final double MIN_DISTANCE_FACTOR = 1.0 / REFERENCE_DISTANCE;
    /** 透视段的封顶倍数：距离再远牌面也不继续变大，屏幕上就开始变小了。 */
    public static final double PERSPECTIVE_MAX_FACTOR = 8.0;
    /** 透视段的距离上限（格）。超出不画；正交段没有这道限制。 */
    public static final double MAX_PERSPECTIVE_DISTANCE = 1600.0;

    /**
     * 牌面高度（牌面像素）：单行飘带，高度固定。
     *
     * <p>20 牌面像素在参考距离处 = 25 个设备像素，刚好装下 9 字体像素 × 2 设备像素的字，
     * 上下各留 3～4 个设备像素，和原作「飘带只比字略高」一致。</p>
     */
    public static final int PLATE_HEIGHT_PIXELS = 20;

    /** 飘带宽度下限（牌面像素）：再短的城名也要能容下纹章、字号和右端尖角。 */
    public static final int BANNER_MIN_WIDTH_PIXELS = 64;

    /** 左侧纹章圆盘的半径（牌面像素）：比半高 10 大 1，圆盘上下各探出 1 像素。 */
    public static final int CREST_RADIUS_PIXELS = 11;

    // ---- 头像与小装饰（Item 188，牌面像素口径）----

    /**
     * 玩家皮肤头方块边长（牌面像素）。旧实现同口径（{@code AVATAR_SIZE = 18F}），
     * 放在飘带左端圆内：左端圆直径 = 牌高 = 20，18 方块上下各留 1 像素。
     */
    public static final int AVATAR_SIZE_PIXELS = 18;

    /** 头像方块左沿距飘带左边缘的牌面像素。4 + 18 = 22，正好等于纹章圆盘直径，文字左边沿不变。 */
    public static final int AVATAR_X_PIXELS = 4;

    /** 首都的皇冠角标边长（牌面像素）：约为头像直径的 1/3。 */
    public static final float CROWN_BADGE_PIXELS = AVATAR_SIZE_PIXELS / 3F;

    /** 军牌在头像右边挂的军旗图标边长（牌面像素），与纹章里的小图案同尺寸。 */
    public static final int ARMY_FLAG_PIXELS = 12;

    /** 军旗图标左沿距飘带左边缘的牌面像素：头像（4..22）之后空 2 像素。 */
    public static final int ARMY_FLAG_X_PIXELS = AVATAR_X_PIXELS + AVATAR_SIZE_PIXELS + 2;

    /** 军牌文字左边沿（牌面像素）：军旗（24..36）之后空 2 像素。 */
    public static final int ARMY_TEXT_START_PIXELS = ARMY_FLAG_X_PIXELS + ARMY_FLAG_PIXELS + 2;

    // ---- 头像积木块（Item 188 v5：城主格 + 盟友格拼成一整块，附庸另起一档见文件后部）----
    //
    // 口径（主人 2026-12-11 看图后亲口改的，别再改回去）：
    //   · 一整块 = 城主格 + 盟友格，**所有格等大、紧贴无缝、只留外轮廓**；
    //     附庸**不进这一块**（v4 曾把它当第 5 格混进来，v5 作废：地位不同、画法就要不同）；
    //   · 城主是第一格（底行最左），王冠角标贴城主格右上角，跟着城主的格走；
    //   · 块**原地**取代这块牌原来那张头像（4..22），文字起点 = 块右沿 + 空档；
    //     所以盟友数为 0 时就是一格 18 的城主头，跟 v3 之前逐像素一致，左端深色圆环也不动；
    //   · 格边长基准 18，**不再主动放大**（v3 那条「最大 1.5 倍 = 27」作废：块里有城主的头，
    //     放大等于把城主的头也放大，与「盟友跟城主一样大」直接冲突 —— 主人第一句挑的就是这个）；
    //   · 只在装不下时整体缩小：{@code cell = min(18, 36 / max(rows, cols))}，块最大占地仍 36×36；
    //   · 块以飘带中轴为中心：1 行时块高 18 < 牌高 20，正好嵌在飘带里不凸出；
    //     2 行及以上块高 36/48 > 牌高 20，必然上下对称地凸出；
    //   · 有玩家皮肤的格画皮肤头，**AI 王国没有玩家皮肤 ⇒ 画该王国的王国色纹章格**
    //     （不再按 playerUuid 过滤掉），**附庸格 = 纹章格 + 一条边条**，与普通盟友格区分。

    /**
     * 块里一格画什么（主人 2026-12-11 拍板：AI 盟友画王国色纹章格、附庸画纹章格 + 边条）。
     *
     * @param kind   格类型，见 {@link #LEADER} / {@link #PLAYER} / {@link #AI} / {@link #VASSAL}
     * @param uuid   玩家皮肤 UUID（只有皮肤格有；纹章格是空串）
     * @param color  王国色 ARGB（只有纹章格用得上；皮肤格填 0）
     * @param leader 这一格是不是城主格（<b>与类型无关</b>：AI 王国的城主格是纹章格，但仍是城主格，
     *               块照样原地顶替头像从 4 起排）
     */
    public record AllyCell(int kind, String uuid, int color, boolean leader) {

        /** 城主格（有玩家时是皮肤格）。 */
        public static final int LEADER = 0;
        /** 玩家盟友格：有玩家皮肤，画脸。 */
        public static final int PLAYER = 1;
        /** AI 格：没有玩家皮肤，画该王国的王国色纹章。 */
        public static final int AI = 2;
        /** 附庸格：画王国色纹章 + 一条边条（与普通盟友格区分）。 */
        public static final int VASSAL = 3;

        public AllyCell {
            uuid = uuid == null ? "" : uuid;
        }

        /** 城主格；{@code uuid} 空着就说明这国没玩家 → 格类型按 AI 纹章格画。 */
        public static AllyCell leader(String uuid, int color) {
            boolean hasPlayer = uuid != null && !uuid.isBlank();
            return new AllyCell(hasPlayer ? LEADER : AI, hasPlayer ? uuid : "", hasPlayer ? 0 : color, true);
        }

        /** 盟友格：有皮肤画脸，没皮肤画王国色纹章。 */
        public static AllyCell ally(String uuid, int color) {
            boolean hasPlayer = uuid != null && !uuid.isBlank();
            return new AllyCell(hasPlayer ? PLAYER : AI, hasPlayer ? uuid : "", hasPlayer ? 0 : color, false);
        }

        /** 附庸格：画王国色纹章（不画皮肤头）。v5 起附庸不画边条，靠「单独一档 + 缩小 + 连线」表地位。 */
        public static AllyCell vassal(int color) {
            return new AllyCell(VASSAL, "", color, false);
        }

        /** 这一格画纹章（不画皮肤头）。 */
        public boolean crest() {
            return kind == AI || kind == VASSAL;
        }

        /** 这一格是附庸。 */
        public boolean vassalCell() {
            return kind == VASSAL;
        }
    }

    /**
     * 块最大占地：外接方形边长 2 × 城主头像边长 = 36 牌面像素（最多 2 列 × 2 行的区域）。
     * 格边长按 {@code min(18, 占地 / max(行,列))} 自适应，格数多了就缩格而不是撑爆牌面。
     */
    public static final int ALLY_BLOCK_BOX_PIXELS = 2 * AVATAR_SIZE_PIXELS;

    /** 最多画几个格（城主格 + 盟友格 + 附庸格）；再多就画 5 格 + 一个「+N」角标格。 */
    public static final int MAX_ALLY_CELLS = 5;

    /** 块右沿到文字左边沿的空档（牌面像素）。 */
    public static final int ALLY_BLOCK_TEXT_GAP = 4;

    // ---- 附庸档（Item 188 v5：附庸不进盟友块，单独一档挂在下面）----
    //
    // 口径（主人 2026-12-11 亲口改的：「附庸或殖民地别用联盟一样的方式表现，联盟看上去应该是
    // 同等地位的，但附庸压根不是同等地位」）。地位差用「大小 + 位置 + 连线」三件事画：
    //   · 盟友（平级）= 城主格 + 盟友格，等大、同一块、居中分行 —— 保持 v4 不动；
    //   · 附庸（下级）= **单独一档**，边长缩到盟友格的 2/3，挂在盟友块**下方**，
    //     **左沿对齐城主格左沿**，格内只画该政体的王国色纹章（不画王冠、不画皮肤头）；
    //   · 两档之间画一条 1 像素的「└」直角短线（牌底近黑），没有这条线就读成「另一组小盟友」；
    //   · 附庸档最多 3 格，多的折成一个和附庸格等大的「+N」角标接在档尾。

    /** 附庸档最多画几格；再多就把剩下的折成一个等大的「+N」角标接在档尾。 */
    public static final int VASSAL_TIER_MAX_CELLS = 3;

    /** 附庸格边长 = {@code max(6, round(盟友格边长 × 2 / 3))} 的比值（分子 / 分母）。 */
    public static final int VASSAL_CELL_RATIO_NUMERATOR = 2;
    public static final int VASSAL_CELL_RATIO_DENOMINATOR = 3;

    /** 附庸格边长下限（牌面像素）：再缩就画不出可辨认的纹章了。 */
    public static final int VASSAL_CELL_MIN_PIXELS = 6;

    /** 盟友块下沿 ↔ 附庸档上沿之间的空档（牌面像素）：够画那条 1 像素的「└」短线。 */
    public static final int VASSAL_TIER_GAP_PIXELS = 3;

    /** 连线粗细（牌面像素）：1 像素的直角短线。 */
    public static final int VASSAL_LINK_PIXELS = 1;

    /** 连线「└」那一横有多长（牌面像素）：从竖笔拐进附庸档左沿，够读成折角就行。 */
    public static final int VASSAL_LINK_RUN_PIXELS = 2;

    private NameplateLayout() {}

    /**
     * 附庸档的几何（全部牌面像素，单行、左对齐、从左往右排）。
     *
     * <p>它是<b>单独一档</b>，不是盟友块里的一行：宽度 = 格数 × 格边长，左沿由调用方对齐到城主格左沿，
     * 上沿 = 盟友块下沿 + {@link #VASSAL_TIER_GAP_PIXELS}。格内是纹章（不画王冠），
     * 超过 {@link #VASSAL_TIER_MAX_CELLS} 的成员折成末格「+N」——那个角标<b>和附庸格等大</b>。</p>
     *
     * @param cellSize 附庸格边长（{@link #vassalCellSize}）
     * @param cells    真画出来的附庸格数（≤ {@link #VASSAL_TIER_MAX_CELLS}）
     * @param overflow 没画出来、折成「+N」的成员数（0 = 没溢出）
     */
    public record VassalTier(int cellSize, int cells, int overflow) {

        /** 不画附庸档。 */
        public static final VassalTier EMPTY = new VassalTier(0, 0, 0);

        /** 档里一共几个格（附庸格 + 有没有「+N」角标格）。 */
        public int slots() {
            return cells + (overflow > 0 ? 1 : 0);
        }

        public boolean present() {
            return slots() > 0;
        }

        /** 档宽（牌面像素）：单行等大紧贴，所以 = 格数 × 格边长。 */
        public int width() {
            return slots() * cellSize;
        }

        /** 档高（牌面像素）：单行，等于格边长。 */
        public int height() {
            return present() ? cellSize : 0;
        }

        /** 第 {@code slot} 格的档内左上角 x（从左往右排，档内坐标）。 */
        public int slotX(int slot) {
            return slot * cellSize;
        }

        /** 第 {@code slot} 格是不是「+N」角标格（末格 + 有溢出）。 */
        public boolean isBadge(int slot) {
            return overflow > 0 && slot == slots() - 1;
        }

        /** 第 {@code slot} 格对应第几个附庸（角标格返回 −1）。 */
        public int vassalIndexOf(int slot) {
            return isBadge(slot) || slot >= cells ? -1 : slot;
        }
    }

    /**
     * 附庸格边长（牌面像素）：{@code max(VASSAL_CELL_MIN_PIXELS, round(allyCell × 2 / 3))}。
     *
     * <p>算例：盟友格 18 → 附庸 12；盟友格缩到 12（格数多）→ 附庸 8；盟友格 9 → 6（撞下限）。</p>
     */
    public static int vassalCellSize(int allyCellSize) {
        int base = Math.max(1, allyCellSize);
        int scaled = (int) Math.round(
                base * VASSAL_CELL_RATIO_NUMERATOR / (double) VASSAL_CELL_RATIO_DENOMINATOR);
        return Math.max(VASSAL_CELL_MIN_PIXELS, scaled);
    }

    /**
     * 附庸个数 → 附庸档几何（纯函数，{@link VassalTier#EMPTY} 表示不画档）。
     *
     * @param allyCellSize 盟友块那一档的格边长（牌面像素，{@link AllyBlock#cellSize()}）
     * @param vassalCount  这块牌要画的附庸数（0 → 不画档）
     */
    public static VassalTier vassalTier(int allyCellSize, int vassalCount) {
        int count = Math.max(0, vassalCount);
        if (count <= 0) {
            return VassalTier.EMPTY;
        }
        int drawn = Math.min(count, VASSAL_TIER_MAX_CELLS);
        return new VassalTier(vassalCellSize(allyCellSize), drawn, count - drawn);
    }

    /**
     * 附庸档上沿在牌面里的 y（牌面像素，原点 = 飘带左上角，y 朝下）。
     *
     * <p>盟友块竖直居中于飘带中轴，所以它的下沿在 {@code (PLATE_H + blockHeight) / 2}；
     * 附庸档上沿 = 那个数 + {@link #VASSAL_TIER_GAP_PIXELS}。1 行的盟友块（高 18）时附庸档
     * 上沿 = 19 + 3 = 22 > 牌高 20 ⇒ 必然凸出飘带，这是设计口径。</p>
     *
     * @param blockHeight 盟友块的高（牌面像素，{@link AllyBlock#blockHeight()}；没有块时传 0）
     */
    public static float vassalTierTop(int blockHeight) {
        return (PLATE_HEIGHT_PIXELS + Math.max(0, blockHeight)) / 2F + VASSAL_TIER_GAP_PIXELS;
    }

    /**
     * 头像积木块的几何（全部牌面像素）。{@code m} 个格（城主格 + 盟友格 + 「+N」角标格）→ 一张居中分行的等大拼图。
     *
     * <p>行数/列数取 {@code cols = ceil(sqrt(m))}、{@code rows = ceil(m / cols)}，
     * <b>从下往上填</b>、余数放最上那行并<b>水平居中</b>，所以任何 {@code m} 都关于竖轴对称；
     * {@code m = 4}（或任何完全平方数）每行都填满，自然四方对称。</p>
     *
     * <p>{@code cellSize = min(AVATAR_SIZE_PIXELS, ALLY_BLOCK_BOX_PIXELS / max(rows, cols))}。
     * 算例：{@code m=1 → 18（18×18）}、{@code m=2 → 18（36×18）}、{@code m=3,4 → 18（36×36）}、
     * {@code m=5,6 → 12（36×24）}。格边长恒 ≤ 18，绝不比城主头像大。</p>
     *
     * @param cells    真画出来的<b>盟友</b>头格数（≤ {@link #MAX_ALLY_CELLS}；城主格另算，见 {@code leader}）
     * @param leader   块里有没有城主格（0 = 没有，1 = 有）。首都/军牌有，普通城没有
     * @param overflow 没画出来的盟友数（> 0 时最后那格是「+N」角标）
     */
    public record AllyBlock(int rows, int cols, int cellSize, int blockWidth, int blockHeight,
            int cells, int leader, int overflow) {

        /** 什么都不画（普通城且没有盟友）。 */
        public static final AllyBlock EMPTY = new AllyBlock(0, 0, 0, 0, 0, 0, 0, 0);

        /** 总格数 = 城主格 + 盟友头像格 + 有没有「+N」角标格。 */
        public int slots() {
            return leader + cells + (overflow > 0 ? 1 : 0);
        }

        public boolean present() {
            return slots() > 0;
        }

        /** 城主格在填格顺序里的下标；没有城主格返回 −1。城主恒是第一格（底行最左）。 */
        public int leaderSlot() {
            return leader > 0 ? 0 : -1;
        }

        public int rowCount(int rowFromTop) {
            int fromBottom = rows - 1 - rowFromTop;
            return Math.min(cols, slots() - fromBottom * cols);
        }

        /** 该行左边沿（块内坐标）：行内居中，所以左右留白相等。 */
        public int rowLeft(int rowFromTop) {
            return (blockWidth - rowCount(rowFromTop) * cellSize) / 2;
        }

        /** 第 {@code slot} 格的左上角 x（块内坐标）；填格顺序 = 从底行往上、行内从左到右。 */
        public int slotX(int slot) {
            int fromBottom = slot / cols;
            int indexInRow = slot - fromBottom * cols;
            int count = Math.min(cols, slots() - fromBottom * cols);
            return (blockWidth - count * cellSize) / 2 + indexInRow * cellSize;
        }

        /** 第 {@code slot} 格的左上角 y（块内坐标，0 = 块顶）。 */
        public int slotY(int slot) {
            int fromBottom = slot / cols;
            return (rows - 1 - fromBottom) * cellSize;
        }

        /** 第 {@code slot} 格对应哪个盟友格（播放盟友的下标）；城主格与「+N」格返回 −1。 */
        public int allyIndexOf(int slot) {
            int firstAlly = leader;
            int index = slot - firstAlly;
            if (index < 0 || index >= cells) {
                return -1;
            }
            return index;
        }
    }

    /**
     * 格数 → 块几何（纯函数）。{@code m} = 块里一共有几个格（城主格 + 盟友格 + 「+N」角标格）。
     *
     * @param m        格数（≤ 0 → {@link AllyBlock#EMPTY}）
     * @param leader   城主格数（0 或 1；决定 {@link AllyBlock#leaderSlot()}）
     * @param overflow 没画出来的盟友数（> 0 时末格是「+N」角标格，`m` 里已经算进去了）
     */
    public static AllyBlock allyBlockGeometry(int m, int leader, int overflow) {
        if (m <= 0) {
            return AllyBlock.EMPTY;
        }
        int ldr = leader > 0 ? 1 : 0;
        int badge = overflow > 0 ? 1 : 0;
        int cells = Math.max(0, m - ldr - badge);
        int cols = (int) Math.ceil(Math.sqrt(m));
        int rows = (int) Math.ceil(m / (double) cols);
        int cell = Math.min(AVATAR_SIZE_PIXELS, ALLY_BLOCK_BOX_PIXELS / Math.max(rows, cols));
        return new AllyBlock(rows, cols, cell, cols * cell, rows * cell, cells, ldr, overflow);
    }

    /** 格数 → 块几何（没有城主格、没有「+N」的简化口径，单测算例表直接喂 m=1..6）。 */
    public static AllyBlock allyBlockGeometry(int m) {
        return allyBlockGeometry(m, 0, 0);
    }

    /**
     * 块里每一格画什么（城主格 / 玩家盟友格 / AI 盟友纹章格 / 附庸纹章格）→ 块几何。
     *
     * <p>格数上限只卡「盟友格 + 附庸格」：这两类合计超过 {@link #MAX_ALLY_CELLS} 时末格画「+N」
     * （N = 被挤掉的成员数）。城主格是这块牌自己的头，<b>不占盟友名额</b>。填格顺序不变：
     * 第 0 格是城主格（底行最左），之后按盟友、附庸的顺序排。</p>
     *
     * @param cells 块里要画的格（不含「+N」）；{@code null} / 空时返回 {@link AllyBlock#EMPTY}（不画块）
     * @return 块几何；没有城主格又没有盟友时返回 {@link AllyBlock#EMPTY}（不画块）
     */
    public static AllyBlock allyBlock(List<AllyCell> cells) {
        if (cells == null || cells.isEmpty()) {
            return AllyBlock.EMPTY;
        }
        int ldr = cells.get(0).leader() ? 1 : 0;
        // 上限只卡「盟友格 + 附庸格」；城主格是这块牌自己的头，不占盟友名额
        int[] split = allyCells(cells.size() - ldr);
        int badge = split[1] > 0 ? 1 : 0;
        return allyBlockGeometry(ldr + split[0] + badge, ldr, split[1]);
    }

    /**
     * 飘带左边缘：左端是一个半径 = 半高的圆，圆心在 {@code -halfWidth + halfHeight}。
     *
     * @param halfWidth  飘带总半宽（含左端圆和右端尖角）
     * @param halfHeight 飘带半高
     * @param y          局部 y（牌面像素，原点在飘带中心，y 朝下）
     * @return 该行的左边缘 x；{@code |y|} 超出半高时按半高算（圆顶）
     */
    public static double bannerLeftEdge(double halfWidth, double halfHeight, double y) {
        double dy = Math.min(Math.abs(y), halfHeight);
        return -halfWidth + halfHeight - Math.sqrt(Math.max(0.0, halfHeight * halfHeight - dy * dy));
    }

    /**
     * 飘带右边缘：右端是一个尖角，从 {@code ±halfHeight} 处的 {@code halfWidth - tip}
     * 直线收到 {@code y = 0} 处的 {@code halfWidth}。
     *
     * @param halfWidth  飘带总半宽
     * @param halfHeight 飘带半高
     * @param tip        尖角长度（从尖角根部到顶点）
     * @param y          局部 y（牌面像素，原点在飘带中心，y 朝下）
     * @return 该行的右边缘 x
     */
    public static double bannerRightEdge(double halfWidth, double halfHeight, double tip, double y) {
        double dy = Math.min(Math.abs(y), halfHeight);
        return halfWidth - tip * dy / halfHeight;
    }

    /**
     * 带滞回的模式切换：已经在正交段时门槛低一点，没进的时候门槛高一点。
     *
     * @param current 上一帧的模式
     * @param pitchDegrees 相机俯角（0 = 平视，90 = 正下方看）
     */
    public static Mode nextMode(Mode current, double pitchDegrees) {
        if (current == Mode.ORTHO) {
            return pitchDegrees < PITCH_LEAVE_ORTHO_DEGREES ? Mode.PERSPECTIVE : Mode.ORTHO;
        }
        return pitchDegrees >= PITCH_ENTER_ORTHO_DEGREES ? Mode.ORTHO : Mode.PERSPECTIVE;
    }

    /**
     * 带滞回的模式切换，额外知道当前主投影是不是完整的正交投影。
     *
     * <p>俯瞰视角倾角生效时，相机 pitch 会从 90° 抬头到 75°（默认值），低于
     * {@link #PITCH_ENTER_ORTHO_DEGREES} 78°；但投影矩阵仍然是正交的、名牌坐标也是按正交屏幕算的。
     * 此时如果只按 pitch 判，名牌会被切回透视 layout，和实际正交投影错位。正交投影已经完整生效
     * （{@code orthoWeight >= 1}）时直接留在 ORTHO，不依赖相机抬头角度；退回透视时仍按原来的
     * 68° 滞回门槛离开 ORTHO，近景透视段的切换行为不变（Item 437）。</p>
     *
     * @param current 上一帧的模式
     * @param pitchDegrees 相机俯角（0 = 平视，90 = 正下方看）
     * @param orthoProjection 当前帧主投影是否是完整正交（权重 >= 1 且未被应急开关关掉）
     */
    public static Mode nextMode(Mode current, double pitchDegrees, boolean orthoProjection) {
        if (orthoProjection) {
            return Mode.ORTHO;
        }
        return nextMode(current, pitchDegrees);
    }

    /**
     * 一格像素在世界里有多大。
     *
     * <p>两段都按「距离越远世界尺寸越大」走，这样屏幕占比基本不变：正交段<b>不封顶</b>
     * （飞多高都读得清），透视段封顶（{@link #PERSPECTIVE_MAX_FACTOR} 倍），再远就在屏幕上变小。</p>
     */
    public static double worldPerPixel(double distance, Mode mode, double baseWorldPerPixel) {
        double distanceFactor = Math.max(distance, MIN_DISTANCE_FACTOR * REFERENCE_DISTANCE) / REFERENCE_DISTANCE;
        if (mode == Mode.PERSPECTIVE) {
            distanceFactor = Math.min(distanceFactor, PERSPECTIVE_MAX_FACTOR);
        }
        return baseWorldPerPixel * distanceFactor;
    }

    /**
     * 牌面「打底」大小：让距离 {@link #REFERENCE_DISTANCE} 格时 1 个牌面像素正好是
     * {@link #SCREEN_SCALE} 个屏幕像素。
     *
     * <p>屏幕像素/格 = 屏幕高 / (2 × 距离 × tan(fov/2))，所以 1 格 = 这么多个牌面像素；
     * 两个参数都从当前帧的投影矩阵与帧缓冲尺寸来，换分辨率、改 FOV 都自动跟着走。</p>
     *
     * @param tanHalfFovY {@code 1 / projection.m11()}，正切值的倒数
     * @param framebufferHeight 帧缓冲高度（物理像素）
     */
    public static double baseWorldPerPixel(double tanHalfFovY, int framebufferHeight) {
        if (!(tanHalfFovY > 0.0) || framebufferHeight <= 0) {
            return 1.0;
        }
        return 2.0 * REFERENCE_DISTANCE * tanHalfFovY / framebufferHeight * SCREEN_SCALE;
    }

    /**
     * 把「右 / 下 / 法线 + 每像素世界尺寸」拼成 4×4 矩阵：列 0 = right、列 1 = down、列 2 = normal，
     * 三个基向量都乘上 {@code scale}（每牌面像素多少格）。
     *
     * <p><b>坑：</b>{@code Matrix4f(m00, m01, m02, m03, m10, ...)} 的参数是<b>按列</b>给的
     * （m01 是「第 0 列第 1 行」，不是第一行第二列）。所以前三组参数写列 0 的 x/y/z，
     * 也就是 right 的三个分量；写成「行」就是基向量矩阵的转置，牌面会被拧成一条斜的窄条，
     * 而且只有在相机轴正好对齐世界轴（比如正俯视）时才看不出毛病。</p>
     */
    public static Matrix4f basisMatrix(Vector3f right, Vector3f down, Vector3f normal, float scale) {
        return new Matrix4f(
                right.x * scale, right.y * scale, right.z * scale, 0F,
                down.x * scale, down.y * scale, down.z * scale, 0F,
                normal.x * scale, normal.y * scale, normal.z * scale, 0F,
                0F, 0F, 0F, 1F);
    }

    /** 一块待选的牌子。{@code onScreen} 由渲染器投影算好（纯数学这边不碰相机）。 */
    public record Candidate(int kind, int id, double distance, int population,
                            boolean selected, boolean onScreen) {}

    /** 先按「选中 → 人口多 → 距离近」排：人口多的先拿到避让的好位置。 */
    private static final Comparator<Candidate> RANK = Comparator
            .comparing(Candidate::selected).reversed()
            .thenComparing(Comparator.comparingInt(Candidate::population).reversed())
            .thenComparingDouble(Candidate::distance)
            .thenComparingInt(Candidate::id);

    /** 画的时候从远到近（近的后画盖住远的），选中的那块永远最后一个画。 */
    private static final Comparator<Candidate> DRAW_ORDER = Comparator
            .comparing(Candidate::selected)
            .thenComparing(Comparator.comparingDouble(Candidate::distance).reversed());

    /**
     * 挑出这一帧真要画的牌子，并按绘制顺序（远 → 近，选中的最后）排好。
     *
     * <p><b>数量上限已取消（Item 188）：</b>屏幕内的牌子一块不落全画，远近靠透明度表达
     * （{@link #fadeAlpha}），不再按人口截前 N 块。仍保留两道与数量无关的剔除：
     * 屏幕外的一律不画；透视段再加距离上限 {@link #MAX_PERSPECTIVE_DISTANCE}。</p>
     */
    public static List<Candidate> choose(List<Candidate> candidates, Mode mode) {
        List<Candidate> visible = new ArrayList<>(candidates.size());
        for (Candidate candidate : candidates) {
            if (candidate == null || !candidate.onScreen()) {
                continue;
            }
            if (mode == Mode.PERSPECTIVE && candidate.distance() > MAX_PERSPECTIVE_DISTANCE) {
                continue;
            }
            visible.add(candidate);
        }
        visible.sort(RANK);

        List<Candidate> chosen = new ArrayList<>(visible.size());
        // 选中的那块先占名额：它永远画在最上层，排序上也不许被挤掉
        for (Candidate candidate : visible) {
            if (candidate.selected()) {
                chosen.add(candidate);
            }
        }
        for (Candidate candidate : visible) {
            if (!candidate.selected()) {
                chosen.add(candidate);
            }
        }
        chosen.sort(DRAW_ORDER);
        return chosen;
    }

    /**
     * 距离淡出：近景段按相机到城中心的距离给整块牌的透明度。
     *
     * <p>口径（主人 2026-12-10 定的 A 案）：{@code d <= near} 全实；{@code near < d < far}
     * 线性降到 {@code minAlpha}；{@code d >= far} 恒为 {@code minAlpha}（不消失，还能看见远处有牌）。
     * 三个参数都来自 {@code worldbox-common.toml}。</p>
     *
     * <p>退化保护：{@code far <= near}（配置写反了）时不再插值，按 {@code d <= near} 二值化，
     * 免得除零。{@code minAlpha} 夹在 [0,1]。</p>
     *
     * @param distance 相机位置到城/军队中心的欧氏距离（格）
     * @param near     开始变虚的距离（格）
     * @param far      降到最虚的距离（格）
     * @param minAlpha 最虚时的透明度（0..1）
     * @return 透明度，1.0 = 全实
     */
    public static float fadeAlpha(double distance, double near, double far, double minAlpha) {
        double rawFloor = Double.isNaN(minAlpha) ? 0.0 : minAlpha;
        double floor = Math.max(0.0, Math.min(1.0, rawFloor));
        if (distance <= near) {
            return 1.0F;
        }
        if (!(far > near)) {
            return (float) floor;
        }
        if (distance >= far) {
            return (float) floor;
        }
        double t = (distance - near) / (far - near);
        return (float) (1.0 + (floor - 1.0) * t);
    }

    /**
     * 把「近景段的距离淡出」和「沙盘段不衰减」合成一个透明度。
     *
     * <p>主人 2026-12-10：<b>沙盘模式不做透明度衰减</b>。所以正交权重 {@code w = 0}（近景）时
     * 用距离淡出值，{@code w = 1}（沙盘俯瞰）时恒 1.0，中间按 {@code w} 线性混合 —— 300ms 的
     * 投影过渡期里牌不会突然变实或变虚。</p>
     *
     * @param perspectiveAlpha {@link #fadeAlpha} 的结果（近景段想要的透明度）
     * @param orthoWeight      {@code ViewState.orthoWeight()}，0 = 近景，1 = 沙盘
     * @return 本帧该用的透明度
     */
    public static float viewAlpha(float perspectiveAlpha, float orthoWeight) {
        float w = Math.max(0.0F, Math.min(1.0F, orthoWeight));
        return perspectiveAlpha + (1.0F - perspectiveAlpha) * w;
    }

    /**
     * 把透明度乘进一个 ARGB 颜色。
     *
     * <p>世界层所有几何都是自建纯色 RenderType（顶点色带 alpha），所以整块牌淡出就是
     * 把每个顶点色过一遍这里。{@code alpha >= 1} 时原样返回，避免 0xFF 反复乘出 0xFE。</p>
     *
     * @param argb  原色（alpha 一般已是 0xFF）
     * @param alpha 0..1
     * @return 乘过 alpha 的新色
     */
    public static int scaleAlpha(int argb, float alpha) {
        if (alpha >= 1.0F) {
            return argb;
        }
        int a = Math.round(((argb >>> 24) & 0xFF) * Math.max(0.0F, alpha));
        return (Math.max(0, Math.min(255, a)) << 24) | (argb & 0xFFFFFF);
    }

    /**
     * 块里要画几个格、溢出几个（城主格、盟友格、附庸格都算格）。
     *
     * <p>格数上限 {@link #MAX_ALLY_CELLS}：不超过上限就一格一个；超了就画满上限的 5 格 +
     * 最后那格画「+N」（N = 没画出来的成员数），格数恒 ≤ 上限 + 1，牌面宽度不会被同盟人数撑爆。
     * 格子的排布见 {@link #allyBlockGeometry}。</p>
     *
     * @param memberCount 块里要画的格数（城主格 + 盟友格 + 附庸格）
     * @return {@code [画出来的格数, 溢出的 +N]}；都为 0 表示不画这块
     */
    public static int[] allyCells(int memberCount) {
        int count = Math.max(0, memberCount);
        if (count <= MAX_ALLY_CELLS) {
            return new int[] {count, 0};
        }
        return new int[] {MAX_ALLY_CELLS, count - MAX_ALLY_CELLS};
    }

    /** 一块牌在屏幕上的矩形：中心点 + 宽高（屏幕像素）。 */
    public record ScreenBox(int kind, int id, double centerX, double centerY,
                            double width, double height, int rank, boolean selected) {}

    /** 避让结果：offsetY 是屏幕像素，正 = 往下挪；被丢弃的牌不出现在结果里。 */
    public record Placement(ScreenBox box, double offsetY) {}

    /** 屏幕上的一点（左上角原点，y 向下），单位与调用方给的分辨率一致。 */
    public record ScreenPoint(double screenX, double screenY) {}

    /**
     * 正交投影口径：视图空间里「相机右边 / 相机上方」的偏移 → 屏幕像素。
     *
     * <p>为什么要有这一份：透视投影下屏幕位置和深度强相关，{@code ScreenProjector} 那套
     * （除以 {@code depth * tan(fov/2)}）是对的；正交下来多少格就是多少格，再也不除深度，
     * 拿透视口径去投会把牌算到屏幕外（G127 的实测：city1 在 y=240 被算成屏幕 x=-46，
     * 明明看得见却被当成出屏丢掉）。</p>
     *
     * <p>{@code halfHeight} 必须和 {@code ProjectionMorph.ortho} 用同一份（即
     * {@code ProjectionMorph.viewHalfHeight}），{@code aspect} = 宽 / 高；屏幕位置
     * {@code = 中心 + (偏移 / 半宽半高) × 半屏}，不做任何深度缩放。</p>
     */
    public static ScreenPoint orthoProject(double offsetRight, double offsetUp,
            double halfHeight, double aspect, int screenWidth, int screenHeight) {
        double safeHalfHeight = Math.max(1.0E-6, halfHeight);
        double safeAspect = aspect > 1.0E-6 ? aspect : 1.0;
        double halfWidth = safeHalfHeight * safeAspect;
        double ndcX = offsetRight / halfWidth;
        double ndcY = offsetUp / safeHalfHeight;
        return new ScreenPoint((ndcX + 1.0) * 0.5 * screenWidth, (1.0 - ndcY) * 0.5 * screenHeight);
    }

    /**
     * 一块牌在屏幕上的矩形是否和屏幕相交（只要压到一点就算看得见）。
     *
     * <p>和 {@link #avoidOverlaps} 吃的是同一份 {@link ScreenBox}，所以「算不算在屏内」
     * 与「能不能摆得下」不会各说各话。</p>
     */
    public static boolean boxTouchesScreen(ScreenBox box, int screenWidth, int screenHeight) {
        if (box == null) {
            return false;
        }
        double halfWidth = box.width() * 0.5;
        double halfHeight = box.height() * 0.5;
        return box.centerX() + halfWidth >= 0.0 && box.centerX() - halfWidth <= screenWidth
                && box.centerY() + halfHeight >= 0.0 && box.centerY() - halfHeight <= screenHeight;
    }

    /** 垂直错开时两块牌之间至少留的间距（屏幕像素）。 */
    private static final double OVERLAP_GAP = 2.0;
    /** 每块牌最多上下试几档（挪太远就和城对不上了）。 */
    private static final int MAX_AVOID_STEPS = 3;
    /** 牌离屏幕边缘至少留的边距（屏幕像素）。 */
    private static final double SCREEN_MARGIN = 4.0;

    /**
     * 屏幕空间重叠避让：只上下错开，不左右挪。
     *
     * <p>优先级：选中的牌永远第一；其余按 {@code rank}（城=人口，军队=兵力）从大到小，
     * 再按离屏幕中心近的优先，最后按 {@code id} 小的优先。按优先级依次摆放，每块先试原位；
     * 被已摆好的牌压住就依次试 +1 步、-1 步、+2 步、-2 步、+3 步、-3 步（步长 = 该牌高度 + 2px）。
     * 任何候选位置都必须让牌完整落在屏幕内（留 4px 边距）；所有位置都不行就<b>不画</b>，
     * 绝不留叠字。矩形相交判定留 2px 余量（贴边不算压）。</p>
     *
     * <p>输出顺序与输入顺序一致（渲染层仍按原来的远→近顺序画），被丢弃的牌不出现在结果里。
     * 选中的牌永远不挪（offsetY = 0）、永远不丢。</p>
     */
    public static List<Placement> avoidOverlaps(List<ScreenBox> boxes, int screenWidth, int screenHeight) {
        if (boxes == null || boxes.isEmpty()) {
            return List.of();
        }
        int count = boxes.size();
        double screenCenterX = screenWidth / 2.0;
        double screenCenterY = screenHeight / 2.0;
        Comparator<ScreenBox> priority = Comparator
                .comparing(ScreenBox::selected).reversed()
                .thenComparing(Comparator.comparingInt(ScreenBox::rank).reversed())
                .thenComparingDouble(box -> sq(box.centerX() - screenCenterX) + sq(box.centerY() - screenCenterY))
                .thenComparingInt(ScreenBox::id);

        List<Integer> order = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            if (boxes.get(i) != null) {
                order.add(i);
            }
        }
        order.sort((a, b) -> priority.compare(boxes.get(a), boxes.get(b)));

        boolean[] placed = new boolean[count];
        double[] offsets = new double[count];
        for (int index : order) {
            ScreenBox box = boxes.get(index);
            if (box.selected()) {
                // 选中的永远不挪、永远不丢：原位就是唯一位置
                placed[index] = true;
                offsets[index] = 0.0;
                continue;
            }
            double step = box.height() + OVERLAP_GAP;
            for (int attempt = 0; attempt <= MAX_AVOID_STEPS * 2; attempt++) {
                double offset = attempt == 0 ? 0.0 : candidateOffset(attempt, step);
                if (!insideScreen(box, offset, screenWidth, screenHeight)) {
                    continue;
                }
                if (!collides(box, offset, boxes, placed, offsets)) {
                    placed[index] = true;
                    offsets[index] = offset;
                    break;
                }
            }
        }

        List<Placement> placements = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            if (placed[i]) {
                placements.add(new Placement(boxes.get(i), offsets[i]));
            }
        }
        return placements;
    }

    /** attempt 1..6 → +1 步、-1 步、+2 步、-2 步、+3 步、-3 步。 */
    private static double candidateOffset(int attempt, double step) {
        int magnitude = (attempt + 1) / 2;
        return attempt % 2 == 1 ? magnitude * step : -magnitude * step;
    }

    private static boolean insideScreen(ScreenBox box, double offsetY, int screenWidth, int screenHeight) {
        double left = box.centerX() - box.width() / 2.0;
        double right = box.centerX() + box.width() / 2.0;
        double top = box.centerY() + offsetY - box.height() / 2.0;
        double bottom = box.centerY() + offsetY + box.height() / 2.0;
        return left >= SCREEN_MARGIN && right <= screenWidth - SCREEN_MARGIN
                && top >= SCREEN_MARGIN && bottom <= screenHeight - SCREEN_MARGIN;
    }

    /** 和已摆好的牌比：两个方向都压住超过 2px 才算「压」，贴边不算。 */
    private static boolean collides(ScreenBox box, double offsetY, List<ScreenBox> boxes,
            boolean[] placed, double[] offsets) {
        for (int i = 0; i < boxes.size(); i++) {
            if (!placed[i]) {
                continue;
            }
            ScreenBox other = boxes.get(i);
            double dx = Math.abs(box.centerX() - other.centerX());
            double dy = Math.abs(box.centerY() + offsetY - other.centerY() - offsets[i]);
            double limitX = (box.width() + other.width()) / 2.0 - OVERLAP_GAP;
            double limitY = (box.height() + other.height()) / 2.0 - OVERLAP_GAP;
            if (dx < limitX && dy < limitY) {
                return true;
            }
        }
        return false;
    }

    private static double sq(double value) {
        return value * value;
    }
}
