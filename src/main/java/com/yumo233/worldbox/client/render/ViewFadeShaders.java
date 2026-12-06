package com.yumo233.worldbox.client.render;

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
 * 注册中心渐变过渡用的着色器 {@code worldbox:view_fade}（ADR 0017）。
 *
 * <p>跟 {@code SandboxPixelShaders} 一个规矩：编译失败只记日志、把 {@link #shader()} 留成 null，
 * 调用方（{@link ViewTransition}）直接跳过过渡。资源重载时往外抛异常会把整个客户端带崩，
 * 而过渡只是过场。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class ViewFadeShaders {
    private static final ResourceLocation SHADER =
            ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "view_fade");

    private static volatile ShaderInstance shader;

    private ViewFadeShaders() {
    }

    /** 过渡遮罩着色器；null 表示这次没加载成功，过渡直接跳过。 */
    @Nullable
    public static ShaderInstance shader() {
        return shader;
    }

    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) {
        shader = null;
        try {
            ShaderInstance instance = new ShaderInstance(event.getResourceProvider(), SHADER,
                    DefaultVertexFormat.POSITION);
            event.registerShader(instance, loaded -> {
                shader = loaded;
                WorldBoxMod.LOGGER.info("[worldbox] 过渡遮罩着色器就绪：{}", SHADER);
            });
        } catch (Exception e) {
            WorldBoxMod.LOGGER.error("[worldbox] 过渡遮罩着色器编译失败（过渡直接跳过）：" + SHADER, e);
        }
    }
}
