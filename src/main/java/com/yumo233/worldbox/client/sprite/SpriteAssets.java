package com.yumo233.worldbox.client.sprite;

/**
 * 精灵贴图的资产清单（工单 §2）：文件名、像素尺寸、默认世界宽度。
 *
 * <p>纯数据、不引用 {@code net.minecraft}，JUnit 用它读资源验证 G52/G57；渲染器用它拼
 * {@code ResourceLocation}。</p>
 *
 * <p>采样参数固定 {@link #BLUR} = false、{@link #MIPMAP} = false（原版
 * {@code RenderType.TEXT_INTENSITY} 同款），由每种贴图旁边的 {@code .png.mcmeta} 落实；
 * 两张表任何一张被改成都必须同步改 {@code SpriteAssetTest}。</p>
 */
public enum SpriteAssets {
    /** 城堡图标：32×32 像素，世界里默认 20 格宽（ADR 0010 §4）。 */
    CASTLE("castle", 32, 20.0f),
    /** 房子图标：16×16 像素，城里画单个图标时 10 格宽。 */
    HOUSE("house", 16, 10.0f),
    /** 树图标：16×16 像素，世界里 4~6 格（由 {@link SpriteMath#treeBlocks} 定）。 */
    TREE("tree", 16, 4.0f),
    /**
     * Item 527 续：道路条带图标（16×16），远视图沙盘按路段层级分材质画，
     * 与 3D 道路同一份账本坐标，条带宽默认 2 格。
     */
    ROAD_MAIN("road_main", 16, 2.0f),
    ROAD_STREET("road_street", 16, 2.0f),
    ROAD_RING("road_ring", 16, 2.0f),
    ROAD_ALLEY("road_alley", 16, 2.0f);

    /** 贴图不许模糊放大。 */
    public static final boolean BLUR = false;
    /** 贴图不生成 mipmap。 */
    public static final boolean MIPMAP = false;

    private final String file;
    private final int pixelSize;
    private final float iconBlocks;

    SpriteAssets(String file, int pixelSize, float iconBlocks) {
        this.file = file;
        this.pixelSize = pixelSize;
        this.iconBlocks = iconBlocks;
    }

    /** 不带目录的文件名（castle / house / tree）。 */
    public String file() {
        return file;
    }

    /** classpath 内的完整路径。 */
    public String resourcePath() {
        return "assets/worldbox/textures/sprites/" + file + ".png";
    }

    /** 贴图边长（像素）：32 / 16 / 16。 */
    public int pixelSize() {
        return pixelSize;
    }

    /** 作为城图标时的世界宽度（格）；城图标这一档已废弃，现在只当房子的下限基数用。 */
    public float iconBlocks() {
        return iconBlocks;
    }
}
