package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.RaceProfile;
import com.yumo233.worldbox.sim.ResidentNameplate;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.resources.ResourceLocation;

/**
 * 居民实体渲染器（Item 110 B1）：直接复用原版人形模型 + 原版贴图。
 *
 * <p>一个种族一个实例，由 {@link ResidentEntityRenderers} 在
 * {@code EntityRenderersEvent.RegisterRenderers} 里按 {@link RaceProfile} 表批量注册；
 * 模型层（{@code player} / {@code zombie} / {@code skeleton}）也在那里从表里取，
 * 所以这里没有 {@code if (race ...)} 分支。</p>
 *
 * <p>B3 要加的盔甲 / 手持物层位置在构造器末尾留了注释：{@code HumanoidArmorLayer} 与
 * {@code ItemInHandLayer} 都只是 {@code addLayer(...)}，不影响现有渲染。</p>
 */
public class ResidentMobRenderer extends LivingEntityRenderer<AbstractResident, HumanoidModel<AbstractResident>> {

    private final RaceProfile profile;

    public ResidentMobRenderer(EntityRendererProvider.Context context, RaceProfile profile) {
        super(context,
                new ResidentHumanoidModel(
                        context.bakeLayer(new ModelLayerLocation(
                                ResourceLocation.withDefaultNamespace(profile.modelLayer()), "main")),
                        profile.zombieArms()),
                0.5F);
        this.profile = profile;

        // B3（盔甲 / 手持物）从这里加层：
        // this.addLayer(new HumanoidArmorLayer<>(this,
        //         new HumanoidModel<>(context.bakeLayer(innerArmorLayer)), new HumanoidModel<>(...outer...),
        //         context.getModelManager()));
        // this.addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()));
    }

    @Override
    public ResourceLocation getTextureLocation(AbstractResident entity) {
        return this.profile.texture();
    }

    /**
     * 头顶名牌只有国王 / 首领才挂，内容是 {@link AbstractResident#getName()} 的确定性中文名。
     *
     * <p>为什么必须在这里覆写：{@code LivingEntityRenderer} 覆写了它自己的 {@code shouldShowName(T)}，
     * 判定只看「距相机 64 格内 + 玩家渲染名牌开 + 没隐身」，<b>完全不看 {@code entity.hasCustomName()}</b>，
     * 所以原版机制会让 64 格内每个居民都挂上 {@code getDisplayName()} —— 无居民名时那就是裸翻译键
     * {@code entity.worldbox.human_resident}。{@code AbstractResident#shouldShowName()}（实体层）对这条路径无效，
     * 只有渲染器层的判定才拦得住（2026-12-09 云端 run 48115999260 实测露键，见
     * {@code docs/reports/resident-nameplate.md}）。</p>
     */
    @Override
    protected boolean shouldShowName(AbstractResident entity) {
        return ResidentNameplate.shouldShowName(entity.getDuty()) && super.shouldShowName(entity);
    }
}
