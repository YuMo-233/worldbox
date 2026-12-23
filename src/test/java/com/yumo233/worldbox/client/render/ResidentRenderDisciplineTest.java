package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * 526 返工的防退化判据：居民真身渲染只许做三件事——<b>选模型层 + 给贴图 + 注册</b>。
 *
 * <p>Item 539 调研报告的硬判据：模型长什么样、贴图怎么贴、怎么动，必须全由原版类负责；
 * 模组代码里一旦出现任何 UV 数值、任何手抄的 {@code PoseStack} 变换、任何自写 {@code renderToBuffer}，
 * 就是手搓，会重演「手搓纸片人」那一轮的老问题（UV 手填与原版不符 → 诡异村民）。
 * 所以这里直接读源码做正则核对：宁可让测试红，也不让手搓代码混进渲染链。</p>
 *
 * <p>为什么用读源码而不是跑渲染：单测 classpath 不带 Minecraft（见 {@code build.gradle} 的
 * {@code testImplementation} 段），真贴图 / 真模型起不来；而「有没有手搓」是纯文本事实，
 * 读源码就能钉死。渲染结果由云端 Visual 门禁看图复核。</p>
 */
class ResidentRenderDisciplineTest {

    /** 渲染链里不许出现的几何 / 变换 / UV 痕迹。 */
    private static final List<Pattern> FORBIDDEN = List.of(
            Pattern.compile("texOffs"),                 // UV 起点：UV 数值只能由原版模型层给
            Pattern.compile("addBox"),                  // 手搭盒子：几何只能由原版模型层给
            Pattern.compile("CubeListBuilder"),         // 同上，原版几何构建器
            Pattern.compile("PartPose"),                // 同上，原版部件位姿
            Pattern.compile("renderToBuffer"),          // 自写渲染：必须走原版 LivingEntityRenderer
            Pattern.compile("poseStack\\s*\\.", Pattern.CASE_INSENSITIVE),  // 手抄 PoseStack 变换
            Pattern.compile("\\.setPos\\s*\\("),         // 手改部件位置
            Pattern.compile("\\.xRot\\s*="),            // 手改部件姿态
            Pattern.compile("\\.yRot\\s*="),
            Pattern.compile("\\.zRot\\s*="),
            Pattern.compile("\\.xScale\\s*="),           // 手缩放部件冒充细臂
            Pattern.compile("\\.yScale\\s*="),
            Pattern.compile("\\.zScale\\s*="),
            Pattern.compile("\\.copyFrom\\s*\\("),       // 手抄部件变换
            Pattern.compile("\\.translate\\s*\\("),
            Pattern.compile("\\.rotate\\s*\\(")
    );

    /** 必须出现的东西：选层用原版常量、贴图有来源、注册走原版烘焙。 */
    private static final List<Pattern> REQUIRED = List.of(
            Pattern.compile("bakeLayer"),
            Pattern.compile("ModelLayers\\.PLAYER"),
            Pattern.compile("ModelLayers\\.PLAYER_SLIM"),
            Pattern.compile("getTextureLocation"),
            Pattern.compile("LivingEntityRenderer"),
            Pattern.compile("ResidentSkin"),
            Pattern.compile("ModelLayers\\.PLAYER_OUTER_ARMOR"),
            Pattern.compile("ModelLayers\\.PLAYER_SLIM_OUTER_ARMOR")
    );

    /** 居民真身渲染的全部源码文件（手搓只可能藏在这几个里）。 */
    private static final List<String> RENDER_SOURCES = List.of(
            "src/main/java/com/yumo233/worldbox/client/render/ResidentMobRenderer.java",
            "src/main/java/com/yumo233/worldbox/client/render/ResidentHumanoidModel.java"
    );

    /** 粗臂（Steve）走 PLAYER，细臂（Alex）走 PLAYER_SLIM：体型区分只能靠选层，不许改几何。 */
    @Test
    void bodyTypeComesFromVanillaLayers() throws IOException {
        String src = source(RENDER_SOURCES.get(0));
        assertTrue(src.contains("ModelLayers.PLAYER_SLIM"), "细臂必须走原版 PLAYER_SLIM 层");
        assertTrue(src.contains("ModelLayers.PLAYER"), "粗臂必须走原版 PLAYER 层");
        assertTrue(src.contains("ResidentSkin.skin("), "体型必须按皮肤的 slim 判定，不许写死");
    }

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

    /**
     * 去掉注释后再扫：判据只管「会跑的代码」，注释里解释「这里不许出现 texOffs」不该被误判。
     *
     * <p>（2026-12-23 实踩：新写的渲染器注释里写了 texOffs 三个字，判据当场把自己的注释判成手搓。）</p>
     */
    private static String stripComments(String source) {
        String withoutBlocks = source.replaceAll("(?s)/\\*.*?\\*/", " ");
        return withoutBlocks.replaceAll("(?m)//[^\n]*", " ");
    }

    /** 三件事都在：选层、给贴图、注册。 */
    @Test
    void renderChainKeepsTheThreeAllowedJobs() throws IOException {
        String src = source(RENDER_SOURCES.get(0));
        for (Pattern need : REQUIRED) {
            assertTrue(need.matcher(src).find(),
                    "居民渲染器少了 " + need.pattern() + "：选层 / 给贴图 / 注册三件事不许丢");
        }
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