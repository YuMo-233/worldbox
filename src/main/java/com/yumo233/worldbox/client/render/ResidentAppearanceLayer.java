package com.yumo233.worldbox.client.render;

import java.util.EnumMap;
import java.util.Map;

import com.mojang.blaze3d.vertex.PoseStack;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.sim.ResidentAppearance.HairStyle;
import com.yumo233.worldbox.sim.ResidentJob;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;

/** 发层跟随玩家头模，限制在发际线、头顶、两侧和脑后。 */
final class ResidentAppearanceLayer extends RenderLayer<AbstractResident, HumanoidModel<AbstractResident>> {
    private static final Map<HairStyle, ResourceLocation> TEXTURES = new EnumMap<>(HairStyle.class);
    private final ModelPart hair = bakeHair();

    ResidentAppearanceLayer(ResidentMobRenderer renderer) {
        super(renderer);
    }

    private static ModelPart bakeHair() {
        MeshDefinition mesh = new MeshDefinition();
        // 夹在玩家帽层的 0.5 与最贴头的职业帽之间。真正的盔甲占用头槽时不画。
        mesh.getRoot().addOrReplaceChild("hair", CubeListBuilder.create().texOffs(0, 0)
                .addBox(-4, -8, -4, 8, 8, 8, new CubeDeformation(0.52f)), PartPose.ZERO);
        return LayerDefinition.create(mesh, 64, 64).bakeRoot().getChild("hair");
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractResident entity,
                       float stride, float speed, float partial, float age, float yaw, float pitch) {
        if (entity.isInvisible() || entity.getResidentId() <= 0 || entity.getJob() == ResidentJob.WARRIOR
                || !entity.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) return;
        var appearance = entity.getAppearance();
        ResourceLocation texture = TEXTURES.computeIfAbsent(appearance.hairStyle(), ResidentAppearanceLayer::upload);
        pose.pushPose();
        getParentModel().head.translateAndRotate(pose);
        hair.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(texture)), light,
                LivingEntityRenderer.getOverlayCoords(entity, 0), 0xff000000 | appearance.hairColor().rgb());
        pose.popPose();
    }

    private static ResourceLocation upload(HairStyle style) {
        int[] pixels = ResidentHairArt.texture(style);
        DynamicTexture texture = new DynamicTexture(64, 64, false);
        var image = texture.getPixels();
        // 灰度蒙版的 RGB 三通道相同，ARGB 与 NativeImage 的 ABGR 值相同。
        for (int i = 0; i < pixels.length; i++) image.setPixelRGBA(i % 64, i / 64, pixels[i]);
        texture.upload();
        texture.setFilter(false, false);
        return Minecraft.getInstance().getTextureManager().register("worldbox_resident_hair", texture);
    }

    static void releaseTextures() {
        var manager = Minecraft.getInstance().getTextureManager();
        TEXTURES.values().forEach(manager::release);
        TEXTURES.clear();
    }
}
