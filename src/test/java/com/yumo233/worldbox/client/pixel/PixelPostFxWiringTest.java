package com.yumo233.worldbox.client.pixel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.util.List;

import org.junit.jupiter.api.Test;

/** 基础场景合成的接线，以及旧装饰程序、注册和配置已从运行路径移除。 */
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
        assertTrue(terrain.contains("fragColor = vec4(vColor.rgb * skyLight, coverage);"));
        assertTrue(terrain.indexOf("fragColor = vec4(vColor.rgb, 1.0)") < sky,
                "世界注记应在读取天空光之前按原色输出");
        assertTrue(client.contains("lightTexture().turnOnLightLayer()") && client.contains("setShaderTexture(2, oldLight)"));
        assertTrue(client.contains("sceneDepth.copyDepthFrom(main)") && terrain.contains("texelFetch(SceneDepth"));
        assertTrue(post.contains("if (SpritePass == 0)") && post.contains("gl_FragDepth = handoff ? 1.0"));
        assertTrue(!post.contains("skyLight") && !post.contains("best == SeaIndex"));
    }

    @Test
    void decorativeProgramsAndRegistrationsAreAbsent() throws IOException {
        for (String program : List.of("program/sandbox_fx", "program/sandbox_pixel",
                "core/waterfall", "core/waterfall_particles")) {
            for (String extension : List.of(".json", ".fsh", ".vsh")) {
                assertFalse(Files.exists(RES.resolve(program + extension)), program + extension);
            }
        }
        assertFalse(Files.exists(RES.resolve("post/sandbox_post.json")));
        for (String source : List.of("client/postfx/PostFxLayer.java", "client/postfx/PostFxState.java",
                "client/ViewFx.java", "client/WaterfallShaders.java", "client/WaterfallParticleShaders.java",
                "client/render/WaterfallRenderer.java", "client/render/WaterfallParticlesRenderer.java")) {
            assertFalse(Files.exists(SRC.resolve(source)), source);
        }
        for (Path root : List.of(SRC, RES)) {
            try (var files = Files.walk(root)) {
                for (Path path : files.filter(Files::isRegularFile).toList()) {
                    assertAbsent(read(path), path, "new PostChain(", "sandbox_fx", "sandbox_pixel",
                            "drawWaterfall(", "PostFxLayer", "PostFxState", "WaterRipple", "WaterFoam",
                            "WaterParticles", "CloudTex", "SparkParticles", "GLOW_TYPE", "ToneColors");
                }
            }
        }
    }

    @Test
    void removedSettingsHaveNoConfigOrCommandBindings() throws IOException {
        Path config = SRC.resolve("Config.java");
        assertAbsent(read(config), config, "client.pixelPostFx", "client.irisTerritoryGlow",
                "sandbox.viewParallax", "sandbox.waterRipple", "sandbox.waterDepth", "sandbox.waterFoam",
                "sandbox.waterfall", "sandbox.quality", "sandbox.atmos", "sandbox.post",
                "sandbox.waterParticles", "sandbox.dustParticles", "sandbox.sparkParticles", "sandbox.godRays");
        Path commands = SRC.resolve("client/ViewCommands.java");
        assertAbsent(read(commands), commands, "Commands.literal(\"fx\")", "ViewFx.");
        Path renderer = SRC.resolve("client/pixel/SandboxPixelRenderer.java");
        assertAbsent(read(renderer), renderer, "PIXEL_POST_FX", "DebugMode", "Quantize", "syncUniforms");
    }

    @Test
    void overviewOverlaysSkipTerrainDepthInBothPasses() throws IOException {
        String canvas = read(SRC.resolve("client/pixel/SandboxPixelRenderer.java"));
        assertEquals(2, canvas.lines().filter(line -> line.contains("if (!overlay) spriteTarget.copyDepthFrom(target)")).count());
        assertTrue(canvas.contains("spritePass && ViewPhase.overview(") && canvas.contains("RenderSystem.disableDepthTest()"));
        String trees = read(SRC.resolve("client/render/FarSpriteRenderer.java"));
        assertTrue(trees.contains("boolean noDepth = ViewPhase.overview("));
        String people = read(SRC.resolve("client/render/ResidentRenderer.java"));
        String draw = people.substring(people.indexOf("private static void drawBillboards"),
                people.indexOf("private static ResidentSpritePositions.Frame sample"));
        assertTrue(draw.indexOf("disableDepthTest()") >= 0 && draw.indexOf("disableDepthTest()") < draw.indexOf("batch.draw("));
        assertTrue(draw.indexOf("enableDepthTest()") > draw.indexOf("batch.draw("));
        String iris = read(SRC.resolve("client/render/IrisSceneRenderer.java"));
        assertTrue(iris.contains("RenderStateShard.NO_DEPTH_TEST") && iris.contains("RenderStateShard.COLOR_WRITE"));
    }

    @Test
    void canvasKeepsTextureAndDepthBindings() throws IOException {
        String renderer = read(SRC.resolve("client/pixel/SandboxPixelRenderer.java"));
        assertTrue(renderer.contains("copyDepthFrom(target)") && renderer.contains("depthFunc(GL11.GL_LEQUAL)"));
        assertTrue(renderer.contains("setSampler(\"ArtColor\", target.getColorTextureId())"));
        assertTrue(renderer.contains("setSampler(\"ArtDepth\", target.getDepthTextureId())"));
        String shader = read(RES.resolve("core/sandbox_post.fsh"));
        assertTrue(shader.contains("texture(ArtColor, uv)") && shader.contains("texelFetch(ArtColor, cell, 0).a"));
        assertTrue(shader.contains("texture(ArtDepth, uv).r") && shader.contains("fragColor = vec4(art.rgb, 1.0)"));
    }

    private static void assertAbsent(String content, Path path, String... tokens) {
        for (String token : tokens) {
            assertFalse(content.contains(token), () -> path + " 残留 " + token);
        }
    }
}
