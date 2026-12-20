package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.List;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;

/**
 * 天灾段（Item 317）：天灾死亡与火灾 / 地震 / 瘟疫的事件记账。
 *
 * <p>方法体与原来逐行一致，只把对 {@link SandboxSim} 的调用改成 {@code this.sim.*}，
 * 可见性收成包内可见（对外契约仍走 {@link SandboxSim} 的同名委托）。</p>
 */
final class DisasterService {

    private final SandboxSim sim;
    private final SimState state;

    DisasterService(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
    }

    /**
     * 天灾死亡（Item 317）：受灾城里死一批人。
     *
     * <p>跟 {@link SandboxSim#biteResident} 同一条名册口径 —— 从名册尾部（最新出生的）开始减、
     * 城再空也至少留一个人、人口只由 {@link SandboxSim#syncPopulation} 写。死掉的若是士兵，
     * <b>当场</b>扣该城驻军：每日重算虽然会按人口把差额补回来，但那要等到第二天，
     * 中间这段时间就是「兵死了兵还在」。</p>
     *
     * <p>不走 {@link SandboxSim#removeResidents} 是因为它不告诉调用方死的是谁、什么职务，
     * 而天灾要按职务扣驻军、还要把死者记进死亡账本。</p>
     *
     * @param count 想死几个；超过名册底线（只剩 1 人）的部分被截断
     * @return 真的死了的那几个（摘的顺序），调用方拿去记死亡账本；一个都没死返回空表
     */
    List<Resident> disasterDeaths(int cityId, int count) {
        List<Resident> roster = this.state.residentsByCity.get(cityId);
        City city = this.state.cities.get(cityId);
        if (roster == null || city == null || count <= 0) {
            return List.of();
        }
        int removable = Math.min(count, Math.max(0, roster.size() - 1));
        if (removable <= 0) {
            return List.of();
        }
        List<Resident> dead = new ArrayList<>(removable);
        int soldiers = 0;
        for (int i = 0; i < removable; i++) {
            Resident victim = roster.remove(roster.size() - 1);
            dead.add(victim);
            if (victim.duty == ResidentDuty.SOLDIER) {
                soldiers++;
            }
        }
        if (soldiers > 0) {
            city.troops = Math.max(0, city.troops - soldiers);
        }
        this.sim.syncPopulation(cityId);
        return dead;
    }

    /** 火灾记账（Item 317）：半径 {@code radius}、死 {@code deaths} 人、烧掉 {@code burnt} 格可燃方块。 */
    void emitDisasterFire(int polityId, int x, int z, int radius, int deaths, int burnt) {
        this.sim.emit(SimEventKind.DISASTER_FIRE, polityId, 0, x, z, SimEvent.KEY_DISASTER_FIRE,
                radius, deaths, burnt);
    }

    /** 地震记账（Item 317）：半径 / 强度 / 死亡人数 / 震毁的建筑格数。 */
    void emitDisasterQuake(int polityId, int x, int z, int radius, int strength,
                                  int deaths, int buildings) {
        this.sim.emit(SimEventKind.DISASTER_QUAKE, polityId, 0, x, z, SimEvent.KEY_DISASTER_QUAKE,
                radius, strength, deaths, buildings);
    }

    /** 瘟疫记账（Item 317）：这一天死 {@code deaths} 人、还有 {@code sick} 人在病中（跨城合计，不给坐标）。 */
    void emitDisasterPlague(int deaths, int sick) {
        this.sim.emit(SimEventKind.DISASTER_PLAGUE, 0, 0, SimEvent.NO_POS, SimEvent.NO_POS,
                SimEvent.KEY_DISASTER_PLAGUE, deaths, sick);
    }

    /** 旱灾记账（Item 493）：半径 / 死亡 / 粮库损失。 */
    void emitDisasterDrought(int polityId, int x, int z, int radius, int deaths, int foodLost) {
        this.sim.emit(SimEventKind.DISASTER_DROUGHT, polityId, 0, x, z,
                SimEvent.KEY_DISASTER_DROUGHT, radius, deaths, foodLost);
    }

    /** 涝灾记账（Item 493）：半径 / 死亡 / 冲毁城墙段数。 */
    void emitDisasterFlood(int polityId, int x, int z, int radius, int deaths, int wallsLost) {
        this.sim.emit(SimEventKind.DISASTER_FLOOD, polityId, 0, x, z,
                SimEvent.KEY_DISASTER_FLOOD, radius, deaths, wallsLost);
    }

    /** 虫灾记账（Item 493）：半径 / 死亡 / 落地蝗群只数。 */
    void emitDisasterSwarm(int polityId, int x, int z, int radius, int deaths, int locusts) {
        this.sim.emit(SimEventKind.DISASTER_SWARM, polityId, 0, x, z,
                SimEvent.KEY_DISASTER_SWARM, radius, deaths, locusts);
    }
}
