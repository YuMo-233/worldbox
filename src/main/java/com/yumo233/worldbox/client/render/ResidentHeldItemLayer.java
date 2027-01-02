package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;

import java.util.Map;

/** 职业道具跟随模型手部。实际装备和施工持物仍走原版手持层。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class ResidentHeldItemLayer extends ItemInHandLayer<AbstractResident, HumanoidModel<AbstractResident>> {
    private static final ModelResourceLocation[] DRAWN_BOW = {
            bowModel(0), bowModel(1), bowModel(2)
    };

    private final ItemRenderer items;
    private final ModelManager models;
    private final Map<ResidentJob, ItemStack> props = Map.of(
            ResidentJob.HUNTER, new ItemStack(Items.BOW),
            ResidentJob.FARMER, new ItemStack(Items.IRON_HOE),
            ResidentJob.BUILDER, new ItemStack(Items.BRUSH),
            ResidentJob.WOODCUTTER, new ItemStack(Items.STONE_AXE),
            ResidentJob.MINER, new ItemStack(Items.STONE_PICKAXE),
            ResidentJob.COOK, new ItemStack(Items.IRON_SWORD),
            ResidentJob.MAGE, new ItemStack(Items.BLAZE_ROD),
            ResidentJob.CHILD, new ItemStack(Items.SLIME_BALL),
            ResidentJob.WARRIOR, new ItemStack(Items.IRON_SWORD));
    private final ItemStack ingredient = new ItemStack(Items.CARROT);
    private final ItemStack ration = new ItemStack(Items.BREAD);
    private final Map<AbstractResident.Load, ItemStack> cargo = Map.of(
            AbstractResident.Load.GRAIN, new ItemStack(Items.WHEAT),
            AbstractResident.Load.TIMBER, new ItemStack(Items.OAK_LOG),
            AbstractResident.Load.STONE, new ItemStack(Items.COBBLESTONE),
            AbstractResident.Load.IRON, new ItemStack(Items.RAW_IRON),
            AbstractResident.Load.COAL, new ItemStack(Items.COAL),
            AbstractResident.Load.DIAMOND, new ItemStack(Items.DIAMOND));

    ResidentHeldItemLayer(ResidentMobRenderer parent, EntityRendererProvider.Context context) {
        super(parent, context.getItemInHandRenderer());
        items = context.getItemRenderer();
        models = context.getModelManager();
    }

    @SubscribeEvent
    public static void registerBowModels(ModelEvent.RegisterAdditional event) {
        for (ModelResourceLocation model : DRAWN_BOW) event.register(model);
    }

    private static ModelResourceLocation bowModel(int stage) {
        return ModelResourceLocation.standalone(ResourceLocation.withDefaultNamespace("item/bow_pulling_" + stage));
    }

    @Override
    public void render(PoseStack poses, MultiBufferSource buffers, int light, AbstractResident entity,
                       float stride, float speed, float partial, float age, float yaw, float pitch) {
        if (entity.sleepWeight(age) > 0.05F) return;
        super.render(poses, buffers, light, entity, stride, speed, partial, age, yaw, pitch);
        if (ResidentWorkPose.isBlocked(entity) || !entity.getMainHandItem().isEmpty()) return;

        float workAge = entity.workAge(age);
        float mealAge = entity.mealAge(age);
        var action = entity.getActivity();
        if (action == com.yumo233.worldbox.sim.ResidentActivity.CARRYING) {
            ItemStack load = cargo.get(entity.carriedLoad());
            if (load != null) renderProp(entity, load, entity.getMainArm(), 1F, -1, poses, buffers, light);
            return;
        }
        if (mealAge >= 0 && mealAge < 28) {
            renderProp(entity, ration, entity.getMainArm(), 0.74F, -1, poses, buffers, light);
            return;
        }
        if (action == com.yumo233.worldbox.sim.ResidentActivity.GOING_HOME
                || action == com.yumo233.worldbox.sim.ResidentActivity.FLEEING) return;
        var task = ResidentPlayerModel.task(entity.workAction());
        ResidentJob job = task.active(workAge) ? switch (task) {
            case FARM -> ResidentJob.FARMER;
            case BUILD -> ResidentJob.BUILDER;
            case MINE -> ResidentJob.MINER;
            case CHOP -> ResidentJob.WOODCUTTER;
            default -> entity.getJob();
        } : entity.getJob();
        ItemStack prop = props.get(job);
        if (prop == null) return;
        boolean working = ResidentWorkPose.forJob(job).active(workAge) && speed < 0.65F;
        if (job == ResidentJob.CHILD && !ResidentWorkPose.PLAY.active(workAge)) return;
        int bowFrame = job == ResidentJob.HUNTER && working ? ResidentWorkPose.bowFrame(workAge) : -1;
        float scale = switch (job) {
            case COOK -> 0.55F;
            case CHILD -> 0.78F;
            case MAGE -> 1.18F;
            default -> 1F;
        };

        poses.pushPose();
        if (getParentModel().young) {
            poses.translate(0F, 0.75F, 0F);
            poses.scale(0.5F, 0.5F, 0.5F);
        }
        HumanoidArm mainArm = entity.getMainArm();
        renderProp(entity, prop, mainArm, scale, bowFrame, poses, buffers, light);
        if (job == ResidentJob.COOK && working && entity.getOffhandItem().isEmpty()) {
            renderProp(entity, ingredient, mainArm.getOpposite(), 0.64F, -1, poses, buffers, light);
        }
        poses.popPose();
    }

    private void renderProp(AbstractResident entity, ItemStack prop, HumanoidArm arm, float scale, int bowFrame,
                            PoseStack poses, MultiBufferSource buffers, int light) {
        boolean left = arm == HumanoidArm.LEFT;
        ItemDisplayContext display = left ? ItemDisplayContext.THIRD_PERSON_LEFT_HAND : ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
        if (scale == 1F && bowFrame < 0) {
            renderArmWithItem(entity, prop, display, arm, poses, buffers, light);
            return;
        }

        BakedModel model = bowFrame >= 0 ? models.getModel(DRAWN_BOW[bowFrame]) : null;
        if (model == null || model == models.getMissingModel()) {
            model = items.getModel(prop, entity.level(), entity, entity.getId() + display.ordinal());
        }
        poses.pushPose();
        getParentModel().translateToHand(arm, poses);
        // 对齐原版握点，再缩放道具或替换成对应的拉弦模型。
        poses.mulPose(Axis.XP.rotationDegrees(-90F));
        poses.mulPose(Axis.YP.rotationDegrees(180F));
        poses.translate((left ? -1F : 1F) / 16F, 0.125F, -0.625F);
        poses.scale(scale, scale, scale);
        items.render(prop, display, left, poses, buffers, light, OverlayTexture.NO_OVERLAY, model);
        poses.popPose();
    }
}
