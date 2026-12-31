package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;

/** 居民职业帽饰和冠饰，挂在已经应用姿态的原版玩家头部上。 */
public final class ResidentHeadwear {

    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(
            WorldBoxMod.MODID, "textures/entity/resident/headwear.png");
    private static final int TEXTURE_SIZE = 128;
    private static final int SWATCH_WIDTH = 64;
    private static final int SWATCH_HEIGHT = 16;
    private static final String LAMP_LENS = "lamp_lens";
    private static final String CROWN = "crown";
    private static final String DIADEM = "diadem";
    private static final String CROWN_JEWELS = "crown_jewels";
    private static final String DIADEM_JEWELS = "diadem_jewels";

    // 每行两种材质，每格多留一圈像素，按原版盒体的 UV 布局取色。
    private enum Material {
        CUFF, WHITE_CLOTH, VIOLET, PLUM, STRAW, STRAW_EDGE, HONEY_LEATHER, SLATE,
        BRASS, LAMP_GLASS, TERRACOTTA, WINE_CLOTH, PINE_CLOTH, FEATHER, QUILL, DARK_LEATHER
    }

    private static final ModelPart MODEL = bakeModel();

    public ResidentHeadwear() {}

    /** 空头槽时可显示的装饰，士兵头盔由服装层和护甲同时绘制。 */
    public static boolean hasHeadwear(ResidentDuty duty, ResidentJob job) {
        return duty != ResidentDuty.CITIZEN || job == ResidentJob.WARRIOR || MODEL.hasChild(job.name());
    }

    public void render(AbstractResident entity, PoseStack pose, MultiBufferSource buffers, int light) {
        render(entity, pose, buffers, light, -1);
    }

    void render(AbstractResident entity, PoseStack pose, MultiBufferSource buffers, int light, int jewelColor) {
        ResidentJob job = entity.getJob();
        String partName = switch (entity.getDuty()) {
            case KING -> CROWN;
            case LEADER -> DIADEM;
            default -> job.name();
        };
        if (!MODEL.hasChild(partName)) {
            return;
        }

        VertexConsumer vertices = buffers.getBuffer(RenderType.entityCutout(TEXTURE));
        MODEL.getChild(partName).render(pose, vertices, light, OverlayTexture.NO_OVERLAY);
        if (partName.equals(CROWN) || partName.equals(DIADEM)) {
            String jewels = partName.equals(CROWN) ? CROWN_JEWELS : DIADEM_JEWELS;
            MODEL.getChild(jewels).render(pose, vertices, light, OverlayTexture.NO_OVERLAY, jewelColor);
        } else if (job == ResidentJob.MINER) {
            MODEL.getChild(LAMP_LENS).render(pose, vertices, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        }
    }

    private static ModelPart bakeModel() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        cook(root);
        mage(root);
        farmer(root);
        miner(root);
        builder(root);
        hunter(root);
        woodcutter(root);
        diadem(root);
        crown(root);
        return LayerDefinition.create(mesh, TEXTURE_SIZE, TEXTURE_SIZE).bakeRoot();
    }

    // 原版头顶 y = -8，皮肤外层再向外 0.5 像素，前脸朝负 z。
    private static void cook(PartDefinition root) {
        CubeListBuilder cubes = CubeListBuilder.create();
        box(cubes, Material.CUFF, 0, -9.45F, 0, 9.3F, 2.25F, 9.3F);
        box(cubes, Material.WHITE_CLOTH, 0, -12.6F, 0, 10.4F, 3.3F, 10.0F);
        box(cubes, Material.WHITE_CLOTH, 0, -13.5F, 0, 9.3F, 0.95F, 8.9F);
        // 帽身前后各压出两道布褶。
        box(cubes, Material.WHITE_CLOTH, -2.75F, -12.4F, -4.98F, 1.7F, 2.9F, 0.65F);
        box(cubes, Material.WHITE_CLOTH, 2.75F, -12.4F, -4.98F, 1.7F, 2.9F, 0.65F);
        box(cubes, Material.WHITE_CLOTH, -2.75F, -12.4F, 4.98F, 1.7F, 2.9F, 0.65F);
        box(cubes, Material.WHITE_CLOTH, 2.75F, -12.4F, 4.98F, 1.7F, 2.9F, 0.65F);
        root.addOrReplaceChild(ResidentJob.COOK.name(), cubes, PartPose.ZERO);
    }

    private static void mage(PartDefinition root) {
        CubeListBuilder cubes = CubeListBuilder.create();
        brim(cubes, Material.PLUM, -9.45F, 13.6F, 12.5F, 1.1F);
        box(cubes, Material.PLUM, 0, -10.75F, 0, 9.6F, 1.4F, 9.4F);
        box(cubes, Material.VIOLET, 0, -13.2F, 0.25F, 8.55F, 2.55F, 8.35F);
        box(cubes, Material.VIOLET, 0.25F, -15.4F, 0.9F, 6.6F, 2.3F, 6.3F);
        box(cubes, Material.VIOLET, 1.0F, -17.4F, 1.55F, 4.45F, 2.1F, 4.1F);
        box(cubes, Material.VIOLET, 1.7F, -19.0F, 1.95F, 2.6F, 1.7F, 2.5F);
        box(cubes, Material.VIOLET, 2.25F, -20F, 2.15F, 1.2F, 1.1F, 1.25F);
        box(cubes, Material.BRASS, 0, -10.85F, -4.73F, 2.25F, 1.5F, 0.45F);
        box(cubes, Material.PLUM, 0, -10.45F, -4.97F, 1.25F, 0.7F, 0.14F);
        root.addOrReplaceChild(ResidentJob.MAGE.name(), cubes, PartPose.ZERO);
    }

    private static void farmer(PartDefinition root) {
        CubeListBuilder cubes = CubeListBuilder.create();
        brim(cubes, Material.STRAW_EDGE, -8.9F, 13.8F, 13.1F, 1.1F);
        brim(cubes, Material.STRAW, -8.1F, 12.9F, 12.2F, 0.5F);
        box(cubes, Material.HONEY_LEATHER, 0, -9.9F, 0, 9.55F, 1.1F, 9.5F);
        box(cubes, Material.STRAW, 0, -11.15F, 0, 9.15F, 1.4F, 9.05F);
        box(cubes, Material.STRAW, 0, -11.9F, 0, 8.0F, 0.8F, 7.9F);
        root.addOrReplaceChild(ResidentJob.FARMER.name(), cubes, PartPose.ZERO);
    }

    private static void miner(PartDefinition root) {
        CubeListBuilder cubes = CubeListBuilder.create();
        box(cubes, Material.DARK_LEATHER, 0, -8.45F, 0, 9.45F, 1.75F, 9.45F);
        box(cubes, Material.SLATE, 0, -9.5F, 0, 9.2F, 1.3F, 9.2F);
        box(cubes, Material.SLATE, 0, -9.85F, 0.2F, 8.25F, 0.6F, 8.1F);
        box(cubes, Material.BRASS, 0, -8.85F, -5.1F, 3.65F, 2.65F, 1.6F);
        root.addOrReplaceChild(ResidentJob.MINER.name(), cubes, PartPose.ZERO);

        CubeListBuilder lens = CubeListBuilder.create();
        box(lens, Material.LAMP_GLASS, 0, -8.4F, -5.96F, 2.65F, 1.75F, 0.32F);
        root.addOrReplaceChild(LAMP_LENS, lens, PartPose.ZERO);
    }

    private static void builder(PartDefinition root) {
        CubeListBuilder cubes = CubeListBuilder.create();
        box(cubes, Material.WINE_CLOTH, 0, -7.05F, 0, 9.3F, 0.7F, 9.3F);
        box(cubes, Material.TERRACOTTA, 0, -8.75F, 0, 9.2F, 1.85F, 9.2F);
        box(cubes, Material.TERRACOTTA, 0, -8.9F, 4.85F, 2.5F, 1.8F, 1.0F);
        PartDefinition wrap = root.addOrReplaceChild(ResidentJob.BUILDER.name(), cubes, PartPose.ZERO);

        CubeListBuilder longTail = CubeListBuilder.create();
        box(longTail, Material.TERRACOTTA, 0, 0, 0, 1.15F, 3.6F, 0.48F);
        wrap.addOrReplaceChild("long_tail", longTail, PartPose.offsetAndRotation(-0.45F, -7.85F, 5.1F, 0.1F, 0, 0.43F));
        CubeListBuilder shortTail = CubeListBuilder.create();
        box(shortTail, Material.WINE_CLOTH, 0, 0, 0, 1.25F, 2.5F, 0.5F);
        wrap.addOrReplaceChild("short_tail", shortTail, PartPose.offsetAndRotation(0.45F, -7.8F, 4.95F, 0.16F, 0, -0.62F));
    }

    private static void hunter(PartDefinition root) {
        CubeListBuilder cubes = CubeListBuilder.create();
        box(cubes, Material.DARK_LEATHER, 0, -7.0F, 0, 9.25F, 0.55F, 9.25F);
        box(cubes, Material.PINE_CLOTH, 0, -8.65F, 0, 9.3F, 1.75F, 9.3F);
        box(cubes, Material.HONEY_LEATHER, 3.95F, -8.85F, -2.5F, 1.6F, 1.5F, 1.45F);
        PartDefinition band = root.addOrReplaceChild(ResidentJob.HUNTER.name(), cubes, PartPose.ZERO);

        CubeListBuilder feather = CubeListBuilder.create();
        box(feather, Material.QUILL, 0, -4.4F, 0, 0.45F, 4.6F, 0.6F);
        box(feather, Material.FEATHER, 0.12F, -4.95F, 0.08F, 1.9F, 3.1F, 0.65F);
        box(feather, Material.FEATHER, 0.32F, -5.85F, 0.08F, 1.2F, 0.95F, 0.62F);
        box(feather, Material.QUILL, -0.62F, -3.85F, 0.08F, 0.6F, 1.4F, 0.6F);
        band.addOrReplaceChild("feather", feather, PartPose.offsetAndRotation(4.1F, -8.0F, -2.6F, -0.24F, 0.48F, 0.37F));
    }

    private static void woodcutter(PartDefinition root) {
        CubeListBuilder cubes = CubeListBuilder.create();
        box(cubes, Material.DARK_LEATHER, 0, -8.4F, 0, 9.3F, 1.65F, 9.3F);
        box(cubes, Material.WINE_CLOTH, 0, -9.8F, 0.2F, 9.4F, 1.6F, 9.25F);
        box(cubes, Material.WINE_CLOTH, 0, -10.45F, 0.25F, 8.35F, 0.8F, 8.05F);
        box(cubes, Material.WINE_CLOTH, 0, -7.95F, -4.75F, 7.6F, 0.85F, 2.3F);
        box(cubes, Material.DARK_LEATHER, -4.46F, -7.15F, 1.25F, 0.66F, 2.0F, 3.65F);
        box(cubes, Material.DARK_LEATHER, 4.46F, -7.15F, 1.25F, 0.66F, 2.0F, 3.65F);
        root.addOrReplaceChild(ResidentJob.WOODCUTTER.name(), cubes, PartPose.ZERO);
    }

    private static void diadem(PartDefinition root) {
        CubeListBuilder cubes = CubeListBuilder.create();
        box(cubes, Material.SLATE, 0, -8.15F, 0, 9.55F, 0.95F, 9.55F);
        box(cubes, Material.BRASS, 0, -8.21F, -4.8F, 7.8F, 0.48F, 0.35F);
        box(cubes, Material.BRASS, 0, -8.82F, -4.96F, 2.35F, 1.6F, 0.54F);
        root.addOrReplaceChild(DIADEM, cubes, PartPose.ZERO);

        CubeListBuilder jewel = CubeListBuilder.create();
        box(jewel, Material.WHITE_CLOTH, 0, -8.5F, -5.29F, 1.04F, 0.85F, 0.25F);
        root.addOrReplaceChild(DIADEM_JEWELS, jewel, PartPose.ZERO);
    }

    private static void crown(PartDefinition root) {
        CubeListBuilder cubes = CubeListBuilder.create();
        box(cubes, Material.BRASS, 0, -8.7F, 0, 9.75F, 1.25F, 9.75F);
        box(cubes, Material.WINE_CLOTH, 0, -9.08F, 0, 9.3F, 0.48F, 9.3F);
        box(cubes, Material.BRASS, 0, -10.85F, -4.62F, 2.6F, 2.5F, 1.0F);
        box(cubes, Material.BRASS, 0, -11.58F, -4.62F, 1.3F, 0.8F, 0.95F);
        box(cubes, Material.BRASS, 0, -10.45F, 4.62F, 2.25F, 2.05F, 1.0F);
        for (int side : new int[] {-1, 1}) {
            box(cubes, Material.BRASS, side * 4.62F, -10.45F, 0, 1.0F, 2.05F, 2.25F);
            box(cubes, Material.BRASS, side * 3.65F, -10.25F, -3.95F, 1.72F, 1.92F, 1.72F);
            box(cubes, Material.BRASS, side * 3.65F, -10.18F, 3.95F, 1.72F, 1.85F, 1.72F);
        }
        root.addOrReplaceChild(CROWN, cubes, PartPose.ZERO);

        CubeListBuilder jewels = CubeListBuilder.create();
        box(jewels, Material.WHITE_CLOTH, 0, -10.28F, -5.19F, 1.5F, 1.32F, 0.3F);
        box(jewels, Material.WHITE_CLOTH, -2.65F, -8.46F, -4.98F, 0.76F, 0.64F, 0.28F);
        box(jewels, Material.WHITE_CLOTH, 2.65F, -8.46F, -4.98F, 0.76F, 0.64F, 0.28F);
        root.addOrReplaceChild(CROWN_JEWELS, jewels, PartPose.ZERO);
    }

    private static void brim(CubeListBuilder cubes, Material material, float top, float width, float depth, float height) {
        float corner = 1.2F;
        float centerWidth = width - 2 * corner;
        float sideOffset = (width - corner) / 2;
        box(cubes, material, 0, top, 0, centerWidth, height, depth);
        box(cubes, material, -sideOffset, top, 0, corner, height, depth - 2 * corner);
        box(cubes, material, sideOffset, top, 0, corner, height, depth - 2 * corner);
    }

    private static void box(CubeListBuilder cubes, Material material, float x, float y, float z,
                            float width, float height, float depth) {
        int slot = material.ordinal();
        cubes.texOffs(slot % 2 * SWATCH_WIDTH + 1, slot / 2 * SWATCH_HEIGHT + 1)
                .addBox(x - width / 2, y, z - depth / 2, width, height, depth);
    }
}
