package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import org.junit.jupiter.api.Test;

class ResidentWorkPoseTest {
    @Test
    void everyWorkingJobHasItsOwnPose() {
        assertEquals(ResidentWorkPose.HUNT, ResidentWorkPose.forJob(ResidentJob.HUNTER));
        assertEquals(ResidentWorkPose.FARM, ResidentWorkPose.forJob(ResidentJob.FARMER));
        assertEquals(ResidentWorkPose.BUILD, ResidentWorkPose.forJob(ResidentJob.BUILDER));
        assertEquals(ResidentWorkPose.CHOP, ResidentWorkPose.forJob(ResidentJob.WOODCUTTER));
        assertEquals(ResidentWorkPose.MINE, ResidentWorkPose.forJob(ResidentJob.MINER));
        assertEquals(ResidentWorkPose.COOK, ResidentWorkPose.forJob(ResidentJob.COOK));
        assertEquals(ResidentWorkPose.CAST, ResidentWorkPose.forJob(ResidentJob.MAGE));
        assertEquals(ResidentWorkPose.PLAY, ResidentWorkPose.forJob(ResidentJob.CHILD));
        assertEquals(ResidentWorkPose.NONE, ResidentWorkPose.forJob(ResidentJob.NONE));
        assertEquals(ResidentWorkPose.NONE, ResidentWorkPose.forJob(ResidentJob.WARRIOR));
    }

    @Test
    void poseBlendsIntoAndOutOfTheWorkEvent() {
        for (ResidentWorkPose work : ResidentWorkPose.values()) {
            assertFalse(work.active(-0.25F));
            assertFalse(work.active(ResidentWorkPose.MAX_TICKS));
            assertEquals(0F, work.strength(0F));
            assertEquals(0F, work.strength(ResidentWorkPose.MAX_TICKS));
            if (work != ResidentWorkPose.NONE) {
                assertTrue(work.strength(1F) < work.strength(8F));
                assertEquals(1F, work.strength(8F));
            }
        }
    }

    @Test
    void bowPullAndReleaseFollowTheSameHandedPose() {
        assertEquals(-1, ResidentWorkPose.bowFrame(2F));
        assertEquals(0, ResidentWorkPose.bowFrame(4F));
        assertEquals(1, ResidentWorkPose.bowFrame(7F));
        assertEquals(2, ResidentWorkPose.bowFrame(13.5F));
        assertEquals(-1, ResidentWorkPose.bowFrame(14F));

        HumanoidModel<AbstractResident> rightHanded = model();
        HumanoidModel<AbstractResident> leftHanded = model();
        HumanoidModel<AbstractResident> released = model();
        ResidentWorkPose.HUNT.apply(rightHanded, rightHanded.rightArm, rightHanded.leftArm, 1F, 13F, 0F, 0F);
        ResidentWorkPose.HUNT.apply(leftHanded, leftHanded.leftArm, leftHanded.rightArm, -1F, 13F, 0F, 0F);
        ResidentWorkPose.HUNT.apply(released, released.rightArm, released.leftArm, 1F, 17F, 0F, 0F);
        assertEquals(rightHanded.rightArm.xRot, leftHanded.leftArm.xRot);
        assertEquals(rightHanded.leftArm.yRot, -leftHanded.rightArm.yRot);
        assertTrue(released.leftArm.xRot > rightHanded.leftArm.xRot);
    }

    @Test
    void playKeepsTheArmAndLegMotionDuringTheJump() {
        HumanoidModel<AbstractResident> child = model();
        HumanoidModel<AbstractResident> adult = model();
        ResidentWorkPose.PLAY.apply(child, child.rightArm, child.leftArm, 1F, 6F, 1F, 0F);
        ResidentWorkPose.FARM.apply(adult, adult.rightArm, adult.leftArm, 1F, 6F, 1F, 0F);
        assertNotEquals(0F, child.rightArm.xRot);
        assertTrue(child.rightLeg.zRot > 0F);
        assertTrue(child.leftLeg.zRot < 0F);
        assertEquals(0F, adult.rightArm.xRot);
    }

    private static HumanoidModel<AbstractResident> model() {
        var root = LayerDefinition.create(HumanoidModel.createMesh(CubeDeformation.NONE, 0F), 64, 32).bakeRoot();
        return new HumanoidModel<>(root, texture -> null);
    }
}
