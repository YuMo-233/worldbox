package com.yumo233.worldbox.client.pixel;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Item 446 渲染拆分单：像素化后处理开关（client.pixelPostFx）的接线钉死。
 *
 * <p>纯文件/源码钉死（不加载 Minecraft / NeoForge），钉四件事：</p>
 * <ol>
 *   <li>后期链 sandbox_post.json：blit → sandbox_fx → sandbox_pixel 三遍，像素 pass 是最后一遍
 *       （sandbox_fx 出到 swap2 中间缓冲，sandbox_pixel 从 swap2 读、写回 minecraft:main）；</li>
 *   <li>后期程序 sandbox_pixel：json / vsh / fsh 三件齐，Pixelate / PixelScale 在 json 里声明；</li>
 *   <li>PostFxLayer：按「开关开 且 光影在用」每帧喂 Pixelate / PixelScale uniform；</li>
 *   <li>SandboxPixelRenderer.disabled() 跟着开关走；Config.java 定义 client.pixelPostFx 且默认开。</li>
 * </ol>
 */
class PixelPostFxWiringTest {

    private static final Path RES = Path.of("src/main/resources/assets/worldbox/shaders");
    private static final Path SRC = Path.of("src/main/java/com/yumo233/worldbox");

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    @Test
    void farReadbackIsThrottledButEveryRenderedFrameCounts() throws IOException {
        String renderer = read(SRC.resolve("client/pixel/SandboxPixelRenderer.java"));
        int frame = renderer.indexOf("pixelFarFrames++");
        int gate = renderer.indexOf("now - lastPixelFarLogMillis < 5000L", frame);
        int skipped = renderer.indexOf("return;", gate);
        int sample = renderer.indexOf("countBrightScreen(minecraft)");
        assertTrue(frame > 0 && frame < gate && gate < skipped && skipped < sample);
        assertTrue(sample == renderer.lastIndexOf("countBrightScreen(minecraft)"));
    }

    @Test
    void terrainLightAndDepthBelongToTheTerrainPass() throws IOException {
        String terrain = read(RES.resolve("core/far_voxel.fsh"));
        String post = read(RES.resolve("core/sandbox_post.fsh"));
        String client = read(SRC.resolve("client/FarTerrainClient.java"));
        int sky = terrain.indexOf("texelFetch(Sampler2, ivec2(0, 15), 0)");
        assertTrue(terrain.indexOf("if (vAnnotation > 0.5)") >= 0 && sky > terrain.indexOf("if (vAnnotation > 0.5)"));
        assertTrue(terrain.contains("vColor.rgb * skyLight") && terrain.contains("color * skyLight"));
        assertTrue(client.contains("lightTexture().turnOnLightLayer()") && client.contains("setShaderTexture(2, oldLight)"));
        assertTrue(client.contains("sceneDepth.copyDepthFrom(main)") && terrain.contains("texelFetch(SceneDepth"));
        assertTrue(post.contains("if (SpritePass == 0)") && post.contains("gl_FragDepth = handoff ? 1.0"));
        assertTrue(!post.contains("skyLight") && !post.contains("best == SeaIndex"));
    }

    @Test
    void postChainEndsWithPixelPass() throws IOException {
        String json = read(RES.resolve("post/sandbox_post.json"));
        assertTrue(json.contains("\"swap2\""), "post chain 缺 swap2 中间缓冲");
        int fx = json.indexOf("worldbox:sandbox_fx");
        int pixel = json.indexOf("worldbox:sandbox_pixel");
        assertTrue(fx >= 0 && pixel > fx, "像素 pass 必须排在 sandbox_fx 之后（链的最后一步）");
        String tail = json.substring(pixel);
        assertTrue(tail.contains("\"intarget\": \"swap2\""), "像素 pass 的输入必须是 swap2");
        assertTrue(tail.contains("\"outtarget\": \"minecraft:main\""), "像素 pass 必须写回 minecraft:main");
    }

    @Test
    void pixelProgramFilesAndUniforms() throws IOException {
        String json = read(RES.resolve("program/sandbox_pixel.json"));
        assertTrue(json.contains("\"name\": \"Pixelate\""), "sandbox_pixel.json 缺 Pixelate uniform 声明");
        assertTrue(json.contains("\"name\": \"PixelScale\""), "sandbox_pixel.json 缺 PixelScale uniform 声明");
        assertTrue(json.contains("\"name\": \"DiffuseSampler\""), "sandbox_pixel.json 缺 DiffuseSampler 采样器");
        String fsh = read(RES.resolve("program/sandbox_pixel.fsh"));
        assertTrue(fsh.contains("uniform float Pixelate"));
        assertTrue(fsh.contains("uniform float PixelScale"));
        assertTrue(Files.isRegularFile(RES.resolve("program/sandbox_pixel.vsh")), "缺 sandbox_pixel.vsh");
    }

    @Test
    void postFxLayerFeedsPixelUniformsGatedByConfigAndIris() throws IOException {
        String src = read(SRC.resolve("client/postfx/PostFxLayer.java"));
        assertTrue(src.contains("Config.PIXEL_POST_FX.get() && IrisCompat.active()"),
                "像素后处理必须由「开关开 且 光影在用」决定 Pixelate");
        assertTrue(src.contains("chain.setUniform(\"Pixelate\""), "PostFxLayer 必须每帧喂 Pixelate");
        assertTrue(src.contains("chain.setUniform(\"PixelScale\""), "PostFxLayer 必须每帧喂 PixelScale");
    }

    @Test
    void pixelRendererDisabledFollowsConfig() throws IOException {
        String src = read(SRC.resolve("client/pixel/SandboxPixelRenderer.java"));
        assertTrue(src.contains("!Config.PIXEL_POST_FX.get()"),
                "disabled() 必须跟着 client.pixelPostFx 开关走（关 = 退回直画路径）");
    }

    @Test
    void configDefinesPixelPostFxDefaultOn() throws IOException {
        String src = read(SRC.resolve("Config.java"));
        assertTrue(src.contains(".define(\"client.pixelPostFx\", true)"),
                "Config 必须定义 client.pixelPostFx 且默认开");
    }
}
