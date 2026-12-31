package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;

/** 保留脸、头发和手部，按同一套骨骼绘制服装。装饰盔甲不提供装备属性。 */
final class ResidentOutfitLayer extends RenderLayer<AbstractResident, HumanoidModel<AbstractResident>> {
    private static final ResourceLocation[] CLOTHES = { texture("hide"), texture("linen"), texture("wool"), texture("brocade") };
    private static final ResourceLocation IRON = ResourceLocation.withDefaultNamespace("textures/models/armor/iron_layer_1.png");
    private static final ResourceLocation GREAVES = ResourceLocation.withDefaultNamespace("textures/models/armor/iron_layer_2.png");
    private static final ResourceLocation HIDE_ARMOR = ResourceLocation.withDefaultNamespace("textures/models/armor/leather_layer_1.png");
    private static final ResourceLocation HIDE_LEGS = ResourceLocation.withDefaultNamespace("textures/models/armor/leather_layer_2.png");
    private final HumanoidModel<AbstractResident> clothes = layer(0.34f);
    private final HumanoidModel<AbstractResident> gear = layer(0.48f);
    private final HumanoidModel<AbstractResident> armor = layer(1f);
    private final ResidentHeadwear hats = new ResidentHeadwear();
    private final java.util.Map<ResidentJob, ResourceLocation> uniforms = new java.util.EnumMap<>(ResidentJob.class);

    ResidentOutfitLayer(ResidentMobRenderer parent) {
        super(parent);
        for (ResidentJob job : ResidentJob.values()) {
            if (job != ResidentJob.NONE && job != ResidentJob.WARRIOR && job != ResidentJob.CHILD)
                uniforms.put(job, texture(job.name().toLowerCase(java.util.Locale.ROOT)));
        }
    }

    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath("worldbox", "textures/entity/outfit/" + name + ".png");
    }

    private static HumanoidModel<AbstractResident> layer(float padding) {
        var mesh = HumanoidModel.createMesh(new CubeDeformation(padding), 0);
        return new HumanoidModel<>(LayerDefinition.create(mesh, 64, 32).bakeRoot());
    }

    @Override public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractResident entity,
                                 float stride, float speed, float partial, float age, float yaw, float pitch) {
        if (entity.isInvisible() || entity.getResidentId() <= 0) return;
        boolean freeHead = entity.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
        var job = entity.getJob();
        draw(clothes, CLOTHES[entity.getCivilizationTier() - 1], pose, buffers, light, false, false);
        if (job == ResidentJob.WARRIOR) {
            boolean early = entity.getCivilizationTier() == 1;
            if (entity.getItemBySlot(EquipmentSlot.LEGS).isEmpty()) draw(gear, early ? HIDE_LEGS : GREAVES, pose, buffers, light, false, true);
            boolean chest = entity.getItemBySlot(EquipmentSlot.CHEST).isEmpty();
            armor.body.visible = armor.leftArm.visible = armor.rightArm.visible = chest;
            armor.leftLeg.visible = armor.rightLeg.visible = entity.getItemBySlot(EquipmentSlot.FEET).isEmpty();
            draw(armor, early ? HIDE_ARMOR : IRON, pose, buffers, light, freeHead, false);
            return;
        }
        var uniform = uniforms.get(job);
        if (uniform != null) draw(gear, uniform, pose, buffers, light, false, false);
        if (freeHead && uniform != null) {
            pose.pushPose();
            getParentModel().head.translateAndRotate(pose);
            hats.render(entity, pose, buffers, light);
            pose.popPose();
        }
    }

    private void draw(HumanoidModel<AbstractResident> model, ResourceLocation texture, PoseStack pose,
                      MultiBufferSource buffers, int light, boolean helmet, boolean leggings) {
        getParentModel().copyPropertiesTo(model);
        model.head.visible = helmet;
        model.hat.visible = false;
        if (model == gear) model.rightArm.visible = model.leftArm.visible = !leggings;
        model.renderToBuffer(pose, buffers.getBuffer(RenderType.armorCutoutNoCull(texture)), light, OverlayTexture.NO_OVERLAY,
                texture == HIDE_ARMOR || texture == HIDE_LEGS ? 0xff96613d : -1);
    }
}
