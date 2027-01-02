package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.entity.CreatureProfiles;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 红巾和地图上的队伍一致。手斧只跟随真实挥击，不增加伤害或掉落。 */
final class BanditRenderer extends MobRenderer<CreatureEntity, PlayerModel<CreatureEntity>> {
    BanditRenderer(EntityRendererProvider.Context context) {
        super(context, new BanditModel(context), 0.3F);
        addLayer(new Hatchet(this, context));
    }

    @Override
    public ResourceLocation getTextureLocation(CreatureEntity entity) {
        return CreatureProfiles.BANDIT.texture();
    }

    /** 行军握斧，撤退压低重心。挥击跟随实体的攻击进度，移动本身不会触发斩击。 */
    static final class BanditModel extends PlayerModel<CreatureEntity> {
        BanditModel(EntityRendererProvider.Context context) {
            super(context.bakeLayer(ModelLayers.PLAYER), false);
        }

        @Override
        public void setupAnim(CreatureEntity entity, float stride, float speed, float age, float yaw, float pitch) {
            super.setupAnim(entity, stride, speed, age, yaw, pitch);
            boolean left = entity.getMainArm() == HumanoidArm.LEFT;
            var axe = left ? leftArm : rightArm;
            var free = left ? rightArm : leftArm;
            float side = left ? -1F : 1F;
            float run = Math.clamp(speed, 0F, 1F);
            boolean fleeing = "FLEE".equals(entity.getStateName());
            if (!entity.isPassenger() && !entity.isSwimming() && !entity.isUsingItem()) {
                float wind = windup(attackTime);
                float cut = followThrough(attackTime);
                float guard = fleeing ? 0.12F : 0.72F;
                axe.xRot = axe.xRot * (1F - guard) - guard * 0.98F - wind * 1.78F + cut * 0.38F;
                axe.zRot += side * (0.12F + wind * 0.38F);
                axe.yRot += side * (wind * 0.32F - cut * 0.48F);
                free.xRot -= 0.35F * cut;
                free.zRot -= side * (0.12F + wind * 0.38F);
                body.xRot += (fleeing ? 0.29F : 0.11F) * run + 0.24F * cut;
                body.yRot += side * (wind * 0.28F - cut * 0.33F);
                head.xRot -= (fleeing ? 0.16F : 0.05F) * run;
                hat.copyFrom(head);
                jacket.copyFrom(body);
                rightSleeve.copyFrom(rightArm);
                leftSleeve.copyFrom(leftArm);
            }
        }
    }

    static float windup(float t) {
        return t > 0 && t < 0.48F ? (float) Math.sin(Math.PI * t / 0.48F) : 0F;
    }

    static float followThrough(float t) {
        return t > 0.31F && t < 1 ? (float) Math.sin(Math.PI * (t - 0.31F) / 0.69F) : 0F;
    }

    private static final class Hatchet extends ItemInHandLayer<CreatureEntity, PlayerModel<CreatureEntity>> {
        private final ItemStack axe = new ItemStack(Items.IRON_AXE);

        Hatchet(BanditRenderer parent, EntityRendererProvider.Context context) {
            super(parent, context.getItemInHandRenderer());
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int light, CreatureEntity entity,
                           float stride, float speed, float partial, float age, float yaw, float pitch) {
            super.render(pose, buffers, light, entity, stride, speed, partial, age, yaw, pitch);
            if (!entity.getMainHandItem().isEmpty()) return;
            HumanoidArm arm = entity.getMainArm();
            ItemDisplayContext hand = arm == HumanoidArm.LEFT
                    ? ItemDisplayContext.THIRD_PERSON_LEFT_HAND : ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
            renderArmWithItem(entity, axe, hand, arm, pose, buffers, light);
        }
    }
}
