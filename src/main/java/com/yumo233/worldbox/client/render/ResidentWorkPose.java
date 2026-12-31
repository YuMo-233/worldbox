package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PickaxeItem;

/** 工作事件驱动近景动作，动作权重在开始和结束时平滑接回原版步态。 */
public enum ResidentWorkPose {
    HUNT(22), FARM(24), BUILD(18), CHOP(20), MINE(20), COOK(24), CAST(26), PLAY(28), NONE(0);

    static final int MAX_TICKS = 28;
    private static final float BOW_RELEASE = 14F;
    private final int ticks;

    ResidentWorkPose(int ticks) {
        this.ticks = ticks;
    }

    static ResidentWorkPose forJob(ResidentJob job) {
        return switch (job) {
            case HUNTER -> HUNT;
            case FARMER -> FARM;
            case BUILDER -> BUILD;
            case WOODCUTTER -> CHOP;
            case MINER -> MINE;
            case COOK -> COOK;
            case MAGE -> CAST;
            case CHILD -> PLAY;
            case NONE, WARRIOR -> NONE;
        };
    }

    static ResidentWorkPose forTask(ResidentJob job, ItemStack held) {
        // 外勤会调邻近的其他职业居民，手里实际拿的工具反映这一趟的工作。
        return switch (held.getItem()) {
            case AxeItem ignored -> CHOP;
            case PickaxeItem ignored -> MINE;
            case BlockItem ignored -> BUILD;
            default -> forJob(job);
        };
    }

    static boolean isBlocked(AbstractResident entity) {
        return entity.isSleeping() || entity.isPassenger() || entity.isSwimming()
                || entity.isFallFlying() || entity.isUsingItem();
    }

    /** 详情卡跟随实际工具及动作时间，不从职业猜测当前工作。 */
    public static String activity(AbstractResident entity) {
        if (isBlocked(entity)) return null;
        float meal = entity.mealAge(entity.tickCount);
        float work = entity.workAge(entity.tickCount);
        if (meal >= 0 && meal < 28 && (work < 0 || meal <= work)) return "eating";
        ItemStack held = entity.getMainHandItem();
        ResidentWorkPose pose = forTask(entity.getJob(), held);
        if (!entity.getConstructionHeldState().isAir()) return pose.active(work) ? "building" : "carrying";
        if (!pose.active(work) && held.isEmpty()) return null;
        return switch (pose) {
            case HUNT -> "hunting";
            case FARM -> "farming";
            case BUILD -> "building";
            case CHOP -> "woodcutting";
            case MINE -> "mining";
            case COOK -> "cooking";
            case CAST -> "casting";
            case PLAY -> "playing";
            case NONE -> null;
        };
    }

    boolean active(float age) {
        return age >= 0 && age < ticks;
    }

    float strength(float age) {
        return active(age) ? ease(Math.min(age / 4F, (ticks - age) / 6F)) : 0;
    }

    static int bowFrame(float age) {
        if (age < 3F || age >= BOW_RELEASE) return -1;
        if (age < 6F) return 0;
        return age < 10F ? 1 : 2;
    }

    void apply(HumanoidModel<?> pose, ModelPart main, ModelPart off, float side, float age, float walk, float meal) {
        float weight = strength(age) * (1 - walk * (this == PLAY ? 0.5F : 1F)) * (1 - meal);
        if (weight <= 0) return;

        switch (this) {
            case HUNT -> drawBow(pose, main, off, side, age, weight);
            case FARM -> {
                float stroke = stroke(age, 12F);
                pose.body.xRot += (0.16F + 0.33F * stroke) * weight;
                pose.head.xRot += (0.23F + 0.16F * stroke) * weight;
                aim(main, -1.88F + 1.32F * stroke, -0.22F * side, 0, weight);
                aim(off, -0.79F + 0.48F * stroke, 0.34F * side, 0, weight);
            }
            case BUILD -> {
                float reach = stroke(age, 15F);
                pose.body.xRot += 0.19F * reach * weight;
                pose.head.xRot += 0.16F * weight;
                aim(main, -0.48F - 1.10F * reach, -0.16F * side, 0, weight);
                aim(off, -0.34F * reach, 0.16F * side, 0, weight);
            }
            case CHOP, MINE -> {
                float stroke = stroke(age, 10F);
                float sideSwing = this == CHOP ? 0.48F : 0.14F;
                pose.body.yRot += side * sideSwing * (0.5F - stroke) * weight;
                pose.body.xRot += (this == MINE ? 0.14F + 0.16F * stroke : 0.10F * stroke) * weight;
                pose.head.xRot += (this == MINE ? 0.25F : 0.08F) * weight;
                aim(main, -2.47F + 1.60F * stroke, sideSwing * side * (1 - 2 * stroke),
                        side * sideSwing * (1 - stroke), weight);
                aim(off, this == MINE ? -0.70F : -0.34F, 0.16F * side, 0, weight);
            }
            case COOK -> {
                float slice = stroke(age, 6F);
                pose.body.xRot += 0.20F * weight;
                pose.head.xRot += 0.42F * weight;
                aim(main, -1.30F + 0.44F * slice, -0.39F * side, 0, weight);
                aim(off, -0.93F, 0.27F * side, 0, weight);
            }
            case CAST -> {
                float release = ease((age - 13F) / 3F);
                float flare = ease(age / 8F) * (1 - release);
                pose.body.xRot += (-0.08F * flare + 0.14F * release) * weight;
                pose.head.xRot -= 0.20F * flare * weight;
                aim(main, -1.10F - 1.75F * flare - 0.44F * release,
                        side * (0.42F * flare - 0.15F * release), side * 0.53F * flare, weight);
                aim(off, -0.76F - 0.55F * flare, side * 0.40F * (1 - release), -side * 0.49F * flare, weight);
            }
            case PLAY -> {
                float sway = Mth.sin(age * 0.57F);
                pose.body.zRot += 0.23F * sway * weight;
                pose.head.yRot -= 0.15F * sway * weight;
                aim(main, -0.98F - 0.45F * sway, 0, 0.37F * side, weight);
                aim(off, -0.85F + 0.45F * sway, 0, -0.48F * side, weight);
                pose.rightLeg.zRot += 0.16F * weight;
                pose.leftLeg.zRot -= 0.16F * weight;
            }
            case NONE -> { }
        }
    }

    private static void drawBow(HumanoidModel<?> pose, ModelPart bow, ModelPart string, float side, float age, float weight) {
        float pull = ease((age - 3F) / 7F);
        float release = ease((age - BOW_RELEASE) / 3F);
        float pitch = Mth.clamp(pose.head.xRot, -0.8F, 0.8F) - (float) Math.PI / 2;
        pose.body.yRot += side * (0.31F * pull - 0.18F * release) * weight;
        aim(bow, pitch + 0.45F * release, pose.head.yRot - 0.12F * side, 0, weight);
        aim(string, pitch + 0.16F * pull + 0.86F * release,
                pose.head.yRot + side * (0.18F + 0.47F * pull + 0.45F * release), 0, weight);
    }

    private static void aim(ModelPart arm, float x, float y, float z, float weight) {
        arm.xRot = Mth.lerp(weight, arm.xRot, x);
        arm.yRot = Mth.lerp(weight, arm.yRot, y);
        arm.zRot = Mth.lerp(weight, arm.zRot, z);
    }

    private static float stroke(float age, float period) {
        return 0.5F - 0.5F * Mth.cos(age * Mth.TWO_PI / period);
    }

    private static float ease(float value) {
        float t = Mth.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
