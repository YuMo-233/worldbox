package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.CreatureEntity;

import net.minecraft.client.model.QuadrupedModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;

/** 羊毛与本体共享相位，按实体编号错开低头动作。 */
final class CreatureQuadrupedModel extends QuadrupedModel<CreatureEntity> {
    private final float headHeight;
    CreatureQuadrupedModel(ModelPart root) {
        super(root, false, 8, 4, 2, 2, 24);
        headHeight = head.y;
    }

    @Override
    public void setupAnim(CreatureEntity entity, float stride, float amount, float age, float yaw, float pitch) {
        super.setupAnim(entity, stride, amount, age, yaw, pitch);
        float phase = (age + 31 * (entity.getCreatureId() & 255)) % 172;
        float graze = Mth.clamp(Math.min(phase, 54 - phase) / 10, 0, 1) * (1 - Mth.clamp(amount * 3, 0, 1));
        if (!entity.onGround() || "FLEE".equals(entity.getStateName())) graze = 0;
        // 猪骨架比羊的头更低，沿用各自烘焙的基准高度，羊毛也与本体一起低头。
        float idle = 1 - Mth.clamp(amount, 0, 1);
        float breath = Mth.sin(phase * 0.11F) * 0.14F * idle;
        head.y = headHeight + graze * Math.min(8, 15 - headHeight) + breath;
        head.yRot *= 1 - graze * 0.70F;
        head.zRot = Mth.sin(phase * 0.19F) * 0.035F * idle;
        head.xRot = Mth.lerp(graze, head.xRot, 0.62F + 0.12F * Mth.sin(phase * 0.55F));
    }
}
