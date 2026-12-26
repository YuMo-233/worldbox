package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.entity.CreatureProfiles;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Matrix4f;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 没有原版模型的物种用的<b>表情平面贴图（emoji billboard）</b>渲染器。
 *
 * <p>Item 548 第二轮：原版没有对应模型的生物（蝗虫 / 鼠 / 野猪）不再硬套一个不相干的原版
 * 模型层（第一轮就是这么干成「羊层配鸡皮 → 镂空 / 缺体块」的），改成永远朝向玩家的平面
 * sprite，贴本模组自己的 emoji 贴图（🦗 / 🐀 / 🐗）。</p>
 *
 * <p><b>朝向玩家</b>：把整块四边形先按相机朝向旋转。{@code cameraOrientation()} 给的是
 * 相机局部坐标系到世界坐标系的旋转；先按它 {@code mulPose}，平面的法线就正好指向相机，
 * 无论相机绕多少度，这块 sprite 在屏幕上都是正的、不被投影压扁。</p>
 *
 * <p><b>贴图与亮度</b>：贴图是 64×64 的 emoji PNG（带 alpha），走<b>无光照</b>路径——
 * 原版 entityCutoutNoCull 着色器有一行 {@code mix(overlayColor.rgb, color.rgb, overlayColor.a)}，
 * 手搭 quad 写的 {@code setUv1(0,10)} 取到 overlay 的透明黑像素（rgb=0,a=0），t=0 直接选出黑，
 * 把 emoji 压成近黑剪影；外加 lightmap 与法线定向光两层乘法。这里改用 name-tag 同款配方
 * （{@code RENDERTYPE_TEXT_SHADER} + {@code NO_CULL} + {@code FULL_BRIGHT} lightmap），
 * 只有「贴图 × 顶点色 × 全亮 lightmap」一次乘法，emoji 本色直接上屏。云端像素门禁靠
 * 「渲染像素 ≈ 源 PNG 像素」做强判据。顶点 UV 与四边形一一对应，emoji 不镜像、不倒置。</p>
 *
 * <p><b>不碰几何</b>：这里没有模型层、没有自建 UV 数值、没有手搭体块——几何就是四边形本身，
 * 与 {@code CreatureRenderDisciplineTest} 守的「几何只能由原版模型层给」是两拨物种，各守各的
 * 口径（见同包下的 billboard 纪律测试）。</p>
 */
public class CreatureBillboardRenderer extends EntityRenderer<CreatureEntity> {

    /** sprites 边长 = 体形的最大边（宽 / 高）× 这个倍率，保证小个子生物在画面里也看得清。 */
    // Item 548：平面 sprite 放大倍率。1.5 太小——emoji 彩色像素稀疏，画面门禁的 8x8 块密度过滤
    // 在稀疏像素上挑不出整块 sprite，紧簇碎成一团细高条（locust/rat 宽高比对不上源字形、
    // boar 紧簇不到 150px）。放大后彩色像素变密，块过滤才能圈出整块 sprite（宽高比趋近
    // 方形、像素数够）。只影响这三个 billboard 物种，5 个 3D 模型物种不走这里。
    private static final float SPRITE_SCALE = 1.5F;

    /** 本物种的贴图，由 {@link #getTextureLocation} 直接回给调用方。 */
    private final CreatureProfiles profile;

    /** 诊断：首次进入 render() 打一条日志，确认 billboard 渲染器真的被调用（云端 visual 取证用）。 */
    private boolean loggedFirstRender = false;

    /**
     * 无光照 billboard 渲染类型缓存（每张 emoji 贴图一个）。
     *
     * <p>Item 548 压黑修复：不用原版 {@code entityCutoutNoCull}——它的着色器有一行
     * {@code color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a)}，而手搭 quad 写的
     * {@code setUv1(0,10)} 取到的 overlay 像素是<b>透明黑</b>（rgb=0, a=0），{@code mix} 的 t=0
     * 直接选出 overlayColor.rgb=黑 → 整块 sprite 压成近黑剪影。这条路径另有 lightmap 和法线定向光
     * 两层乘法，叠在一起更黑。</p>
     *
     * <p>改用本仓库 name-tag 已经在用的、<b>验证过</b>的无光照配方：
     * {@code RENDERTYPE_TEXT_SHADER} + {@code POSITION_COLOR_TEX_LIGHTMAP} + {@code NO_CULL}。
     * 该着色器没有 overlay 混合、没有 {@code minecraft_mix_light}，只算
     * {@code 贴图 × 顶点色 × lightmap}；顶点 light 写 {@link LightTexture#FULL_BRIGHT}，
     * lightmap 采样落在全亮白点，乘出来就是贴图本色。</p>
     */
    private static final Map<ResourceLocation, RenderType> UNLIT_BILLBOARD_TYPES = new ConcurrentHashMap<>();

    public CreatureBillboardRenderer(EntityRendererProvider.Context context, CreatureProfiles profile) {
        super(context);
        this.profile = profile;
    }

    /** 取本贴图对应的无光照 billboard 渲染类型（缓存，避免每帧新建）。 */
    private static RenderType unlitBillboard(ResourceLocation texture) {
        return UNLIT_BILLBOARD_TYPES.computeIfAbsent(texture, key -> RenderType.create(
                "worldbox_creature_billboard_unlit",
                DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
                VertexFormat.Mode.QUADS,
                1536,
                false,
                false,
                RenderType.CompositeState.builder()
                        .setShaderState(RenderStateShard.RENDERTYPE_TEXT_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                        .setCullState(RenderStateShard.NO_CULL)
                        .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                        .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                        .setLightmapState(RenderStateShard.LIGHTMAP)
                        .createCompositeState(false)));
    }

    /** 贴图直接用表里那张本模组 emoji 贴图，不按状态 / 阵营换。 */
    @Override
    public ResourceLocation getTextureLocation(CreatureEntity entity) {
        return this.profile.texture();
    }

    /**
     * 画一块正对相机的正方形 emoji。
     *
     * <p>坐标原点是实体脚底（{@link EntityRenderer} 的惯例），所以先沿 +y 抬半个边长，
     * 让 sprite 的下沿正好落在脚底，再按相机朝向旋转。</p>
     */
    @Override
    public void render(CreatureEntity entity, float entityYaw, float partialTick,
                       PoseStack poseStack, MultiBufferSource bufferSource, int packedLight) {
        // Item 548：画面门禁的 off 帧——翻客户端「不画生物」开关时直接跳过，模拟状态一动不动。
        if (CreatureRenderSuppression.shouldHide(entity)) {
            return;
        }
        float side = Math.max(this.profile.width(), this.profile.height()) * SPRITE_SCALE;
        float half = side / 2.0F;
        if (!this.loggedFirstRender) {
            this.loggedFirstRender = true;
            WorldBoxMod.LOGGER.info("[item548-bb] billboard render() first call: texture={} side={} half={} packedLight={}",
                this.getTextureLocation(entity), side, half, packedLight);
        }

        poseStack.pushPose();
        poseStack.translate(0.0F, half, 0.0F);
        poseStack.mulPose(this.entityRenderDispatcher.cameraOrientation());

        Matrix4f matrix = poseStack.last().pose();
        // Item 548 压黑修复：无光照路径，贴图本色直接上屏（见 unlitBillboard 的注释）。
        VertexConsumer consumer = bufferSource.getBuffer(unlitBillboard(this.getTextureLocation(entity)));
        int argb = 0xFFFFFFFF;
        // 全亮：lightmap 采样落在全亮白点，乘出来保持贴图本色。
        // POSITION_COLOR_TEX_LIGHTMAP 只有 position / color / uv0 / lightmap 四个元素，
        // 不能写 setUv1 / setNormal（格式里没有，会抛异常）。
        int light = LightTexture.FULL_BRIGHT;

        // 四个角按「左上 → 右上 → 右下 → 左下」顺序铺，UV 与角一一对应：
        // 本地 +y 是相机的上方（屏幕向上），UV v=0 是贴图顶部 → emoji 正立、不镜像。
        consumer.addVertex(matrix, -half, half, 0.0F).setColor(argb).setUv(0.0F, 0.0F).setLight(light);
        consumer.addVertex(matrix, half, half, 0.0F).setColor(argb).setUv(1.0F, 0.0F).setLight(light);
        consumer.addVertex(matrix, half, -half, 0.0F).setColor(argb).setUv(1.0F, 1.0F).setLight(light);
        consumer.addVertex(matrix, -half, -half, 0.0F).setColor(argb).setUv(0.0F, 1.0F).setLight(light);

        poseStack.popPose();
    }
}
