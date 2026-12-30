package com.yumo233.worldbox.client.render;

import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.WorldBoxMod;

/**
 * 注册像素精灵专用着色器：{@code worldbox:sprite}（贴地四边形）与
 * {@code worldbox:sprite_dot}（DOT 档的一个艺术像素点）。
 *
 * <p>没人能靠 {@code RenderType.create} 造带自定义 uniform 的渲染类型（那套东西在 1.21.1 里全是
 * {@code protected}/包私有），所以这里跟远景体素一样自己编译一个 core shader，
 * 拿 {@link SpriteFormat#FORMAT} 建，四个顶点属性名必须和格式里 add 的名字一模一样。</p>
 *
 * <p>编译失败不抛异常：{@link #shader()} 留 null，精灵层这一帧直接不画（地形和真方块照常）。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SpriteShaders {
    private static final ResourceLocation SHADER = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sprite");

    /** DOT 档的点着色器：没有贴图、只有世界坐标 + 颜色。 */
    private static final ResourceLocation DOT_SHADER = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sprite_dot");

    private static volatile ShaderInstance shader;
    private static volatile ShaderInstance residentShader;
    private static final ResourceLocation RESIDENT_SHADER =
            ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "resident_sprite");

    /** DOT 档点着色器；null 表示没加载成功（点不画，图标与地形不受影响）。 */
    private static volatile ShaderInstance dotShader;

    private SpriteShaders() {
    }

    /** 精灵着色器；null 表示这次没加载成功，精灵层停摆（地形不受影响）。 */
    @Nullable
    public static ShaderInstance shader() {
        return shader;
    }

    @Nullable
    static ShaderInstance residentShader() {
        return residentShader;
    }

    /** DOT 档点着色器；null 表示没加载成功，点这一档不画（图标批照旧）。 */
    @Nullable
    public static ShaderInstance dotShader() {
        return dotShader;
    }

    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) {
        shader = null;
        residentShader = null;
        dotShader = null;
        ResourceProvider provider = event.getResourceProvider();
        try {
            ShaderInstance resident = new ShaderInstance(provider, RESIDENT_SHADER, SpriteFormat.RESIDENT_FORMAT);
            event.registerShader(resident, loaded -> residentShader = loaded);
        } catch (Exception e) {
            WorldBoxMod.LOGGER.error("[worldbox] 居民精灵着色器编译失败：" + RESIDENT_SHADER, e);
        }
        try {
            ShaderInstance dot = new ShaderInstance(provider, DOT_SHADER, DotFormat.FORMAT);
            event.registerShader(dot, loaded -> {
                dotShader = loaded;
                WorldBoxMod.LOGGER.info("[worldbox] 像素精灵点着色器就绪：{}，顶点 {} 字节", DOT_SHADER, DotFormat.STRIDE);
            });
        } catch (Exception e) {
            WorldBoxMod.LOGGER.error("[worldbox] 像素精灵点着色器编译失败（点这一档不画，图标照常）：" + DOT_SHADER, e);
        }
        try {
            ShaderInstance instance = new ShaderInstance(provider, SHADER, SpriteFormat.FORMAT);
            event.registerShader(instance, loaded -> {
                shader = loaded;
                WorldBoxMod.LOGGER.info("[worldbox] 像素精灵着色器就绪：{}，顶点 {} 字节", SHADER, SpriteFormat.STRIDE);
            });
        } catch (Exception e) {
            WorldBoxMod.LOGGER.error("[worldbox] 像素精灵着色器编译失败（精灵层不画，地形照常）：" + SHADER, e);
        }
    }
}
