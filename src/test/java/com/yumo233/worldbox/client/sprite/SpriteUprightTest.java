package com.yumo233.worldbox.client.sprite;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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
 * G64 / G65 精灵永远摆正（ADR 0014，2026-12-06 修订）：朝向只由相机 yaw 决定。
 *
 * <p>断言分三组：</p>
 * <ul>
 *   <li>落点记录 {@link SpriteMath.HousePlacement} 只有「偏移 + 边长」三个分量，没有 turn / rotate / facing
 *       之类的朝向字段；</li>
 *   <li>{@link SpriteMath#uprightBasis(float, float[])} 在 yaw 0 / 90 / 180 / 270 下给出准确的屏幕
 *       up / right 世界向量，任意 yaw 下两者是单位向量且正交，yaw = 180 与旧世界轴映射逐字段相等；</li>
 *   <li>{@code sprite.vsh} / {@code sprite.json} 通过 {@code YawCS = (cos yaw, sin yaw)} 拿朝向，
 *       默认值 {@code [-1, 0]}（yaw = 180°，保持旧默认行为）。</li>
 * </ul>
 *
 * <p>截图那一半（任意 yaw 下房子烟囱在上、草地在下）由 G65 的四张 yaw 截图按像素量复核。</p>
 */
class SpriteUprightTest {

    private static String resource(String path) throws IOException {
        try (InputStream in = SpriteUprightTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "缺资源：" + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static float[] basis(float yawDegrees) {
        float[] out = new float[4];
        SpriteMath.uprightBasis(yawDegrees, out);
        return out;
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

    // ------------------------------------------------------------ 四个正方向（期望值照 MC yaw 约定写死）

    /** yaw = 0°（朝 +Z 南）：屏幕右 = 世界 -X，屏幕上 = 世界 +Z。 */
    @Test
    void uprightBasisAtYaw0() {
        assertArrayEquals(new float[] {-1.0f, 0.0f, 0.0f, 1.0f}, basis(0.0f),
                "yaw=0 时 right=(-1,0)、up=(0,+1)");
    }

    /** yaw = 90°（朝 -X 西）：屏幕右 = 世界 -Z，屏幕上 = 世界 -X。 */
    @Test
    void uprightBasisAtYaw90() {
        assertArrayEquals(new float[] {0.0f, -1.0f, -1.0f, 0.0f}, basis(90.0f),
                "yaw=90 时 right=(0,-1)、up=(-1,0)");
    }

    /** yaw = 180°（朝 -Z 北）：屏幕右 = 世界 +X，屏幕上 = 世界 -Z —— 与旧世界轴映射完全相同。 */
    @Test
    void uprightBasisAtYaw180() {
        assertArrayEquals(new float[] {1.0f, 0.0f, 0.0f, -1.0f}, basis(180.0f),
                "yaw=180 时 right=(+1,0)、up=(0,-1)");
    }

    /** yaw = 270°（朝 +X 东）：屏幕右 = 世界 +Z，屏幕上 = 世界 +X。 */
    @Test
    void uprightBasisAtYaw270() {
        assertArrayEquals(new float[] {0.0f, 1.0f, 1.0f, 0.0f}, basis(270.0f),
                "yaw=270 时 right=(0,+1)、up=(+1,0)");
    }

    /** 任意 yaw：right / up 都是单位向量且互相垂直（不变量，防止符号抄错一边）。 */
    @Test
    void uprightBasisIsUnitAndOrthogonalAtArbitraryYaw() {
        for (float yaw = -720.0f; yaw <= 720.0f; yaw += 7.3f) {
            float[] b = basis(yaw);
            float rightLen = (float) Math.hypot(b[0], b[1]);
            float upLen = (float) Math.hypot(b[2], b[3]);
            float dot = b[0] * b[2] + b[1] * b[3];
            assertEquals(1.0f, rightLen, 1.0E-5f, "right 不是单位向量，yaw=" + yaw);
            assertEquals(1.0f, upLen, 1.0E-5f, "up 不是单位向量，yaw=" + yaw);
            assertEquals(0.0f, dot, 1.0E-5f, "right 与 up 不垂直，yaw=" + yaw);
        }
    }

    /** 非 90° 整倍时连续旋转，不做 snapping（45° 就该是 45°）。 */
    @Test
    void uprightBasisRotatesContinuouslyBetweenCardinals() {
        float c = (float) Math.cos(Math.toRadians(45.0));
        float s = (float) Math.sin(Math.toRadians(45.0));
        assertArrayEquals(new float[] {-c, -s, -s, c}, basis(45.0f), 1.0E-6f,
                "yaw=45 应给出连续的三角函数值，而不是吸附到 0/90");
    }

    /** yaw = 180° 的 basis 必须与旧的世界轴映射逐字段相等（默认 uniform 靠它保持旧行为）。 */
    @Test
    void uprightBasisAt180MatchesLegacyWorldAxisMapping() {
        // 旧映射：图内右 = +X（world.x += local.x），图内上 = -Z（world.z -= local.y）
        float[] legacy = {1.0f, 0.0f, 0.0f, -1.0f};
        assertArrayEquals(legacy, basis(180.0f), 0.0f,
                "yaw=180 的 basis 与旧世界轴映射不再逐字段相等");
    }

    // ------------------------------------------------------------ 着色器接口

    @Test
    void spriteShaderTakesYawCosSinUniform() throws IOException {
        String vsh = resource("assets/worldbox/shaders/core/sprite.vsh").replaceAll("\\s+", "");
        String json = resource("assets/worldbox/shaders/core/sprite.json").replaceAll("\\s+", "");
        String dotJson = resource("assets/worldbox/shaders/core/sprite_dot.json").replaceAll("\\s+", "");
        assertTrue(vsh.contains("uniformvec2YawCS;"), "sprite.vsh 没有声明 vec2 YawCS：" + vsh);
        assertTrue(json.contains("\"name\":\"YawCS\""), "sprite.json 没有声明 YawCS");
        assertTrue(dotJson.contains("\"name\":\"YawCS\""), "sprite_dot.json 没有声明 YawCS");
        // 默认 [-1, 0] = yaw 180°，别让别的调用方突然看到另一套朝向
        assertTrue(json.contains("\"values\":[-1.0,0.0]"), "sprite.json 的 YawCS 默认值不是 [-1, 0]");
        assertTrue(dotJson.contains("\"values\":[-1.0,0.0]"), "sprite_dot.json 的 YawCS 默认值不是 [-1, 0]");
    }

    @Test
    void spriteShaderMapsImageAxesByYaw() throws IOException {
        String vsh = resource("assets/worldbox/shaders/core/sprite.vsh").replaceAll("\\s+", "");
        // 右 = (-cos yaw, -sin yaw)；上 = (-sin yaw, cos yaw)。改方向就得连这里一起改。
        assertTrue(vsh.contains("vec2right=vec2(-YawCS.x,-YawCS.y);"), "sprite.vsh 的 right 不是 -YawCS：" + vsh);
        assertTrue(vsh.contains("vec2up=vec2(-YawCS.y,YawCS.x);"), "sprite.vsh 的 up 不是 (-sin, cos)");
        assertTrue(vsh.contains("world=vec3(Anchor.x+local.x*right.x+local.y*up.x,")
                        && vsh.contains("Anchor.z+local.x*right.y+local.y*up.y);"),
                "sprite.vsh 的世界映射没有用 right/up 两个方向：" + vsh);
        // 旧的世界轴钉死写法必须消失
        assertFalse(vsh.contains("vec3world=vec3(Anchor.x+local.x,Anchor.y,Anchor.z-local.y);"),
                "sprite.vsh 仍在用世界轴钉死的旧映射");
    }
}
