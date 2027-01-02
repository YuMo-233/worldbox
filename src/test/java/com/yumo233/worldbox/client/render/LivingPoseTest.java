package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.sim.ResidentActivity;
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
