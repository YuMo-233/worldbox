package com.yumo233.worldbox.client.sprite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

/**
 * G64 精灵永远摆正（ADR 0014）：代码层面不许存在任何「朝向」来源。
 *
 * <p>三条断言：</p>
 * <ul>
 *   <li>落点记录 {@link SpriteMath.HousePlacement} 只有「偏移 + 边长」三个分量，没有 turn / rotate / facing
 *       之类的朝向字段；</li>
 *   <li>{@code sprite.vsh} 不再声明也不再使用相机朝向 uniform（{@code YawCos} / {@code YawSin}），
 *       图内坐标直接当世界 XZ 偏移用；</li>
 *   <li>{@code sprite.vsh} 的 Z 轴映射是「图内上 = -Z」（北），不是任何相机相关方向。</li>
 * </ul>
 *
 * <p>截图那一半（所有精灵四边形边平行屏幕横竖轴）由 `sprites-upright-1.png` 人工复核。</p>
 */
class SpriteUprightTest {

    private static String resource(String path) throws IOException {
        try (InputStream in = SpriteUprightTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "缺资源：" + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void housePlacementHasNoOrientationField() {
        var components = SpriteMath.HousePlacement.class.getRecordComponents();
        assertEquals(3, components.length,
                "HousePlacement 只该有 dx / dz / blocks，多了就是又引入了朝向：" + Arrays.toString(components));
        List<String> names = Arrays.stream(components).map(c -> c.getName().toLowerCase(Locale.ROOT)).toList();
        assertEquals(List.of("dx", "dz", "blocks"), names);
        for (String name : names) {
            assertFalse(name.contains("turn") || name.contains("rot") || name.contains("facing"),
                    "不许有朝向字段：" + name);
        }
    }

    @Test
    void spriteShaderDoesNotTakeCameraOrientation() throws IOException {
        String vsh = resource("assets/worldbox/shaders/core/sprite.vsh");
        String json = resource("assets/worldbox/shaders/core/sprite.json").replaceAll("\\s+", "");
        for (String forbidden : List.of("YawCos", "YawSin")) {
            assertFalse(vsh.contains(forbidden), "sprite.vsh 不许再吃相机朝向 uniform：" + forbidden);
            assertFalse(json.contains(forbidden), "sprite.json 不许再声明相机朝向 uniform：" + forbidden);
        }
    }

    @Test
    void spriteShaderMapsImageAxesOntoWorldAxes() throws IOException {
        String vsh = resource("assets/worldbox/shaders/core/sprite.vsh").replaceAll("\\s+", "");
        // 图内「右」→ 世界 +X；图内「上」→ 世界 -Z（北）。改方向就得连这里一起改。
        assertTrue(vsh.contains("vec3world=vec3(Anchor.x+local.x,Anchor.y,Anchor.z-local.y);"),
                "sprite.vsh 的世界映射不再是「右=+X、上=-Z」：" + vsh);
    }
}