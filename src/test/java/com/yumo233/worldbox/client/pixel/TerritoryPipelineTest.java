package com.yumo233.worldbox.client.pixel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.TerritoryClaim;

/** 领土预算、原色合成、采样和可见性。 */
class TerritoryPipelineTest {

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
    void canvasBlendsTerritoryOverUnmodifiedTerrainColor() throws IOException {
        String fsh = resource("assets/worldbox/shaders/core/sandbox_post.fsh");
        int color = fsh.indexOf("vec4 art = texture(ArtColor, uv)");
        int territory = fsh.indexOf("texture(TerritoryColor, uv)");
        assertTrue(color > 0 && territory > color, "地形和领土必须使用同一个画布坐标");
        assertTrue(fsh.contains("territory.rgb + art.rgb * (1.0 - territory.a)"),
                "预乘 alpha 保留王国色的覆盖度，并叠到画布原色");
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
        int territory = fsh.indexOf("texture(TerritoryColor, uv)");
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
