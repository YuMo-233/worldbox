package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CreatureRaid.RaidStage;
import com.yumo233.worldbox.sim.SimRules;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/** 仅在玩家点选后跟随。预警没有队伍，只看被盯上的城市。 */
final class RaidWatch {
    private static int following;
    private static Vec3 camera;

    private RaidWatch() {}

    static boolean marching(SimSnapshot.RaidInfo raid) {
        return raid != null && raid.remaining() > 0 && raid.leadId() > 0 && raid.stage() != RaidStage.MUSTERING
                && raid.stage() != RaidStage.OVER && Float.isFinite(raid.x()) && Float.isFinite(raid.z());
    }

    static boolean matches(SimSnapshot.RaidInfo raid, int cityId, SimSnapshot.EventInfo event) {
        return raid != null && raid.cityId() == cityId && event.day() >= raid.startDay()
                && switch (event.eventKind()) {
                    case RAID_WARNED, RAID_STARTED -> true;
                    default -> false;
                };
    }

    static long warningDays(SimSnapshot.RaidInfo raid, long day) {
        return Math.max(0, SimRules.CREATURE_RAID_WARN_DAYS - Math.max(0, day - raid.startDay()));
    }

    static boolean following(SimSnapshot.RaidInfo raid) {
        return camera != null && marching(raid) && following == raid.id();
    }

    static void stop() {
        camera = null;
        following = 0;
    }

    static void watch(SimSnapshot snapshot, boolean toggle) {
        var raid = snapshot.raid();
        var client = Minecraft.getInstance();
        if (raid == null || client.player == null || client.screen != null) return;
        if (toggle && following(raid)) {
            stop();
            return;
        }
        if (IndividualSelection.followingResident()) IndividualSelection.toggleResidentFollow(client);
        stop();
        if (!marching(raid)) {
            var city = snapshot.city(raid.cityId());
            if (city != null) SandboxInputHandler.focusCity(city);
            return;
        }
        SandboxInputHandler.focusPoint(client, (int) Math.floor(raid.x()), (int) Math.floor(raid.z()));
        following = raid.id();
        camera = client.player.position();
    }

    static void tick(Minecraft client, SimSnapshot.RaidInfo raid) {
        if (camera == null) return;
        var player = client.player;
        if (player == null || !following(raid) || IndividualSelection.followingResident()
                || client.options.keyUp.isDown() || client.options.keyDown.isDown()
                || client.options.keyLeft.isDown() || client.options.keyRight.isDown()
                || Math.hypot(player.getX() - camera.x, player.getZ() - camera.z) > 0.2) {
            stop();
            return;
        }
        if (client.screen != null || client.isPaused()) return;
        double dx = raid.x() - player.getX();
        double dz = raid.z() - player.getZ();
        double distance = Math.hypot(dx, dz);
        if (distance < 0.02) return;
        double step = Math.min(1, 1.5 / distance);
        player.setPos(player.getX() + step * dx, player.getY(), player.getZ() + step * dz);
        camera = player.position();
    }
}
