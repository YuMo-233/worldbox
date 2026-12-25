package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

/**
 * Item 548 返工的防退化判据：生物渲染必须与居民同一套口径 ——
 * <b>原版模型层与原版贴图必须同源配对</b>，模组代码不许出现任何自建 UV / 手搭体块。
 *
 * <p>548 的根因就是配对漂移：生物表里层与贴图来自不同物种（蝗虫挂羊层贴鸡图、
 * 鼠与野猪挂狼层），原版层的 UV 展开落到对方贴图的透明区 → 镂空 / 缺体块。
 * 第二轮（郁酱 2026-12-24 拍板「没模型的统一用 emoji billboard」）把没有原版模型的
 * 蝗虫 / 鼠 / 野猪从原版模型链里摘出来，改走 CreatureBillboardRenderer：
 * 这些物种没有模型层，也就不存在「层与贴图错配导致镂空」这个缺陷类别，
 * 所以账面口径从「必须同源配对」换成「必须走 billboard + 本模组 emoji 贴图」，
 * 并且把 billboard 档单独钉死（贴图存在性 / 尺寸 / 非空帧 / 不许碰模型层）。
 * 有原版模型的羊 / 狼 / 强盗仍然三件事都要做齐（选层 / 给贴图 / 注册），一处不许漏。</p>
 *
 * <p>为什么用读源码而不是跑渲染：单测 classpath 不带 Minecraft（见 build.gradle），
 * 真模型起不来；「配对对不对、billboard 选对没有」是源码文本事实，读源码就能钉死。
 * 渲染结果由云端 Visual 门禁看图复核。</p>
 */
class CreatureRenderDisciplineTest {

    /** 渲染链里不许出现的几何 / 变换 / UV 痕迹（与居民判据同一套口径）。 */
    private static final List<Pattern> FORBIDDEN = List.of(
            Pattern.compile("texOffs"),                 // UV 起点：UV 数值只能由原版模型层给
            Pattern.compile("addBox"),                  // 手搭盒子：几何只能由原版模型层给
            Pattern.compile("CubeListBuilder"),         // 同上，原版几何构建器
            Pattern.compile("PartPose"),                // 同上，原版部件位姿
            Pattern.compile("renderToBuffer"),          // 自写渲染：必须走原版 MobRenderer
            Pattern.compile("poseStack\\s*\\.", Pattern.CASE_INSENSITIVE),  // 手抄 PoseStack 变换
            Pattern.compile("\\.setPos\\s*\\("),          // 手改部件位置
            Pattern.compile("\\.xRot\\s*="),             // 手改部件姿态
            Pattern.compile("\\.yRot\\s*="),
            Pattern.compile("\\.zRot\\s*=")
    );

    /** 3D 档（有原版模型）扫描的渲染链源码（相对仓库根）。 */
    private static final List<String> RENDER_SOURCES = List.of(
            "src/main/java/com/yumo233/worldbox/client/render/CreatureEntityRenderers.java",
            "src/main/java/com/yumo233/worldbox/client/render/CreatureMobRenderer.java",
            "src/main/java/com/yumo233/worldbox/client/render/CreatureQuadrupedModel.java"
    );

    /**
     * 同源配对表：模型层 → 它唯一配套的原版贴图。
     *
     * <p>这些配对全部来自原版自己的写法：原版实体用哪个层，就贴同目录的哪张图
     * （原版实体注册处 getTextureLocation 与模型烘焙处的层是一一对应的）。
     * 生物表里出现表外配对，就是 548 那类「层与贴图跨物种错配」的漂移。</p>
     *
     * <p>只有三个有原版模型的物种在这张表里；三个 billboard 物种的贴图在
     * billboardSpeciesAreRenderedByTheEmojiBillboard 那条判据里单独守。</p>
     */
    private static final Map<String, String> VANILLA_PAIRINGS = Map.of(
            "sheep", "textures/entity/sheep/sheep.png",
            "wolf", "textures/entity/wolf/wolf.png",
            "player", "textures/entity/player/wide/steve.png"
    );

    /** 渲染链必须做齐的事：选原版层、给原版贴图、注册渲染器。 */
    private static final List<Pattern> REQUIRED = List.of(
            Pattern.compile("bakeLayer\\s*\\("),          // 层选择：必须 bake 原版模型层
            Pattern.compile("getTextureLocation\\s*\\("),  // 贴图：必须给实体自己的贴图
            Pattern.compile("registerEntityRenderer\\s*\\("), // 注册
            Pattern.compile("MobRenderer"),              // 必须走原版实体渲染器
            Pattern.compile("ModelLayers\\.SHEEP"),
            Pattern.compile("ModelLayers\\.WOLF"),
            Pattern.compile("ModelLayers\\.PLAYER")
    );

    /** 渲染链源码里不许有任何手搓痕迹。 */
    @Test
    void renderChainHasNoHandRolledGeometry() throws IOException {
        for (String rel : RENDER_SOURCES) {
            String src = stripComments(source(rel));
            for (Pattern bad : FORBIDDEN) {
                assertFalse(bad.matcher(src).find(),
                        rel + " 出现手搓痕迹 " + bad.pattern() + "：几何 / 变换 / UV 只能由原版负责");
            }
        }
    }

    /** 三件事都在：选层、给贴图、注册。 */
    @Test
    void renderChainKeepsTheThreeAllowedJobs() throws IOException {
        // 三件事分散在两个文件里：选层 / 构建模型在 CreatureEntityRenderers，
        // 给贴图（getTextureLocation 返回表里的 texture）在 CreatureMobRenderer。
        StringBuilder all = new StringBuilder();
        for (String rel : RENDER_SOURCES) {
            all.append(source(rel));
        }
        String src = all.toString();
        for (Pattern need : REQUIRED) {
            assertTrue(need.matcher(src).find(),
                    "生物渲染器少了 " + need.pattern() + "：选层 / 给贴图 / 注册三件事不许丢");
        }
    }

    /**
     * 有原版模型的物种：层↔贴图必须同源配对。
     *
     * <p>548 根因钉死处：羊挂羊层羊皮、狼挂狼层狼皮、强盗挂人形链宽臂皮，
     * 谁再写出「羊层贴鸡图」这种跨物种配对，这里当场红。</p>
     */
    @Test
    void modelLayerAndTextureAreAlwaysVanillaPaired() throws IOException {
        String src = source("src/main/java/com/yumo233/worldbox/entity/CreatureProfiles.java");
        Matcher m = Pattern.compile(
                "\\\"([a-z]+)\\\",\\s*\\n\\s*ResourceLocation\\.withDefaultNamespace\\(\\\"(textures/entity/[^\"]+)\\\"\\)"
        ).matcher(src);
        Map<String, String> found = new LinkedHashMap<>();
        while (m.find()) {
            found.put(m.group(1), m.group(2));
        }
        assertEquals(VANILLA_PAIRINGS.size(), found.size(),
                "生物表的原版层↔贴图配对数不对：应恰好 " + VANILLA_PAIRINGS.size() + " 个（每物种一个），实际 " + found);
        for (Map.Entry<String, String> e : found.entrySet()) {
            String expected = VANILLA_PAIRINGS.get(e.getKey());
            assertTrue(expected != null,
                    "生物表出现未知模型层 " + e.getKey() + "：层必须是原版层，贴图必须与层同源配对");
            assertEquals(expected, e.getValue(),
                    "模型层 " + e.getKey() + " 与贴图 " + e.getValue() + " 不是同源配对：层与贴图必须来自同一原版物种");
        }
        assertEquals(VANILLA_PAIRINGS.keySet(), found.keySet(), "有原版模型的物种的层配对集合不完整");
    }

    /** 生物表里出现的每个原版模型层，渲染器都必须有对应的构建分支（漏了就是隐形或错模型）。 */
    @Test
    void rendererCoversEveryLayerTheProfilesUse() throws IOException {
        String profiles = source("src/main/java/com/yumo233/worldbox/entity/CreatureProfiles.java");
        Matcher m = Pattern.compile(
                "\\\"([a-z]+)\\\",\\s*\\n\\s*ResourceLocation\\.withDefaultNamespace"
        ).matcher(profiles);
        Set<String> layers = new LinkedHashSet<>();
        while (m.find()) {
            layers.add(m.group(1));
        }
        assertFalse(layers.isEmpty(), "没从生物表里读到任何原版模型层，判据自身失效");
        String renderer = source(RENDER_SOURCES.get(0));
        for (String layer : layers) {
            assertTrue(renderer.contains("\"" + layer + "\""),
                    "生物表用了层 " + layer + "，渲染器却没有对应构建分支");
        }
    }

    // ---------------------------------------------------------------- billboard 档

    /** billboard 物种的贴图必须是本模组 worldbox 命名空间下的 emoji PNG。 */
    private static final Pattern BILLBOARD_TEXTURE = Pattern.compile(
            "ResourceLocation\\.fromNamespaceAndPath\\(\\\"worldbox\\\", \\\"(textures/entity/creature/[a-z]+\\.png)\\\"\\)"
    );

    /** 生物表里一个物种恰好一行 new CreatureProfiles(。 */
    private static final Pattern PROFILE_ROWS =
            Pattern.compile("new CreatureProfiles\\(", Pattern.CASE_INSENSITIVE);

    /** 判定 emoji 贴图是不是「能用」的最小尺寸：够大才看得清，太小等于白贴。 */
    private static final int BILLBOARD_PNG_MIN_SIZE = 32;

    /** billboard 贴图最小的不透明像素占比：全透明的图等于空帧，判它。 */
    private static final double BILLBOARD_PNG_MIN_OPAQUE_RATIO = 0.03;

    /** billboard 渲染器里不许出现的东西：它没有模型，也不该碰原版模型的任何一环。 */
    private static final List<Pattern> BILLBOARD_FORBIDDEN = List.of(
            Pattern.compile("ModelLayers"),              // 没有模型层
            Pattern.compile("bakeLayer"),                // 同上，不 bake 任何层
            Pattern.compile("ModelPart"),                // 不自建部件
            Pattern.compile("addBox"),                   // 不自建体块
            Pattern.compile("texOffs"),                  // 不自写 UV
            Pattern.compile("CubeListBuilder"),          // 不用原版几何构建器
            Pattern.compile("PartPose"),                 // 不用部件位姿
            Pattern.compile("EntityModel"),              // 不建原版模型
            Pattern.compile("renderToBuffer")            // 不走 renderToBuffer
    );

    /**
     * billboard 档的三件硬事实：
     * <ol>
     *   <li>有原版模型的物种恰好三个、billboard 物种恰好三个，合起来正好六个，不许少物种；</li>
     *   <li>billboard 物种必须挂在 CreatureBillboardRenderer 上（注册处按
     *       profile.billboard() 分流），且渲染器源码必须有 cameraOrientation()
     *       （平面一直朝向玩家），并不许碰任何模型层 / 自建几何；</li>
     *   <li>三张 emoji 贴图真实存在、是正方形、尺寸够大、alpha 里确有非透明像素。</li>
     * </ol>
     */
    @Test
    void billboardSpeciesAreRenderedByTheEmojiBillboard() throws IOException {
        String profiles = source("src/main/java/com/yumo233/worldbox/entity/CreatureProfiles.java");
        String renderer = source("src/main/java/com/yumo233/worldbox/client/render/CreatureEntityRenderers.java");
        String billboard = source("src/main/java/com/yumo233/worldbox/client/render/CreatureBillboardRenderer.java");

        // 物种总数：每个物种恰好一行构造，3D 三个 + billboard 三个 = 6，少一个都算改松。
        int total = 0;
        Matcher rows = PROFILE_ROWS.matcher(profiles);
        while (rows.find()) {
            total++;
        }
        assertEquals(6, total, "生物表的物种数不对：3D 三个 + billboard 三个 = 6，实际 " + total);

        // billboard 贴图必须落在 worldbox 命名空间的 creature 目录，且三个物种各一张。
        Map<String, String> billboardTextures = new LinkedHashMap<>();
        Matcher m = BILLBOARD_TEXTURE.matcher(profiles);
        while (m.find()) {
            billboardTextures.put(m.group(1), m.group(1));
        }
        assertEquals(3, billboardTextures.size(),
                "billboard 物种必须恰好三个（蝗虫 / 鼠 / 野猪），实际 " + billboardTextures);

        // 渲染器注册处必须有按 billboard 分流的分支，分流用的渲染器就是 billboard 渲染器。
        assertTrue(renderer.contains("profile.billboard()"),
                "注册处必须按 profile.billboard() 分流，否则 billboard 物种会掉回 3D 模型链");
        assertTrue(renderer.contains("CreatureBillboardRenderer"),
                "注册处没有指向 CreatureBillboardRenderer，billboard 物种会掉回 3D 模型链");

        // billboard 渲染器：必须按相机朝向转（永远朝玩家），不许碰任何模型 / 几何。
        String billboardCode = stripComments(billboard);
        assertTrue(billboardCode.contains("cameraOrientation"),
                "billboard 渲染器必须按相机朝向旋转（cameraOrientation），否则 sprite 不会永远朝玩家");
        // Item 548 压黑修复：billboard 改走自建的无光照 RenderType（RenderType.create 造，
        // 由 billboard 渲染器自己缓存）。口径不变——仍然是「贴图渲染类型、不碰模型层」。
        assertTrue(billboardCode.contains("RenderType.create") || billboardCode.contains("RenderType.entityCutoutNoCull"),
                "billboard 渲染器必须走贴图渲染类型（自建 RenderType.create 或 entityCutoutNoCull）");
        assertTrue(billboardCode.contains("getTextureLocation"),
                "billboard 渲染器必须回表里的 emoji 贴图");
        for (Pattern bad : BILLBOARD_FORBIDDEN) {
            assertFalse(bad.matcher(billboardCode).find(),
                    "billboard 渲染器出现 " + bad.pattern() + "：billboard 档不许碰模型层与自建几何");
        }

        // 三张 emoji 贴图：文件真实存在、是正方形、尺寸够大、alpha 里确有非透明像素。
        for (String rel : billboardTextures.keySet()) {
            String resourcePath = "src/main/resources/assets/worldbox/" + rel;
            assertTrue(Files.isRegularFile(repoRoot().resolve(resourcePath)),
                    "billboard 贴图不存在：" + resourcePath);
            BufferedImage image = ImageIO.read(repoRoot().resolve(resourcePath).toFile());
            assertTrue(image != null, "billboard 贴图读不出来（不是合法 PNG）：" + rel);
            int size = image.getWidth();
            assertEquals(size, image.getHeight(), "billboard 贴图必须是正方形 sprite：" + rel);
            assertTrue(size >= BILLBOARD_PNG_MIN_SIZE,
                    rel + " 尺寸 " + size + " 小于 " + BILLBOARD_PNG_MIN_SIZE + "：太小，画面里看不清 emoji");
            int opaque = 0;
            int magenta = 0;
            int totalPixels = size * size;
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    int argb = image.getRGB(x, y);
                    if (((argb >> 24) & 0xFF) >= 128) {
                        opaque++;
                        if (((argb >> 16) & 0xFF) > 200 && ((argb >> 8) & 0xFF) < 80 && (argb & 0xFF) > 200) {
                            magenta++;
                        }
                    }
                }
            }
            assertEquals(0, magenta, rel + " 里有 " + magenta + " 个紫黑棋盘像素：源图本身就是坏的");
            // 贴图必须真的随 jar 打包：按 /assets/worldbox/... 从测试类加载器取一次。
            // 取不到 = 资源没进 jar 或路径指错，MC 运行时就会把实体渲染成紫黑棋盘。
            try (java.io.InputStream in = CreatureRenderDisciplineTest.class
                    .getResourceAsStream("/assets/worldbox/" + rel)) {
                assertNotNull(in, "贴图没进测试类加载器路径（没随 jar 打包或路径指错）：" + rel);
                byte[] head = in.readNBytes(8);
                assertEquals(8, head.length, rel + " 太小，不是一张 PNG");
                assertEquals((byte) 0x89, head[0], rel + " 不是 PNG（魔数不对）");
                assertEquals((byte) 0x50, head[1], rel + " 不是 PNG（魔数不对）");
            }
            double ratio = (double) opaque / (double) totalPixels;
            assertTrue(ratio >= BILLBOARD_PNG_MIN_OPAQUE_RATIO,
                    rel + " 非透明像素占比只有 " + String.format("%.3f", ratio) + "：几乎是空帧，判据失效");
        }
    }

    /** 去掉注释后再扫：判据只管「会跑的代码」（口径与居民判据一致）。 */
    private static String stripComments(String source) {
        String withoutBlocks = source.replaceAll("(?s)/\\*.*?\\*/", " ");
        return withoutBlocks.replaceAll("(?m)//[^\\n]*", " ");
    }

    /** 从测试运行目录向上找仓库根，再拼相对路径（gradle 测试的 CWD 是项目目录）。 */
    private static String source(String relative) throws IOException {
        return Files.readString(repoRoot().resolve(relative), StandardCharsets.UTF_8);
    }

    private static Path repoRoot() {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (int up = 0; up < 6 && dir != null; up++) {
            if (Files.isRegularFile(dir.resolve("build.gradle"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException(
                "从 " + System.getProperty("user.dir") + " 向上 6 层找不到仓库根（build.gradle）");
    }
}
