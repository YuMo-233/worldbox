package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Item 548 返工的防退化判据：生物渲染必须与居民同一套口径 ——
 * <b>原版模型层与原版贴图必须同源配对</b>，模组代码不许出现任何自建 UV / 手搭体块。
 *
 * <p>548 的根因就是配对漂移：生物表里层与贴图来自不同物种（蝗虫挂羊层贴鸡图、
 * 鼠与野猪挂狼层），原版层的 UV 展开落到对方贴图的透明区 → 镂空 / 缺体块。
 * 修复后每个物种的层与贴图都是原版同一套，本测试把「同源配对」钉成文本判据：
 * 层↔贴图配对一旦漂移（或渲染器漏了某个层的构建分支），这里先红，不进云端看图。</p>
 *
 * <p>为什么用读源码而不是跑渲染：单测 classpath 不带 Minecraft（见 {@code build.gradle}），
 * 真模型起不来；「配对对不对」是源码文本事实，读源码就能钉死。渲染结果由云端 Visual 门禁看图复核。</p>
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
            Pattern.compile("\\.setPos\\s*\\("),         // 手改部件位置
            Pattern.compile("\\.xRot\\s*="),            // 手改部件姿态
            Pattern.compile("\\.yRot\\s*="),
            Pattern.compile("\\.zRot\\s*=")
    );

    /** 扫描的渲染链源码（相对仓库根）。 */
    private static final List<String> RENDER_SOURCES = List.of(
            "src/main/java/com/yumo233/worldbox/client/render/CreatureEntityRenderers.java",
            "src/main/java/com/yumo233/worldbox/client/render/CreatureMobRenderer.java",
            "src/main/java/com/yumo233/worldbox/client/render/CreatureQuadrupedModel.java",
            "src/main/java/com/yumo233/worldbox/client/render/CreatureChickenModel.java",
            "src/main/java/com/yumo233/worldbox/client/render/CreatureRabbitModel.java"
    );

    /**
     * 同源配对表：模型层 → 它唯一配套的原版贴图。
     *
     * <p>这些配对全部来自原版自己的写法：原版实体用哪个层，就贴同目录的哪张图
     * （原版实体注册处 {@code getTextureLocation} 与模型烘焙处的层是一一对应的）。
     * 生物表里出现表外配对，就是 548 那类「层与贴图跨物种错配」的漂移。</p>
     */
    private static final Map<String, String> VANILLA_PAIRINGS = Map.of(
            "sheep", "textures/entity/sheep/sheep.png",
            "wolf", "textures/entity/wolf/wolf.png",
            "player", "textures/entity/player/wide/steve.png",
            "chicken", "textures/entity/chicken/chicken.png",
            "rabbit", "textures/entity/rabbit/rabbit.png",
            "pig", "textures/entity/pig/pig.png"
    );

    /** 渲染链必须做齐的事：选原版层、给原版贴图、注册渲染器。 */
    private static final List<Pattern> REQUIRED = List.of(
            Pattern.compile("bakeLayer\\s*\\("),        // 层选择：必须 bake 原版模型层
            Pattern.compile("getTextureLocation\\s*\\("), // 贴图：必须给实体自己的贴图
            Pattern.compile("registerEntityRenderer\\s*\\("), // 注册
            Pattern.compile("MobRenderer"),             // 必须走原版实体渲染器
            Pattern.compile("ModelLayers\\.SHEEP"),
            Pattern.compile("ModelLayers\\.WOLF"),
            Pattern.compile("ModelLayers\\.PLAYER"),
            Pattern.compile("ModelLayers\\.CHICKEN"),
            Pattern.compile("ModelLayers\\.RABBIT"),
            Pattern.compile("ModelLayers\\.PIG")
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
     * 生物表的层↔贴图必须同源配对：每个配对都在原版配对表里，且六个原版层全都在用。
     *
     * <p>548 根因钉死处：蝗虫层必须是 chicken、鼠必须是 rabbit、野猪必须是 pig，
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
                "生物表配对数不对：应恰好 " + VANILLA_PAIRINGS.size() + " 个（每物种一个），实际 " + found);
        for (Map.Entry<String, String> e : found.entrySet()) {
            String expected = VANILLA_PAIRINGS.get(e.getKey());
            assertTrue(expected != null,
                    "生物表出现未知模型层 " + e.getKey() + "：层必须是原版层，贴图必须与层同源配对");
            assertEquals(expected, e.getValue(),
                    "模型层 " + e.getKey() + " 与贴图 " + e.getValue() + " 不是同源配对：层与贴图必须来自同一原版物种");
        }
        assertEquals(VANILLA_PAIRINGS.keySet(), found.keySet(), "六个物种的层配对集合不完整");
    }

    /** 生物表里出现的每个模型层，渲染器都必须有对应的构建分支（漏了就是隐形或错模型）。 */
    @Test
    void rendererCoversEveryLayerTheProfilesUse() throws IOException {
        String profiles = source("src/main/java/com/yumo233/worldbox/entity/CreatureProfiles.java");
        Matcher m = Pattern.compile(
                "\\\"([a-z]+)\\\",\\s*\\n\\s*ResourceLocation\\.withDefaultNamespace"
        ).matcher(profiles);
        Set<String> layers = new java.util.LinkedHashSet<>();
        while (m.find()) {
            layers.add(m.group(1));
        }
        assertFalse(layers.isEmpty(), "没从生物表里读到任何模型层，判据自身失效");
        String renderer = source(RENDER_SOURCES.get(0));
        for (String layer : layers) {
            assertTrue(renderer.contains("\"" + layer + "\""),
                    "生物表用了层 " + layer + "，渲染器却没有对应构建分支");
        }
    }

    /** 去掉注释后再扫：判据只管「会跑的代码」（口径与居民判据一致）。 */
    private static String stripComments(String source) {
        String withoutBlocks = source.replaceAll("(?s)/\\*.*?\\*/", " ");
        return withoutBlocks.replaceAll("(?m)//[^\\n]*", " ");
    }

    /** 从测试运行目录向上找仓库根，再拼相对路径（gradle 测试的 CWD 是项目目录）。 */
    private static String source(String relative) throws IOException {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (int up = 0; up < 6 && dir != null; up++) {
            Path candidate = dir.resolve(relative);
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate, StandardCharsets.UTF_8);
            }
            dir = dir.getParent();
        }
        throw new IOException("找不到源码文件 " + relative + "（从 " + System.getProperty("user.dir") + " 向上找 6 层）");
    }
}
