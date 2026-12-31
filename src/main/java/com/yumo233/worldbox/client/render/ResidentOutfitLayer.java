package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 保留玩家皮肤，用居民当前姿态绘制衣装、职业服或礼服。 */
final class ResidentOutfitLayer extends RenderLayer<AbstractResident, HumanoidModel<AbstractResident>> {
    private static final Fabric[] FABRICS = {fabric("hide"), fabric("linen"), fabric("wool"), fabric("brocade")};
    private static final Map<ResidentJob, Uniform> UNIFORMS = uniforms();
    private static final ResourceLocation[] CRESTS = {
            texture("crest/chevron"), texture("crest/cross"), texture("crest/lozenge"), texture("crest/waves")
    };
    private static final ResourceLocation IRON = armorTexture("iron", 1);
    private static final ResourceLocation GREAVES = armorTexture("iron", 2);
    private static final ResourceLocation HIDE_ARMOR = armorTexture("leather", 1);
    private static final ResourceLocation HIDE_LEGS = armorTexture("leather", 2);
    private static final int LEATHER_DYE = 0xff96613d;

    private final FittedLayers regular = new FittedLayers(false);
    private final FittedLayers slim = new FittedLayers(true);
    private final HumanoidModel<AbstractResident> trim = layer(0.68F, false);
    private final HumanoidModel<AbstractResident> tabard = layer(0.82F, false);
    private final HumanoidModel<AbstractResident> armorLegs = layer(0.75F, false);
    private final HumanoidModel<AbstractResident> armor = layer(1.0F, false);
    private final HumanoidModel<AbstractResident> armorCrest = layer(1.06F, false);
    private final ResidentHeadwear hats = new ResidentHeadwear();

    ResidentOutfitLayer(ResidentMobRenderer parent) {
        super(parent);
    }

    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "textures/entity/outfit/" + name + ".png");
    }

    private static ResourceLocation armorTexture(String material, int layer) {
        return ResourceLocation.withDefaultNamespace("textures/models/armor/" + material + "_layer_" + layer + ".png");
    }

    private static Fabric fabric(String name) {
        return new Fabric(texture(name), texture("slim/" + name));
    }

    private static Map<ResidentJob, Uniform> uniforms() {
        var uniforms = new EnumMap<ResidentJob, Uniform>(ResidentJob.class);
        for (ResidentJob job : List.of(ResidentJob.HUNTER, ResidentJob.FARMER, ResidentJob.BUILDER,
                ResidentJob.WOODCUTTER, ResidentJob.MINER, ResidentJob.COOK, ResidentJob.MAGE)) {
            String name = job.name().toLowerCase(Locale.ROOT);
            uniforms.put(job, new Uniform(fabric(name),
                    new Fabric(texture("advanced/" + name), texture("advanced/slim/" + name))));
        }
        return uniforms;
    }

    static HumanoidModel<AbstractResident> layer(float padding, boolean slim) {
        var deformation = new CubeDeformation(padding);
        var mesh = HumanoidModel.createMesh(deformation, 0);
        if (slim) {
            // 沿用衣装的镜像左臂 UV，同时按原版细臂的内侧锚点和宽度裁剪。
            mesh.getRoot().addOrReplaceChild("right_arm", CubeListBuilder.create().texOffs(40, 16)
                    .addBox(-2, -2, -2, 3, 12, 4, deformation), PartPose.offset(-5, 2.5F, 0));
            mesh.getRoot().addOrReplaceChild("left_arm", CubeListBuilder.create().texOffs(40, 16).mirror()
                    .addBox(-1, -2, -2, 3, 12, 4, deformation), PartPose.offset(5, 2.5F, 0));
        }
        return new HumanoidModel<>(LayerDefinition.create(mesh, 64, 32).bakeRoot());
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractResident entity,
                       float stride, float speed, float partial, float age, float yaw, float pitch) {
        if (entity.isInvisible() || entity.getResidentId() <= 0) return;

        var parent = getParentModel();
        // 取这一帧实际已经选中的模型，避免衣袖和异步加载后的皮肤分开切换。
        boolean narrow = parent.rightArm.getInitialPose().y == 2.5F;
        var layers = narrow ? slim : regular;
        ResidentJob job = entity.getJob();
        ResidentDuty duty = entity.getDuty();
        int tier = entity.getCivilizationTier();
        DressClass dress = dressClass(duty, job, tier, entity.getResidentId());
        var heraldry = heraldry(entity.getCityId());
        boolean freeHead = entity.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
        boolean freeChest = entity.getItemBySlot(EquipmentSlot.CHEST).isEmpty();
        boolean freeLegs = entity.getItemBySlot(EquipmentSlot.LEGS).isEmpty();

        if (freeChest || freeLegs) {
            draw(layers.clothes(), FABRICS[fabricTier(dress, job, tier) - 1].forArms(narrow), pose, buffers, light,
                    false, freeChest, freeLegs, dress == DressClass.POOR ? 0xffc6b8a7 : -1);
        }
        if (job == ResidentJob.WARRIOR) {
            boolean early = tier == 1;
            int dye = early ? LEATHER_DYE : -1;
            boolean freeFeet = entity.getItemBySlot(EquipmentSlot.FEET).isEmpty();
            if (freeLegs) draw(armorLegs, early ? HIDE_LEGS : GREAVES, pose, buffers, light, false, false, true, dye);
            if (freeHead || freeChest || freeFeet) {
                draw(armor, early ? HIDE_ARMOR : IRON, pose, buffers, light, freeHead, freeChest, freeFeet, dye);
            }
            if (freeChest && heraldry != null) drawCrest(armorCrest, heraldry, pose, buffers, light);
            return;
        }

        if (freeChest) {
            if (dress.trim != null) draw(trim, dress.trim, pose, buffers, light, false, true, false, -1);
            Uniform uniform = UNIFORMS.get(job);
            if (uniform != null) {
                Fabric workwear = advancedWorkwear(tier) ? uniform.advanced() : uniform.standard();
                draw(layers.workwear(), workwear.forArms(narrow), pose, buffers, light, false, true, false, -1);
            }
            if (heraldry != null && job != ResidentJob.CHILD) drawCrest(tabard, heraldry, pose, buffers, light);
        }
        if (freeHead && ResidentHeadwear.hasHeadwear(duty, job)) {
            pose.pushPose();
            parent.head.translateAndRotate(pose);
            hats.render(entity, pose, buffers, light, heraldry == null ? -1 : heraldry.color());
            pose.popPose();
        }
    }

    private static Heraldry heraldry(int cityId) {
        var snapshot = SimClientState.snapshot();
        if (snapshot == null) return null;
        var city = snapshot.city(cityId);
        if (city == null) return null;
        var polity = snapshot.polity(city.polityId());
        return polity == null ? null : new Heraldry(crestIndex(polity.id()), crestDye(polity.colorArgb()));
    }

    private void drawCrest(HumanoidModel<AbstractResident> layer, Heraldry heraldry, PoseStack pose,
                           MultiBufferSource buffers, int light) {
        draw(layer, CRESTS[heraldry.motif()], pose, buffers, light, false, true, false, heraldry.color());
    }

    private void draw(HumanoidModel<AbstractResident> model, ResourceLocation texture, PoseStack pose,
                      MultiBufferSource buffers, int light, boolean head, boolean chest, boolean legs, int tint) {
        getParentModel().copyPropertiesTo(model);
        model.head.visible = head;
        model.hat.visible = false;
        model.body.visible = model.rightArm.visible = model.leftArm.visible = chest;
        model.rightLeg.visible = model.leftLeg.visible = legs;
        model.renderToBuffer(pose, buffers.getBuffer(RenderType.armorCutoutNoCull(texture)), light,
                OverlayTexture.NO_OVERLAY, tint);
    }

    static DressClass dressClass(ResidentDuty duty, ResidentJob job, int tier, int residentId) {
        return switch (duty) {
            case KING -> DressClass.ROYAL;
            case LEADER -> DressClass.NOBLE;
            case SOLDIER -> DressClass.COMMON;
            case CITIZEN -> citizenDress(job, tier, residentId);
        };
    }

    private static DressClass citizenDress(ResidentJob job, int tier, int residentId) {
        if (job == ResidentJob.CHILD || tier < 2) return DressClass.COMMON;
        // 跨帧、迁居和读档保持人口分档稳定，城级只决定较好的织料何时普及。
        int percentile = ((residentId * 0x9e3779b9) >>> 16) % 100;
        if (percentile < 30) return DressClass.POOR;
        return percentile >= (tier == 2 ? 88 : 72) ? DressClass.PROSPEROUS : DressClass.COMMON;
    }

    static int fabricTier(DressClass dress, ResidentJob job, int tier) {
        int era = Math.clamp(tier, 1, FABRICS.length);
        if (job == ResidentJob.CHILD) return Math.min(era, 2);
        return switch (dress) {
            case POOR -> Math.max(1, era - 1);
            case COMMON -> Math.min(era, 3);
            case PROSPEROUS -> Math.min(FABRICS.length, era + 1);
            case NOBLE -> Math.max(3, era);
            case ROYAL -> FABRICS.length;
        };
    }

    static boolean advancedWorkwear(int tier) {
        return tier >= 3;
    }

    static int crestIndex(int polityId) {
        return Math.floorMod(polityId - 1, CRESTS.length);
    }

    static int crestDye(int argb) {
        // 加少量暖白，深色王国也能在暗皮甲和深布上读出纹样。
        int red = (3 * (argb >> 16 & 255) + 255) / 4;
        int green = (3 * (argb >> 8 & 255) + 240) / 4;
        int blue = (3 * (argb & 255) + 206) / 4;
        return 0xff000000 | red << 16 | green << 8 | blue;
    }

    enum DressClass {
        POOR("patches"), COMMON(null), PROSPEROUS("vest"), NOBLE("mantle"), ROYAL("surcoat");

        private final ResourceLocation trim;

        DressClass(String trim) {
            this.trim = trim == null ? null : texture("status/" + trim);
        }
    }

    private record Fabric(ResourceLocation regular, ResourceLocation slim) {
        ResourceLocation forArms(boolean narrow) {
            return narrow ? slim : regular;
        }
    }

    private record Uniform(Fabric standard, Fabric advanced) {}

    private record FittedLayers(HumanoidModel<AbstractResident> clothes, HumanoidModel<AbstractResident> workwear) {
        FittedLayers(boolean slim) {
            this(layer(0.56F, slim), layer(0.75F, slim));
        }
    }

    private record Heraldry(int motif, int color) {}
}
