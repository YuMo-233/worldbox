package com.yumo233.worldbox.client.render;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Optional;

import javax.imageio.ImageIO;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;

import org.lwjgl.opengl.GL11;

/**
 * 原版水的像素贴图（Item 426 返工：打回「一块平滑贴图」）。
 *
 * <p>像素风不再靠 shader 里捏正弦/值噪声，而是<b>真的用 Minecraft 自带的水纹素</b>：
 * 启动后第一次绘制时把 {@code textures/block/water_still.png} 的第一帧、
 * 以及 {@code textures/particle/splash_0..3.png} 读进来，上传成自己的 GL 贴图。
 * 采样一律 {@code GL_NEAREST}、不生成 mipmap，于是每一格都是硬边的原版像素，
 * 不会有双线性插值/米帛造成的糊边与黑边。</p>
 *
 * <p>贴在渲染线程上惰性创建；资源缺失时退回同色兜底贴图，永远返回可用 id。</p>
 */
public final class PixelWaterTextures {

    /** 原版水方块贴图（16 x 32 帧竖排，这里只取第一帧 16x16）。 */
    private static final String WATER = "textures/block/water_still.png";
    /** 原版水花粒子精灵（各 8x8，四张拼成 2x2 的 16x16）。 */
    private static final String[] SPLASH = {
        "textures/particle/splash_0.png", "textures/particle/splash_1.png",
        "textures/particle/splash_2.png", "textures/particle/splash_3.png"
    };
    private static final int WATER_SIZE = 16;
    private static final int SPLASH_CELL = 8;
    private static final int SPLASH_SIZE = SPLASH_CELL * 2;

    /** 兜底水色（资源读不到时用，仍是原版水那一档的蓝白像素）。 */
    private static final int[] FALLBACK_WATER = {
        0xFF3F76E4, 0xFF4A82EA, 0xFF3567D8, 0xFF568CF0
    };

    private static int waterId;
    private static int splashId;
    private static boolean waterTried;
    private static boolean splashTried;

    private PixelWaterTextures() {
    }

    /** 水幕用：原版水纹素 16x16。 */
    public static int water() {
        if (!waterTried) {
            waterTried = true;
            int[] px = new int[WATER_SIZE * WATER_SIZE];
            BufferedImage img = read(WATER);
            for (int y = 0; y < WATER_SIZE; y++) {
                for (int x = 0; x < WATER_SIZE; x++) {
                    boolean inside = img != null && x < img.getWidth() && y < img.getHeight();
                    px[y * WATER_SIZE + x] = inside ? img.getRGB(x, y)
                            : FALLBACK_WATER[(x / 4 + y / 4) & 3];
                }
            }
            waterId = upload(WATER_SIZE, WATER_SIZE, px);
        }
        return waterId;
    }

    /** 粒子用：原版水花精灵 2x2 拼图 16x16。 */
    public static int splash() {
        if (!splashTried) {
            splashTried = true;
            int[] px = new int[SPLASH_SIZE * SPLASH_SIZE];
            for (int i = 0; i < SPLASH.length; i++) {
                BufferedImage img = read(SPLASH[i]);
                int cx = (i % 2) * SPLASH_CELL;
                int cy = (i / 2) * SPLASH_CELL;
                for (int y = 0; y < SPLASH_CELL; y++) {
                    for (int x = 0; x < SPLASH_CELL; x++) {
                        int argb = img == null ? 0 : img.getRGB(
                                Math.min(img.getWidth() - 1, x * img.getWidth() / SPLASH_CELL),
                                Math.min(img.getHeight() - 1, y * img.getHeight() / SPLASH_CELL));
                        px[(cy + y) * SPLASH_SIZE + cx + x] = argb;
                    }
                }
            }
            splashId = upload(SPLASH_SIZE, SPLASH_SIZE, px);
        }
        return splashId;
    }

    /** 读原版资源包里的 PNG；取不到返回 null（调用方走兜底）。 */
    private static BufferedImage read(String path) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.getResourceManager() == null) {
            return null;
        }
        Optional<Resource> resource = minecraft.getResourceManager()
                .getResource(ResourceLocation.withDefaultNamespace(path));
        if (resource.isEmpty()) {
            return null;
        }
        try (InputStream in = resource.get().open()) {
            return ImageIO.read(in);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 上传一张 RGBA8 贴图：NEAREST + CLAMP、无 mipmap —— 像素硬边的来源。 */
    private static int upload(int w, int h, int[] argb) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        for (int i = 0; i < argb.length; i++) {
            int p = argb[i];
            buffer.put((byte) ((p >> 16) & 0xFF));
            buffer.put((byte) ((p >> 8) & 0xFF));
            buffer.put((byte) (p & 0xFF));
            buffer.put((byte) ((p >>> 24) & 0xFF));
        }
        buffer.flip();
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA,
                GL11.GL_UNSIGNED_BYTE, buffer);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_CLAMP);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_CLAMP);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return id;
    }
}
