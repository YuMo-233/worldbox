package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.entity.CreatureProfiles;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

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
 * <p><b>贴图与亮度</b>：贴图是 64×64 的 emoji PNG（带 alpha，透明处直接裁掉），走
 * {@link RenderType#entityShadow} 的<b>无光照</b>路径——原版 entityCutoutNoCull 着色器把颜色
 * 连乘 lightmap × overlay × 法线定向光三层，billboard 手搭 quad 的 overlay/lightmap 取到暗像素
 * 把 emoji 乘成近黑剪影；entityShadow 着色器只算「贴图 × 顶点色」，贴图本色直接上屏、不被任何
 * 光照 / overlay 压暗。云端像素门禁靠「渲染像素 ≈ 源 PNG 像素」做强判据。顶点 UV 与四边形
 * 一一对应，emoji 在屏幕上不镜像、不倒置。</p>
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

    public CreatureBillboardRenderer(EntityRendererProvider.Context context, CreatureProfiles profile) {
        super(context);
        this.profile = profile;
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
        if (CreatureRenderSuppression.hideCreatures()) {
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
        // Item 548 压黑修复：换 entityShadow 的无光照路径。原版 entityCutoutNoCull 着色器
        // 把颜色连乘三层——minecraft_mix_light(法线,顶点色) × lightMapColor(UV2) × overlayColor(UV1)；
        // billboard 写的 setUv1(0,10) 取到 overlay 贴图的暗像素，sprite 被乘成近黑剪影。
        // entityShadow 用同一套 NEW_ENTITY 顶点格式，但着色器完全不读 lightmap / overlay / 法线，
        // 颜色 = 贴图 × 顶点色(argb=0xFFFFFFFF)，贴图本色直接上屏。顶点写入照旧，多余的
        // setNormal/setUv1/setUv2/setLight 对无光照着色器是空属性，不会报错、也不参与着色。
        VertexConsumer consumer = bufferSource.getBuffer(RenderType.entityShadow(this.getTextureLocation(entity)));
        int argb = 0xFFFFFFFF;
        // 全亮：billboard sprite 要始终显示贴图本色，不随实体所在世界光的明暗变化。
        // 之前用 getPackedLightCoords（实体位置的世界光），手搭 quad 取出的 lightmap 偏暗，
        // emoji 被压成近黑剪影；FULL_BRIGHT（blockLight=15/skyLight=15）绕开那条路。
        int light = LightTexture.FULL_BRIGHT; // 无光照路径下不参与着色，保留仅为顶点格式完整
        // 法线必须与实体着色器拿到的光向对齐。实体切面着色器的 Normal 是**未经 pose 变换**的
        // 顶点属性，而 Light0/Light1 是渲染系统按相机朝向旋转过的光向；固定写 (0,1,0) 时两个
        // 点积为负，mix_light 只剩 0.4 环境光，emoji 被压暗。法线也按相机朝向旋转后两点积
        // 都变正，亮度恢复贴图本色。
        Vector3f normal = new Vector3f(0.0F, 1.0F, 0.0F).rotate(this.entityRenderDispatcher.cameraOrientation());

        // 四个角按「左上 → 右上 → 右下 → 左下」顺序铺，UV 与角一一对应：
        // 本地 +y 是相机的上方（屏幕向上），UV v=0 是贴图顶部 → emoji 正立、不镜像。
        consumer.addVertex(matrix, -half, half, 0.0F).setColor(argb).setUv(0.0F, 0.0F).setUv1(0, 10).setUv2(0, 0).setNormal(normal.x(), normal.y(), normal.z()).setLight(light);
        consumer.addVertex(matrix, half, half, 0.0F).setColor(argb).setUv(1.0F, 0.0F).setUv1(0, 10).setUv2(0, 0).setNormal(normal.x(), normal.y(), normal.z()).setLight(light);
        consumer.addVertex(matrix, half, -half, 0.0F).setColor(argb).setUv(1.0F, 1.0F).setUv1(0, 10).setUv2(0, 0).setNormal(normal.x(), normal.y(), normal.z()).setLight(light);
        consumer.addVertex(matrix, -half, -half, 0.0F).setColor(argb).setUv(0.0F, 1.0F).setUv1(0, 10).setUv2(0, 0).setNormal(normal.x(), normal.y(), normal.z()).setLight(light);

        poseStack.popPose();
    }
}
