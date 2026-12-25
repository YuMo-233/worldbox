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
 * <p><b>模型层的选择完全来自表里的 {@code modelLayer} 字面量</b>，且<b>层与贴图必须
     * 同源配对</b>（Item 548）：层的 UV 布局是按它自己的贴图定的，跨物种混贴就是镂空 / 缺体块。
     * 配对表由 {@code CreatureRenderDisciplineTest} 读源码钉死：</p>
 * <ul>
 *   <li>{@code sheep} / {@code wolf} → 原版 {@link QuadrupedModel} 套原版烘焙层
 *       （{@link ModelLayers#SHEEP} / {@link ModelLayers#WOLF}），四条腿的走路动画是原版四足那一套；</li>
 *   <li>{@code pig} → 同样是原版四足层 {@link ModelLayers#PIG}，配原版猪贴图；
 *   <li>{@code rabbit} → 原版兔层 {@link ModelLayers#RABBIT} + 兔贴图。兔层的部件名是
 *       {@code right_haunch} / {@code right_hind_foot}，原版四足构造器启动期取
 *       {@code right_hind_leg} 会直接抛异常（渲染器在资源重载时就会构造，
 *       抛异常＝客户端卡在启动），所以走薄子类 {@link CreatureRabbitModel}：
 *       部件全部按名取自烘焙层，几何 / UV 仍然零自建；
 *   <li>{@code chicken} → 原版鸡层 {@link ModelLayers#CHICKEN} + 鸡贴图，蝗虫用；
 *   <li>{@code player} → 原版人形链 {@link ModelLayers#PLAYER}（宽臂），和居民同一条渲染链。</li>
 * </ul>
 *
 * <p>为什么用 {@link QuadrupedModel} 而不是原版 {@code SheepModel} / {@code WolfModel}：
 * 那两个模型的泛型参数绑死在 {@code Sheep} / {@code Wolf} 上，渲染不了我们自己的实体类型；
 * 但<b>烘焙出来的模型层是按部位名组织的</b>（{@code head} / {@code body} / 四条腿），
 * {@link QuadrupedModel} 认的正是这几个名字，所以原版几何形状一点不差地复用上了。</p>
 *
 * <p>兔层例外：兔层的部件名与四足层不同（{@code right_haunch} / {@code right_hind_foot}），
 * 四足构造器一进来就取 {@code right_hind_leg}，会在启动期抛异常把客户端卡死，
 * 所以兔子走 {@link CreatureRabbitModel}（部件按名取自烘焙层，几何仍然零自建）。</p>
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
            event.registerEntityRenderer(type,
                    context -> new CreatureMobRenderer(context, buildModel(context, profile), profile));
            WorldBoxMod.LOGGER.debug("[item211] creature renderer registered: {} -> {} ({})",
                    type.toShortString(), profile.texture(), profile.modelLayer());
        }
    }

    /**
     * 按表里的模型层名字挑模型；未知层名字启动即炸（548 返工：不再静默落回羊模型——那正是「羊层配错皮」的重演路径）。
     *
     * <p><b>表里每个模型层字面量都必须在这里有一条对应的分支</b>（Item 548，
     * {@code CreatureRenderDisciplineTest} 读源码核对这条对账）：只改表不加分支，
     * 新物种就会落成羊的模型、贴自己的皮，重演「羊层配鸡皮」的镂空。</p>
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
            case "rabbit" -> new CreatureRabbitModel(context.bakeLayer(ModelLayers.RABBIT));
            case "pig" -> new CreatureQuadrupedModel(
                    context.bakeLayer(ModelLayers.PIG), false,
                    BABY_HEAD_OFFSET_Y, BABY_HEAD_OFFSET_Z, BABY_HEAD_SCALE, BABY_BODY_SCALE,
                    BODY_Y_OFFSET);
            case "chicken" -> new CreatureChickenModel(context.bakeLayer(ModelLayers.CHICKEN));
            // 548 返工：生物表只许用配对表里的原版层，未知层宁可启动即炸，
            // 不许悄悄落回羊模型再配错贴图（那正是镂空/缺体块的重演路径）。
            default -> throw new IllegalArgumentException(
                    "Unknown creature modelLayer: " + profile.modelLayer());
        };
    }
}
