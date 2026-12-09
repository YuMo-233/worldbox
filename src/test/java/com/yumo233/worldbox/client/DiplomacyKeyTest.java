package com.yumo233.worldbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * 外交面板默认键位（G349）。
 *
 * <p>默认键必须是 B，不能再是 L：L 那一格被原版进度界面（{@code key.key.advancements}）占着，
 * 撞上了开出来的会是成就界面，外交面板根本不会开。</p>
 *
 * <p>单测源集看不到 lwjgl（{@code testCompileClasspath} 里没有 {@code org.lwjgl}，也没有
 * {@code net.minecraft}），所以这里用 GLFW 的键码数值钉住：
 * {@code GLFW_KEY_B = 66}、{@code GLFW_KEY_L = 76}。</p>
 */
class DiplomacyKeyTest {

    /** {@code org.lwjgl.glfw.GLFW.GLFW_KEY_B} 的键码。 */
    private static final int KEY_B = 66;
    /** {@code org.lwjgl.glfw.GLFW.GLFW_KEY_L} 的键码。 */
    private static final int KEY_L = 76;

    @Test
    void defaultKeyIsB() {
        assertEquals(KEY_B, DiplomacyKeys.DEFAULT_KEY, "默认键必须是 GLFW_KEY_B");
    }

    @Test
    void defaultKeyIsNotL() {
        assertNotEquals(KEY_L, DiplomacyKeys.DEFAULT_KEY, "默认键不能是 GLFW_KEY_L：那是原版进度界面");
    }

    @Test
    void keyMappingIsBuiltFromGlfwKeyB() throws IOException {
        String source = productionSource();
        assertTrue(source.contains("GLFW.GLFW_KEY_B"), "KeyMapping 的默认键必须直接写 GLFW.GLFW_KEY_B");
        assertFalse(source.contains("GLFW_KEY_L"), "生产代码里不能再出现 GLFW_KEY_L（G350 要求零命中）");
        assertTrue(source.contains("new KeyMapping(NAME, InputConstants.Type.KEYSYM, DEFAULT_KEY, CATEGORY)"),
                "KeyMapping 要用 DEFAULT_KEY 常量构造，别把键码字面量塞回去");
    }

    /** 读生产源码原文，用来钉住「真的用了 GLFW.GLFW_KEY_B」而不只是一个碰巧相等的数值。 */
    private static String productionSource() throws IOException {
        return Files.readString(Path.of("src/main/java/com/yumo233/worldbox/client/DiplomacyKeys.java"),
                StandardCharsets.UTF_8);
    }
}
