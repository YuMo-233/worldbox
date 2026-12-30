package com.yumo233.worldbox.client.pixel;

import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.WorldBoxMod;

/**
 * 注册离屏像素画布的颜色和深度合成程序 {@code worldbox:sandbox_post}。
 *
 * <p>着色器加载失败时，调用方回退到直接绘制。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SandboxPixelShaders {
    private static final ResourceLocation SHADER = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sandbox_post");

    private static volatile ShaderInstance shader;

    private SandboxPixelShaders() {
    }

    /** 像素风着色器；null 表示这次没加载成功，调用方走老路径。 */
    @Nullable
    public static ShaderInstance shader() {
        return shader;
    }

    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) {
        shader = null;
        try {
            ShaderInstance instance = new ShaderInstance(event.getResourceProvider(), SHADER, DefaultVertexFormat.POSITION);
            event.registerShader(instance, loaded -> shader = loaded);
        } catch (Exception e) {
            WorldBoxMod.LOGGER.error("[worldbox] 沙盘像素风着色器编译失败（远景层退回原样直画）：" + SHADER, e);
        }
    }
}
