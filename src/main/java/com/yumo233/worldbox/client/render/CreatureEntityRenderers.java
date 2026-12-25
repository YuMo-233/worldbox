package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.entity.CreatureEntityTypes;
import com.yumo233.worldbox.entity.CreatureProfiles;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.world.entity.EntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * 野兽渲染器注册（ADR 0024 ① 档）。
 *
 * <p>由 {@code WorldBoxModClient} 构造器把 mod 事件总线传进来（和
 * {@link ResidentEntityRenderers} 同一套挂法），在
 * {@link EntityRenderersEvent.RegisterRenderers} 里遍历 {@link CreatureProfiles#ALL} 批量注册——
 * 加物种只改表，不会出现「新野兽召唤出来是隐形的」。</p>
 *
 * <p><b>外观按表里的 {@code billboard} 字段分两条链</b>（Item 548 第二轮）：</p>
 * <ul>
 *   <li>{@code billboard=false} → {@link CreatureMobRenderer} + 原版烘焙模型层。
 *       这一档的<b>层与贴图必须同源配对</b>：层的 UV 布局是按它自己的贴图定的，
 *       跨物种混贴就是镂空 / 缺体块。配对表由 {@code CreatureRenderDisciplineTest} 读源码钉死：
 *       <ul>
 *         <li>{@code sheep} / {@code wolf} → 原版 {@link QuadrupedModel} 套原版烘焙层
 *             （{@link ModelLayers#SHEEP} / {@link ModelLayers#WOLF}），四条腿的走路动画是原版四足那一套；</li>
 *         <li>{@code player} → 原版人形链 {@link ModelLayers#PLAYER}（宽臂），和居民同一条渲染链。</li>
 *       </ul></li>
 *   <li>{@code billboard=true} → {@link CreatureBillboardRenderer}：一张永远朝向玩家的平面
 *       sprite，贴本模组自己的 emoji 贴图。<b>这一档不读模型层</b>（{@code modelLayer} 为
 *       {@code null}），所以也永远不会踩到「层与贴图错配」这个缺陷类别。</li>
 * </ul>
 *
 * <p>为什么 3D 档用 {@link QuadrupedModel} 而不是原版 {@code SheepModel} / {@code WolfModel}：
 * 那两个模型的泛型参数绑死在 {@code Sheep} / {@code Wolf} 上，渲染不了我们自己的实体类型；
 * 但<b>烘焙出来的模型层是按部位名组织的</b>（{@code head} / {@code body} / 四条腿），
 * {@link QuadrupedModel} 认的正是这几个名字，所以原版几何形状一点不差地复用上了。</p>
 */
public final class CreatureEntityRenderers {

    /** 羊 / 狼用的四足模型 Baby 参数（只影响幼体缩放，成年体不读）。 */
    private static final float BABY_HEAD_OFFSET_Y = 4.0F;
    private static final float BABY_HEAD_OFFSET_Z = 4.0F;
    private static final float BABY_HEAD_SCALE = 2.0F;
    private static final float BABY_BODY_SCALE = 2.0F;
    private static final int BODY_Y_OFFSET = 12;

    private CreatureEntityRenderers() {}

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(CreatureEntityRenderers::onRegisterRenderers);
    }

    private static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        for (CreatureProfiles profile : CreatureProfiles.ALL) {
            EntityType<? extends CreatureEntity> type = CreatureEntityTypes.typeFor(profile.key());
            event.registerEntityRenderer(type, context -> profile.billboard()
                    // emoji billboard：平面 sprite，永远朝向玩家，不读模型层（因此也借不到错的层）
                    ? new CreatureBillboardRenderer(context, profile)
                    : new CreatureMobRenderer(context, buildModel(context, profile), profile));
            WorldBoxMod.LOGGER.debug("[item211] creature renderer registered: {} -> {} ({}, billboard={})",
                    type.toShortString(), profile.texture(), profile.modelLayer(), profile.billboard());
        }
    }

    /**
     * 按表里的模型层名字挑模型；未知层名字启动即炸（548 返工：不再静默落回羊模型——那正是「羊层配错皮」的重演路径）。
     *
     * <p><b>表里每个 3D 档的模型层字面量都必须在这里有一条对应的分支</b>（Item 548，
     * {@code CreatureRenderDisciplineTest} 读源码核对这条对账）：只改表不加分支，
     * 新物种就会落成羊的模型、贴自己的皮，重演「羊层配鸡皮」的镂空。</p>
     *
     * <p>billboard 档不会走到这里（注册时已按 {@code profile.billboard()} 分流），
     * 所以这里只认 {@code sheep} / {@code wolf} / {@code player} 三个原版层。</p>
     */
    private static EntityModel<CreatureEntity> buildModel(
            EntityRendererProvider.Context context, CreatureProfiles profile) {
        return switch (profile.modelLayer()) {
            case "sheep" -> new CreatureQuadrupedModel(
                    context.bakeLayer(ModelLayers.SHEEP), false,
                    BABY_HEAD_OFFSET_Y, BABY_HEAD_OFFSET_Z, BABY_HEAD_SCALE, BABY_BODY_SCALE,
                    BODY_Y_OFFSET);
            case "player" -> new HumanoidModel<CreatureEntity>(context.bakeLayer(ModelLayers.PLAYER));
            case "wolf" -> new CreatureQuadrupedModel(
                    context.bakeLayer(ModelLayers.WOLF), false,
                    BABY_HEAD_OFFSET_Y, BABY_HEAD_OFFSET_Z, BABY_HEAD_SCALE, BABY_BODY_SCALE, 0);
            // 548 返工：生物表只许用配对表里的原版层，未知层宁可启动即炸，
            // 不许悄悄落回羊模型再配错贴图（那正是镂空/缺体块的重演路径）。
            default -> throw new IllegalArgumentException(
                    "Unknown creature modelLayer: " + profile.modelLayer());
        };
    }
}
