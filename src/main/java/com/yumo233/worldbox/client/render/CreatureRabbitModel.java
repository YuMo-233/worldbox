package com.yumo233.worldbox.client.render;

import java.util.List;

import com.yumo233.worldbox.entity.CreatureEntity;

import net.minecraft.client.model.AgeableListModel;
import net.minecraft.client.model.geom.ModelPart;

/**
 * 兔子形状的薄模型类（Item 548 最佳实践：模型层与贴图同源配对）。
 *
 * <p>为什么不能直接套四足模型：原版兔层的部件名是 {@code right_haunch} /
 * {@code right_hind_foot} 这一套，而原版四足构造器一进来就取
 * {@code right_hind_leg}——名字对不上抛 {@code NoSuchElementException}。实体渲染器是在
 * 资源重载时被批量构造的，这条异常会把客户端卡死在启动阶段（Item 548 云端 visual
 * 三次超时即此）。原版兔子模型的泛型又绑死在 {@code Rabbit} 上不能直接复用，所以自己
 * 写薄子类。</p>
 *
 * <p>这层只做一件事：把原版兔层烘焙出来的部件按名字取到手（和原版鸡模型同一个套路），
 * 几何、UV、贴图、位姿全部来自原版，一个顶点都没自己造。姿态保持静止，不抄任何
 * PoseStack 变换。</p>
 */
public class CreatureRabbitModel extends AgeableListModel<CreatureEntity> {

    private final ModelPart head;
    private final ModelPart body;
    private final ModelPart rightHindFoot;
    private final ModelPart leftHindFoot;
    private final ModelPart rightHaunch;
    private final ModelPart leftHaunch;
    private final ModelPart rightFrontLeg;
    private final ModelPart leftFrontLeg;

    public CreatureRabbitModel(ModelPart root) {
        this.head = root.getChild("head");
        this.body = root.getChild("body");
        this.rightHindFoot = root.getChild("right_hind_foot");
        this.leftHindFoot = root.getChild("left_hind_foot");
        this.rightHaunch = root.getChild("right_haunch");
        this.leftHaunch = root.getChild("left_haunch");
        this.rightFrontLeg = root.getChild("right_front_leg");
        this.leftFrontLeg = root.getChild("left_front_leg");
    }

    @Override
    protected Iterable<ModelPart> headParts() {
        return List.of(this.head);
    }

    @Override
    protected Iterable<ModelPart> bodyParts() {
        return List.of(this.body, this.rightHindFoot, this.leftHindFoot, this.rightHaunch,
                this.leftHaunch, this.rightFrontLeg, this.leftFrontLeg);
    }

    /** 静止站姿：不抄原版兔子的跑跳动画（原版动画硬绑 {@code Rabbit} 实体状态）。 */
    @Override
    public void setupAnim(CreatureEntity entity, float limbSwing, float limbSwingAmount,
                          float ageInTicks, float netHeadYaw, float headPitch) {
        // 故意不调 super：姿态全部交给原版兔层的默认位姿。
    }
}
