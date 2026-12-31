package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.AbstractResident;

import net.minecraft.client.model.AnimationUtils;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;

/**
 * 居民的人形模型：{@code HumanoidModel<AbstractResident>} + 一张 {@link RaceProfile} 表给的姿态开关。
 *
 * <p>为什么不继承 {@code ZombieModel} / {@code AbstractZombieModel}：它们的泛型界限是
 * {@code Zombie} / {@code Monster}，而 {@link AbstractResident} 直接挂在 {@code PathfinderMob} 下
 * （Java 单继承的必然结果），套不上；{@code HumanoidModel} 只要求 {@code LivingEntity}，
 * 正好能复用原版僵尸 / 骷髅 / 玩家的模型几何与贴图，手臂姿态自己调
 * {@link AnimationUtils#animateZombieArms} 就够了。</p>
 */
public class ResidentHumanoidModel extends HumanoidModel<AbstractResident> {

    /** 僵尸族：手臂前伸。骷髅 / 人类为 false，走 {@code HumanoidModel} 的默认站姿。 */
    private final boolean zombieArms;

    public ResidentHumanoidModel(ModelPart root, boolean zombieArms) {
        super(root);
        this.zombieArms = zombieArms;
    }

    @Override
    public void setupAnim(AbstractResident entity, float limbSwing, float limbSwingAmount,
                          float ageInTicks, float netHeadYaw, float headPitch) {
        super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
        if (this.zombieArms) {
            AnimationUtils.animateZombieArms(this.leftArm, this.rightArm, entity.isAggressive(),
                    this.attackTime, ageInTicks);
        }
        ResidentPlayerModel.gesture(this, entity, limbSwing, limbSwingAmount, ageInTicks);
    }
}
