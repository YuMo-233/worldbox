package com.yumo233.worldbox.client.pixel;

import java.util.Locale;

import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.WorldBoxMod;

/**
 * 注册像素风后处理用的着色器 {@code worldbox:sandbox_post}。
 *
 * <p>编译失败不抛异常出去：失败就把 {@link #shader()} 留成 null，远景层退回原样直画。
 * 这条是硬要求——资源重载时抛出去会把整个客户端带崩，而像素风只是外观。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SandboxPixelShaders {
    private static final ResourceLocation SHADER = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sandbox_post");

    private static volatile ShaderInstance shader;
    /** 这次注册时读出来的调色板数据，供每帧补灌 uniform 用。 */
    private static volatile SandboxPaletteData currentData;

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
        ResourceProvider provider = event.getResourceProvider();
        SandboxPaletteData data;
        try {
            data = SandboxPixelLook.loadAndVerify(provider);
        } catch (Exception e) {
            WorldBoxMod.LOGGER.error("[worldbox] 沙盘调色板读不出来，远景层不用像素风", e);
            return;
        }
        currentData = data;
        try {
            ShaderInstance instance = new ShaderInstance(provider, SHADER, DefaultVertexFormat.POSITION);
            event.registerShader(instance, loaded -> {
                SandboxPixelLook.applyUniforms(loaded, data);
                shader = loaded;
                WorldBoxMod.LOGGER.info("[worldbox] 沙盘像素风着色器就绪：{}，色阶 {} 段，bayer 4x4，amount {}",
                        SandboxPixelLook.PALETTE_NAME, SandboxPixelLook.LADDER.length, trim(data.amount()));
            });
        } catch (Exception e) {
            WorldBoxMod.LOGGER.error("[worldbox] 沙盘像素风着色器编译失败（远景层退回原样直画）：" + SHADER, e);
        }
    }

    /**
     * 每帧画远景前调：着色器 uniform 里的地形/海面色比活动调色板旧（注册时 ensure 失败、后来补上，
     * 或资源重载换了贴图平均色）就重灌一次。
     */
    public static void syncUniforms(ShaderInstance loaded) {
        SandboxPaletteData palette = currentData;
        if (palette != null && SandboxPixelLook.uniformsStale()) {
            SandboxPixelLook.applyUniforms(loaded, palette);
        }
    }

    private static String trim(float value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }
}
