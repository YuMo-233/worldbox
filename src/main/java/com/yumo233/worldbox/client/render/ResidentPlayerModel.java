package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;

/** 保留原版步态、皮肤 UV 和盔甲姿势，只叠加身体重心与真正发生的动作。 */
final class ResidentPlayerModel extends PlayerModel<AbstractResident> {
    ResidentPlayerModel(ModelPart root, boolean slim) { super(root, slim); }

    @Override public void setupAnim(AbstractResident e, float stride, float speed, float age, float yaw, float pitch) {
        super.setupAnim(e, stride, speed, age, yaw, pitch);
        gesture(this, e, stride, speed, age);
        rightSleeve.copyFrom(rightArm);
        leftSleeve.copyFrom(leftArm);
        jacket.copyFrom(body);
        rightPants.copyFrom(rightLeg);
        leftPants.copyFrom(leftLeg);
    }

    static void gesture(HumanoidModel<AbstractResident> pose, AbstractResident e, float stride, float speed, float age) {
        pose.body.zRot = 0;
        if (ResidentWorkPose.isBlocked(e)) return;
        float walk = Mth.clamp(speed, 0, 1);
        float clock = age + (e.getResidentId() & 31) * 4.7F;
        float sleep = e.sleepWeight(age);
        if (sleep > 0) {
            doze(pose, sleep, clock);
            return;
        }
        float meal = envelope(e.mealAge(age), 28) * (1 - walk);
        float chew = Mth.sin(clock * 0.94F) * meal;
        float workAge = e.workAge(age);
        ResidentActivity activity = e.getActivity();
        ResidentWorkPose work = ResidentWorkPose.NONE;
        if (workAge >= 0 && workAge < ResidentWorkPose.MAX_TICKS && activity != ResidentActivity.FISHING) {
            work = task(e.workAction());
            if (work == ResidentWorkPose.NONE) {
                work = ResidentWorkPose.forTask(activityJob(activity, e.getJob()), e.getMainHandItem());
            }
        }
        if (activity == ResidentActivity.FIGHTING) {
            // 不覆盖原版真实出剑。未挥击时收臂护胸，随脚步前倾。
            if (!e.swinging && !e.getMainHandItem().isEmpty()) {
                ModelPart hand = e.getMainArm() == HumanoidArm.LEFT ? pose.leftArm : pose.rightArm;
                hand.xRot = hand.xRot * 0.24F - 1.07F;
                pose.body.xRot += 0.11F * walk;
            }
            return;
        }
        if (e.swinging && !work.active(workAge)) return;

        pose.body.zRot = Mth.sin(stride * 0.6662F) * walk * 0.045F;
        pose.body.xRot += walk * 0.08F;
        pose.head.xRot += 0.012F * Mth.sin(clock * 0.10F) * (1 - walk)
                + 0.24F * meal + 0.045F * chew;
        boolean left = e.getMainArm() == HumanoidArm.LEFT;
        ModelPart main = left ? pose.leftArm : pose.rightArm;
        ModelPart off = left ? pose.rightArm : pose.leftArm;
        float side = left ? -1F : 1F;
        if (activity == ResidentActivity.CARRYING) {
            float rise = Mth.cos(stride * 1.3324F) * 0.05F * walk;
            main.xRot = -1.14F + rise;
            off.xRot = -1.09F + rise;
            main.yRot = -side * 0.45F;
            off.yRot = side * 0.45F;
            pose.body.xRot += 0.12F;
            pose.hat.copyFrom(pose.head);
            return;
        }
        main.xRot -= meal * 1.93F + chew * 0.07F;
        main.yRot -= side * 0.52F * meal;
        off.xRot -= 0.72F * meal;
        off.yRot += side * 0.30F * meal;
        work.apply(pose, main, off, side, workAge, walk, meal);
        pose.hat.copyFrom(pose.head);
    }

    // 短事件定挥动时机，持续活动让临时换岗者在挥动间隙和刚进入近景时也拿对工具。
    static ResidentJob taskJob(ResidentJob usual, ResidentActivity activity, ResidentActivity event, float age) {
        if (activity == ResidentActivity.FISHING) return ResidentJob.NONE; // 浅水徒手抓鱼
        return activityJob(task(event).active(age) ? event : activity, usual);
    }

    static ResidentWorkPose task(ResidentActivity action) {
        return ResidentWorkPose.forJob(activityJob(action, ResidentJob.NONE));
    }

    private static ResidentJob activityJob(ResidentActivity action, ResidentJob usual) {
        return switch (action) {
            case HUNTING -> ResidentJob.HUNTER;
            case FARMING -> ResidentJob.FARMER;
            case MINING -> ResidentJob.MINER;
            case WOODCUTTING -> ResidentJob.WOODCUTTER;
            case BUILDING -> ResidentJob.BUILDER;
            default -> usual;
        };
    }

    static void doze(HumanoidModel<?> pose, float weight, float clock) {
        float breath = Mth.sin(clock * 0.13F);
        pose.body.xRot = Mth.lerp(weight, pose.body.xRot, 0.14F + breath * 0.025F);
        pose.head.xRot = Mth.lerp(weight, pose.head.xRot, 0.54F + breath * 0.035F);
        pose.head.yRot *= 1F - weight;
        pose.rightLeg.xRot = Mth.lerp(weight, pose.rightLeg.xRot, -1.53F);
        pose.leftLeg.xRot = Mth.lerp(weight, pose.leftLeg.xRot, -1.53F);
        pose.rightLeg.yRot += 0.24F * weight;
        pose.leftLeg.yRot -= 0.24F * weight;
        pose.rightArm.xRot = Mth.lerp(weight, pose.rightArm.xRot, -0.60F);
        pose.leftArm.xRot = Mth.lerp(weight, pose.leftArm.xRot, -0.60F);
        pose.rightArm.yRot -= 0.36F * weight;
        pose.leftArm.yRot += 0.36F * weight;
        pose.hat.copyFrom(pose.head);
    }

    private static float envelope(float time, int length) {
        float t = Mth.clamp(Math.min(time, length - time) / 5F, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
