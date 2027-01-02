package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CreatureRaid.RaidStage;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SimRules;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** 仅在玩家点选后跟随。预警没有队伍，只看被盯上的城市。 */
final class RaidWatch {
    private static Watch following;
    private static Vec3 camera;

    private RaidWatch() {}

    record Point(float x, float z) {}

    // 离城最近的人随队形变化。只在点选时取领头人，此后按同一个成员编号找位置。
    record Watch(int raidId, int memberId) {
        Watch(SimSnapshot.RaidInfo raid) {
            this(raid.id(), raid.leadId());
        }

        boolean active(SimSnapshot.RaidInfo raid) {
            return marching(raid) && raid.id() == raidId;
        }

        Point position(SimSnapshot.RaidInfo raid, List<SimSnapshot.CreatureInfo> creatures) {
            if (!active(raid)) return null;
            // 领头人有独立坐标，即使野兽快照已满也可跟随。
            if (raid.leadId() == memberId) return new Point(raid.x(), raid.z());
            for (var member : creatures) {
                if (member.id() == memberId && member.species() == CreatureSpecies.BANDIT
                        && member.health() > 0 && Float.isFinite(member.x()) && Float.isFinite(member.z())) {
                    return new Point(member.x(), member.z());
                }
            }
            return null;
        }
    }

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
        return following != null && following.active(raid);
    }

    static void stop() {
        camera = null;
        following = null;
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
        following = new Watch(raid);
        camera = client.player.position();
    }

    static void tick(Minecraft client, SimSnapshot snapshot) {
        if (following == null) return;
        Point target = following.position(snapshot.raid(), snapshot.creatures());
        var player = client.player;
        if (player == null || target == null || IndividualSelection.followingResident()
                || client.options.keyUp.isDown() || client.options.keyDown.isDown()
                || client.options.keyLeft.isDown() || client.options.keyRight.isDown()
                || Math.hypot(player.getX() - camera.x, player.getZ() - camera.z) > 0.2) {
            stop();
            return;
        }
        if (client.screen != null || client.isPaused()) return;
        double dx = target.x() - player.getX();
        double dz = target.z() - player.getZ();
        double distance = Math.hypot(dx, dz);
        if (distance < 0.02) return;
        double step = Math.min(1, 1.5 / distance);
        player.setPos(player.getX() + step * dx, player.getY(), player.getZ() + step * dz);
        camera = player.position();
    }
}
