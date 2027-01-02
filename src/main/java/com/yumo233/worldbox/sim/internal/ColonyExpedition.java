package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Resident;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 一个开拓队携带的物资与领路信息，由军队负责坐标和护卫战力。 */
final class ColonyExpedition {
    static final long MAX_WAIT_MILLIS = 20_000L;

    final int homeX;
    final int homeZ;
    final int radius;
    int siteX;
    int siteZ;
    final int population;
    int food;
    final List<Resident> residents;
    final boolean autonomous;
    final String reason;
    final Set<Integer> warnedPolities = new HashSet<>();
    boolean returning;
    int remainingSteps;
    long waitMillis;
    ArrayDeque<SiteSelector.Point> route;
    // 完整出航路线不随行进销毁，便于原路返航与读档后接续。
    List<SiteSelector.Point> voyage = List.of();

    ColonyExpedition(int homeX, int homeZ, int radius, int siteX, int siteZ, int population, int food,
                     boolean returning, int remainingSteps, List<SiteSelector.Point> route) {
        this(homeX, homeZ, radius, siteX, siteZ, population, food, returning, remainingSteps, route,
                List.of(), false, "");
    }

    ColonyExpedition(int homeX, int homeZ, int radius, int siteX, int siteZ, int population, int food,
                     boolean returning, int remainingSteps, List<SiteSelector.Point> route,
                     List<Resident> residents, boolean autonomous, String reason) {
        this.homeX = homeX;
        this.homeZ = homeZ;
        this.radius = radius;
        this.siteX = siteX;
        this.siteZ = siteZ;
        this.population = population;
        this.food = food;
        this.residents = List.copyOf(residents);
        this.autonomous = autonomous;
        this.reason = reason == null ? "" : reason;
        this.returning = returning;
        this.remainingSteps = remainingSteps;
        this.route = route == null ? null : new ArrayDeque<>(route);
    }

    int destinationX() { return returning ? homeX : siteX; }
    int destinationZ() { return returning ? homeZ : siteZ; }
}
