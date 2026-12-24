package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.CreatureEntity;

import net.minecraft.client.model.ChickenModel;
import net.minecraft.client.model.geom.ModelPart;

/**
 * 蝗虫的薄子类（Item 548 最佳实践：模型层与贴图同源配对）。
 *
 * <p>为什么需要这层：原版 {@code ChickenModel} 的泛型绑死在 {@code Chicken} 上渲染不了我们的
 * 实体类型；但它是按「只认 {@code ModelPart} 根节点」组织的模型，几何形状全部来自原版烘焙层
 * {@code ModelLayers.CHICKEN}，贴图用同一源的 {@code chicken.png} —— 一个顶点、一个 UV 数值
 * 都没有自己造，和 {@link CreatureQuadrupedModel} 对羊 / 狼 / 兔 / 猪的做法是同一条规则。</p>
 *
 * <p>为什么覆写 {@code setupAnim} 但什么都不做：原版鸡的动画（头顶摆动 / 身体抖动）写死了
 * {@code Chicken} 的抖动状态，拿蝗虫实体走那套会强转崩；这里只留一个静止站姿，姿态全部交给
 * 原版模型层的默认位姿，不手抄任何 {@code PoseStack} 变换。</p>
 */
public class CreatureChickenModel extends ChickenModel<CreatureEntity> {

    public CreatureChickenModel(ModelPart root) {
        super(root);
    }

    /** 停用原版鸡的实体专属动画：几何 / 贴图 / 位姿仍全部由原版 {@code CHICKEN} 层给。 */
    @Override
    public void setupAnim(CreatureEntity entity, float limbSwing, float limbSwingAmount,
                          float ageInTicks, float netHeadYaw, float headPitch) {
        // 故意不调用 super：原版鸡动画硬绑 Chicken 的抖动状态，蝗虫实体走那条链会强转崩溃。
    }
}