package com.yumo233.worldbox.client.pixel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.TerritoryClaim;

/** 领土层进 art RT 的重做：量化豁免、城数/格数降级、后处理叠层顺序。 */
class TerritoryPipelineTest {

    @Test
    void territoryLayerSkipsPaletteQuantize() {
        assertEquals(0.0F, TerritoryArtLayer.QUANTIZE);
    }

    @Test
    void fortyTwoCitiesStillFill() {
        assertFalse(TerritoryClaim.cityBudgetExceeded(42));
        assertFalse(TerritoryClaim.fillBudgetExceeded(50_000));
    }

    @Test
    void moreThanSixtyFourCitiesDegrade() {
        assertFalse(TerritoryClaim.cityBudgetExceeded(64));
        assertTrue(TerritoryClaim.cityBudgetExceeded(65));
    }

    @Test
    void cellBudgetDegradesToOutline() {
        assertEquals(64_000, TerritoryClaim.FILL_MAX_CELLS);
        assertFalse(TerritoryClaim.fillBudgetExceeded(64_000));
        assertTrue(TerritoryClaim.fillBudgetExceeded(64_001));
    }

    @Test
    void postShaderCompositesTerritoryAfterQuantize() throws IOException {
        String fsh = resource("assets/worldbox/shaders/core/sandbox_post.fsh");
        int quantize = fsh.indexOf("mix(color, avg * dithered, q)");
        int territory = fsh.indexOf("texture(TerritoryColor, vUv)");
        assertTrue(quantize > 0, "后处理里找不到量化那一行");
        assertTrue(territory > quantize, "领土层必须在量化之后叠加，否则半透明王国色会被调色板吃掉");
        assertTrue(fsh.contains("territory.rgb + base * (1.0 - territory.a)"),
                "领土层必须按预乘 alpha 叠在量化后的地色上（公式丢了就只剩色相、没有覆盖度）");
    }

    @Test
    void postShaderDeclaresTerritorySampler() throws IOException {
        String json = resource("assets/worldbox/shaders/core/sandbox_post.json");
        assertTrue(json.contains("\"TerritoryColor\""), "sandbox_post.json 缺 TerritoryColor 采样器");
    }

    /**
     * Item 104 / G169 / G172 的着色器前提：{@code art.a < 0.5} 的 discard 发生在叠领土之前。
     * 近景相机周围 115 格内的远景格被接缝掩码整格剔除，art RT 的 alpha 恒 0，这一句会把画在同一张
     * RT 的 TerritoryColor 里的血迹一起丢掉 —— 所以近景血迹必须走主帧缓冲覆盖层
     * （{@code WarArtLayer#onRenderLevelStage}），不能再依赖这条路径。
     */
    @Test
    void postShaderDiscardsEmptyArtBeforeTerritory() throws IOException {
        String fsh = resource("assets/worldbox/shaders/core/sandbox_post.fsh");
        int discard = fsh.indexOf("if (art.a < 0.5)");
        int territory = fsh.indexOf("texture(TerritoryColor, vUv)");
        assertTrue(discard > 0, "后处理里找不到 art.a<0.5 的剔除");
        assertTrue(territory > discard,
                "art.a<0.5 的 discard 必须早于领土层：近景 art RT 在相机周围恒空，"
                        + "晚了就会把血迹连同领土一起丢掉");
    }

    private static String resource(String path) throws IOException {
        try (InputStream in = TerritoryPipelineTest.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("找不到资源：" + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
