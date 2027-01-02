package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.CreatureEntity;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.PigModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;

/** 原版专用模型会强转 Wolf、Bee、Rabbit。使用它们的完整烘焙层，动作读取沙盘实体。 */
abstract class WildlifeModel extends HierarchicalModel<CreatureEntity> {
    private final ModelPart root;

    WildlifeModel(ModelPart root) { this.root = root; }
    @Override public ModelPart root() { return root; }

    final ModelPart part(String name) { return root.getChild(name); }

    final void fit(float width, float height, float depth) {
        root.xScale = width;
        root.yScale = height;
        root.zScale = depth;
        root.y = 24 * (1 - height);
    }

    private static float attackMotion(CreatureEntity entity, float age) {
        float phase = Mth.clamp(entity.attackAge(age) / 8.0F, 0.0F, 1.0F);
        return Mth.sin(phase * Mth.PI);
    }

    static final class Wolf extends WildlifeModel {
        Wolf(ModelPart root) {
            super(root);
            part("upper_body").xRot = part("body").xRot = Mth.HALF_PI;
        }

        @Override
        public void setupAnim(CreatureEntity e, float stride, float amount, float age, float yaw, float pitch) {
            float clock = age + (e.getCreatureId() & 63) * 7;
            float gait = Mth.cos(stride * 0.67F) * amount * 1.32F;
            part("right_hind_leg").xRot = part("left_front_leg").xRot = gait;
            part("left_hind_leg").xRot = part("right_front_leg").xRot = -gait;
            ModelPart head = part("head");
            head.yRot = yaw * Mth.DEG_TO_RAD;
            float bite = attackMotion(e, age);
            head.xRot = pitch * Mth.DEG_TO_RAD + 0.05F * Mth.sin(clock * 0.12F) + bite * 0.48F;
            part("upper_body").xRot = Mth.HALF_PI + bite * 0.22F;
            head.zRot = Math.max(0, Mth.sin(clock * 0.064F) - 0.82F) * (1 - amount);
            ModelPart tail = part("tail");
            tail.xRot = "FLEE".equals(e.getStateName()) ? 0.18F : 0.86F + amount * 0.65F;
            tail.yRot = Mth.sin(clock * 0.24F + stride * 0.45F) * (0.25F + 0.22F * amount);
        }
    }

    static final class Boar extends PigModel<CreatureEntity> {
        Boar(ModelPart root) {
            super(root);
        }

        @Override
        public void setupAnim(CreatureEntity e, float stride, float amount, float age, float yaw, float pitch) {
            super.setupAnim(e, stride, amount, age, yaw, pitch);
            head.xRot += attackMotion(e, age) * 0.58F;
        }
    }

    static final class Rat extends WildlifeModel {
        Rat(ModelPart root) {
            super(root);
            fit(0.52F, 0.44F, 0.62F);
            for (String side : new String[]{"left_ear", "right_ear"}) {
                part(side).yScale = 0.55F;
                part(side).xScale = 1.25F;
            }
            part("tail").xScale = 0.45F;
            part("tail").yScale = 0.45F;
            part("tail").zScale = 2.8F;
        }

        @Override
        public void setupAnim(CreatureEntity e, float stride, float amount, float age, float yaw, float pitch) {
            float gait = Mth.sin(stride * 1.45F) * amount * 0.52F;
            float sniff = Mth.sin((age + (e.getCreatureId() & 31)) * 0.68F) * 0.08F;
            part("head").xRot = part("nose").xRot = pitch * Mth.DEG_TO_RAD + sniff;
            part("head").yRot = part("nose").yRot = yaw * Mth.DEG_TO_RAD;
            part("left_ear").yRot = part("head").yRot + 0.38F;
            part("right_ear").yRot = part("head").yRot - 0.38F;
            part("left_ear").xRot = part("right_ear").xRot = part("head").xRot - 0.16F;
            part("left_front_leg").xRot = gait - 0.22F;
            part("right_front_leg").xRot = -gait - 0.22F;
            part("right_haunch").xRot = gait - 0.37F;
            part("left_haunch").xRot = -gait - 0.37F;
            part("right_hind_foot").xRot = gait;
            part("left_hind_foot").xRot = -gait;
            part("tail").yRot = gait * 0.6F + sniff;
        }
    }

    static final class Locust extends WildlifeModel {
        private final ModelPart body;

        Locust(ModelPart root) {
            super(root);
            fit(0.54F, 0.55F, 0.76F);
            body = part("bone");
            body.getChild("body").getChild("stinger").visible = false;
        }

        @Override
        public void setupAnim(CreatureEntity e, float stride, float amount, float age, float yaw, float pitch) {
            float clock = age + (e.getCreatureId() & 63) * 3.2F;
            float lift = Mth.clamp(amount * 2 + (e.onGround() ? 0 : 1), 0, 1);
            body.y = 18 - lift * (5 + Mth.sin(clock * 0.31F));
            body.xRot = lift * 0.16F + pitch * 0.008F;
            body.yRot = yaw * 0.009F;
            float flap = 0.12F + Mth.sin(clock * 2.34F) * (0.12F + lift * 0.9F);
            body.getChild("right_wing").zRot = flap;
            body.getChild("left_wing").zRot = -flap;
            body.getChild("back_legs").xRot = -0.3F + lift * 0.85F;
        }
    }
}
