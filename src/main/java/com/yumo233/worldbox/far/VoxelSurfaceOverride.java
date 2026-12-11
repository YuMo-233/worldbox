package com.yumo233.worldbox.far;

/**
 * 远景「地表方块覆盖色」：把每个体素列<b>地表那一格的方块状态</b>折成一个远景覆盖色。
 *
 * <p>Item 217 在<b>方块层</b>把受灾地表换成了 {@code coal_block}（焦黑）/ {@code sculk}（病斑），
 * 近景真方块看得见；但远景走的是另一套体素调色板（{@link VoxelBaseColors} 6 个地形基色 + 水），
 * 那套按「高度 + 生物群系」取色，压根不看地表是什么方块 —— 所以拉远（沙盒俯视）看不见焦黑/病斑。
 * 本条补的就是这一层：远景取色时先问一句「这一列地表被灾害换过料没有」，换过就用覆盖色。</p>
 *
 * <p><b>纯 Java</b>：不引用任何 {@code net.minecraft} 类型（方块状态在这里折成一个字节的
 * {@link #id}），单测直接喂 id 跑。服务端把真方块状态映射成 id（见
 * {@code SandboxHeightmapSender}），随高度图一起下发给客户端。</p>
 *
 * <p><b>覆盖色怎么选</b>：远景最终会被像素管线量化到 Moss 调色板（8 色，0=近黑、1=暗绿、
 * 2=中绿、3=亮绿、4=米白、5..7 红）。像素管线按<b>颜色方向</b>把顶点色归类到最近的基色、再按
 * 长度比落槽。所以这里不新造基色（那要动 shader uniform 数组长度），而是给覆盖色挑一个
 * <b>方向落在既有基色上、但很暗</b>的颜色，让它量化后落进最暗的槽：</p>
 * <ul>
 *   <li><b>焦黑</b>（{@code coal_block}）：方向贴着海床基色（偏蓝灰），长度压到很低 →
 *       量化到 Moss 槽 0（近黑 {@code #0b1114}），一眼「这片烧过」；</li>
 *   <li><b>病斑</b>（{@code sculk}）：方向贴着森林基色（纯绿），长度压到很低 →
 *       量化到 Moss 槽 1（暗绿 {@code #1c3626}），是「病了、发暗」的色，和焦黑的黑区分得开。</li>
 * </ul>
 * <p>与 217 近景的焦黑（coal_block）/ 病色（sculk）色系协调，不要求逐像素一致。</p>
 */
public final class VoxelSurfaceOverride {
    /** 没有覆盖色：走原调色板（草地/泥土/沙/石/雪/水都走这条）。 */
    public static final int NONE = 0;
    /** 焦黑：地表是 {@code coal_block}（火烧过）。 */
    public static final int COAL = 1;
    /** 病斑：地表是 {@code sculk}（瘟疫染过）。 */
    public static final int BLIGHT = 2;

    /**
     * 焦黑覆盖色（打包 {@code 0xAABBGGRR}）。方向≈海床基色，长度很低 —— 量化后落 Moss 槽 0。
     *
     * <p>取 (8,48,39)：方向 (0.03,0.19,0.15) 贴着海床基色 {@code (141,144,158)} 的方向
     * （dot≈0.89，胜过岩石基色 {@code (96,96,96)} 的 0.88），长度 62.4 只有海床基色长度 256 的
     * 0.24，受光系数远低于 {@link VoxelStyle#SHADE_MIN}，量化时 value=0、落槽 = 海床槽(1) + 0 - 1 = 0
     * （近黑 {@code #0b1114}）。</p>
     *
     * <p><b>为什么不是暖灰</b>：早先取 (45,42,40) 这种中性暖灰，方向会落到<b>岩石</b>基色
     * （中和色对中和色），岩石槽是 3、下限夹到 2，量化成中绿 {@code (53,107,54)}，跟草地明暗
     * 几乎分不出，远景根本看不出烧过。海床基色是唯一「下限为 0」且不走海面分支的基色，
     * 所以焦黑必须贴着它、且压得够暗。注意别把蓝调再抬高：b 一高就会翻到雪基色（槽 4 米白）。</p>
     */
    public static final int COAL_COLOR = pack(8, 48, 39);

    /**
     * 病斑覆盖色（打包 {@code 0xAABBGGRR}）。方向≈森林纯绿，长度很低 —— 量化后落 Moss 槽 1。
     *
     * <p>取 (0,45,0)：方向 (0,1,0) 就是森林基色 {@code (0,106,0)} 的方向，长度 45 只有森林基色
     * 长度 106 的 0.42，受光系数远低于 {@link VoxelStyle#SHADE_MIN}，量化时 value=0、
     * 落槽 = 森林槽(2) + 0 - 1 = 1。</p>
     */
    public static final int BLIGHT_COLOR = pack(0, 45, 0);

    private VoxelSurfaceOverride() {
    }

    /**
     * 纯函数：地表方块覆盖 id → 远景覆盖色（打包 {@code 0xAABBGGRR}）。
     *
     * @return 覆盖色；{@link #NONE}（或任何不认识的 id）返回 {@link #NONE}，表示「无覆盖色，走原调色板」
     */
    public static int color(int id) {
        return switch (id) {
            case COAL -> COAL_COLOR;
            case BLIGHT -> BLIGHT_COLOR;
            default -> NONE;
        };
    }

    /** 这个 id 有没有覆盖色（{@link #color} 返回的不是 {@link #NONE}）。 */
    public static boolean hasOverride(int id) {
        return id == COAL || id == BLIGHT;
    }

    /** 把 RGB 打包成 {@code 0xAABBGGRR}（alpha 满），和 {@code TerrainPalette.pack} 同序。 */
    public static int pack(int r, int g, int b) {
        return 0xFF000000 | (b & 0xFF) << 16 | (g & 0xFF) << 8 | (r & 0xFF);
    }
}
