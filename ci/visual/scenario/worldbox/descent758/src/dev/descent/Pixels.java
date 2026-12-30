package dev.descent;

import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import static org.lwjgl.opengl.GL33C.*;

final class Pixels {
    static final int SIDE = 24;
    private static final ByteBuffer PATCH = BufferUtils.createByteBuffer(SIDE * SIDE * 4);
    private static int left, bottom;

    // 同一列的真实表面投影，用主场景矩阵。保留窗口深度及投影点，不按颜色猜水。
    static boolean project(RenderLevelStageEvent event, Map<String, Object> row, int x, int y, int z) {
        var p = event.getCamera().getPosition();
        var target = Minecraft.getInstance().getMainRenderTarget();
        var vp = new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        float surface = Boolean.TRUE.equals(row.get("fluid")) ? 8f / 9f : 1f;
        var clip = vp.transform(new Vector4f((float) (x + .5 - p.x), (float) (y + surface - p.y),
                (float) (z + .5 - p.z), 1));
        if (clip.w <= 0) return false;
        clip.div(clip.w);
        int px = (int) ((clip.x + 1) * target.width / 2);
        int py = (int) ((clip.y + 1) * target.height / 2);
        left = px - SIDE / 2;
        bottom = py - SIDE / 2;
        if (left < 0 || bottom < 0 || left + SIDE > target.width || bottom + SIDE > target.height) {
            return false;
        }
        row.put("pixel", new int[]{px, py});
        row.put("surfaceDepth", (clip.z + 1) * .5);
        // 固定列中心附近四分之一格的深度带。仅透视正俯稳定帧用作归因。
        var center = new Vector4f((float) (x + .5 - p.x), (float) (y + surface - p.y),
                (float) (z + .5 - p.z), 1);
        var high = vp.transform(new Vector4f(center).add(0f, .25f, 0f, 0f));
        var low = vp.transform(new Vector4f(center).add(0f, -.25f, 0f, 0f));
        row.put("zBand", new double[]{(high.z / high.w + 1) * .5, (low.z / low.w + 1) * .5});
        row.put("viewProjection", vp.get(new float[16]));
        return true;
    }

    static void capture(Map<String, Object> row, String label, boolean full) {
        var target = Minecraft.getInstance().getMainRenderTarget();
        boolean screen = label.equals("back");
        int previous = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, screen ? 0 : target.frameBufferId);
        int oldBuffer = glGetInteger(GL_READ_BUFFER);
        try {
            glReadBuffer(screen ? GL_BACK : GL_COLOR_ATTACHMENT0);
            row.put(label, patch(GL_RGBA, GL_UNSIGNED_BYTE));
            if (!screen) row.put(label + "Z", patch(GL_DEPTH_COMPONENT, GL_FLOAT));
            if (full) {
                int size = target.width * target.height * 4;
                ByteBuffer buf = BufferUtils.createByteBuffer(size);
                glReadPixels(0, 0, target.width, target.height, GL_RGBA, GL_UNSIGNED_BYTE, buf);
                row.put("image", encode(buf));
            }
        } finally {
            glReadBuffer(oldBuffer);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, previous);
        }
    }

    private static String patch(int format, int type) {
        PATCH.clear();
        glReadPixels(left, bottom, SIDE, SIDE, format, type, PATCH);
        return encode(PATCH);
    }

    private static String encode(ByteBuffer buf) {
        var bytes = new byte[buf.remaining()];
        buf.get(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}
