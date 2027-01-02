package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import org.junit.jupiter.api.Test;

class LivingPoseTest {
    @Test void workEventWinsOverUsualOccupation() {
        assertEquals(ResidentWorkPose.FARM, ResidentPlayerModel.task(ResidentActivity.FARMING));
        assertEquals(ResidentWorkPose.BUILD, ResidentPlayerModel.task(ResidentActivity.BUILDING));
        assertEquals(ResidentWorkPose.CHOP, ResidentPlayerModel.task(ResidentActivity.WOODCUTTING));
        assertEquals(ResidentWorkPose.MINE, ResidentPlayerModel.task(ResidentActivity.MINING));
        assertEquals(ResidentWorkPose.NONE, ResidentPlayerModel.task(ResidentActivity.CARRYING));
    }

    @Test void borrowedHoeStaysThroughPausesButDoesNotFollowTheWorkerOntoAnotherJob() {
        for (float age : new float[]{-1F, 4F, ResidentWorkPose.MAX_TICKS}) {
            assertEquals(ResidentJob.FARMER, ResidentPlayerModel.taskJob(ResidentJob.COOK,
                    ResidentActivity.FARMING, ResidentActivity.FARMING, age));
        }
        assertEquals(ResidentJob.FARMER, ResidentPlayerModel.taskJob(ResidentJob.MINER,
                ResidentActivity.FARMING, ResidentActivity.UNKNOWN, 100F));
        assertEquals(ResidentJob.COOK, ResidentPlayerModel.taskJob(ResidentJob.COOK,
                ResidentActivity.RESTING, ResidentActivity.FARMING, ResidentWorkPose.MAX_TICKS));
        assertEquals(ResidentJob.HUNTER, ResidentPlayerModel.taskJob(ResidentJob.FARMER,
                ResidentActivity.HUNTING, ResidentActivity.UNKNOWN, 4F));
        assertEquals(ResidentJob.NONE, ResidentPlayerModel.taskJob(ResidentJob.FARMER,
                ResidentActivity.FISHING, ResidentActivity.UNKNOWN, 4F));
    }

    @Test void strikeCanArriveBeforeTheActivityUpdate() {
        assertEquals(ResidentJob.WOODCUTTER, ResidentPlayerModel.taskJob(ResidentJob.FARMER,
                ResidentActivity.SEEKING_WORK, ResidentActivity.WOODCUTTING, 1F));
        assertEquals(ResidentJob.MINER, ResidentPlayerModel.taskJob(ResidentJob.FARMER,
                ResidentActivity.SEEKING_WORK, ResidentActivity.MINING, 1F));
    }

    @Test void seatedSleepFoldsBothLegsAndKeepsHatOnHead() {
        var root = LayerDefinition.create(HumanoidModel.createMesh(CubeDeformation.NONE, 0F), 64, 32).bakeRoot();
        var model = new HumanoidModel<AbstractResident>(root, texture -> null);
        ResidentPlayerModel.doze(model, 0, 0);
        assertEquals(0F, model.leftLeg.xRot);
        ResidentPlayerModel.doze(model, 1, 0);
        assertTrue(model.leftLeg.xRot < -1.5F);
        assertEquals(model.leftLeg.xRot, model.rightLeg.xRot);
        assertEquals(model.head.xRot, model.hat.xRot);
        assertTrue(model.head.xRot > model.body.xRot);
        assertEquals(-model.leftArm.yRot, model.rightArm.yRot);
    }

    @Test void axeIsAtRestOutsideTheRealSwingAndWindsUpBeforeFollowingThrough() {
        for (float t : new float[]{-1, 0, 1, 2}) {
            assertEquals(0F, BanditRenderer.windup(t));
            assertEquals(0F, BanditRenderer.followThrough(t));
        }
        assertTrue(BanditRenderer.windup(0.24F) > 0.98F);
        assertEquals(0F, BanditRenderer.followThrough(0.24F));
        assertTrue(BanditRenderer.followThrough(0.66F) > 0.98F);
        assertEquals(0F, BanditRenderer.windup(0.66F));
    }
}
