package com.yumo233.worldbox.gametest;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.entity.ResidentEntityService;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.SimControl;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.util.FakePlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 用一个无客户端的旁观者走正式的近景实体激活流程。 */
final class TrialLifeObserver {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private final ServerLevel level;
    private final long seed;
    private final City capital;
    private FakePlayer player;
    private int peakRealResidents;

    TrialLifeObserver(ServerLevel level, long seed, City capital) {
        this.level = level;
        this.seed = seed;
        this.capital = capital;
    }

    void start() {
        player = new FakePlayer(level, new GameProfile(new UUID(1L, seed), "TrialLifeWatch"));
        player.setGameMode(GameType.SPECTATOR);
        double y = SandboxParams.get().seaLevel() + 32.0;
        player.moveTo(capital.x + 0.5, y, capital.z + 0.5, 0.0f, 60.0f);
        level.addNewPlayer(player);
        TrialLifeGameTest.check(level.players().contains(player) && player.isSpectator()
                        && SandboxParams.get().nearEntities(player.getEyeY()),
                "首都近景旁观者未能加入沙盘");
        LOGGER.info("[trial-life] observer seed={} mode=fixed_near_spectator city={} x={} y={} z={}",
                seed, capital.id, player.getX(), player.getY(), player.getZ());
    }

    void sample(SimControl sim, boolean dayChanged) {
        if (!dayChanged && level.getServer().getTickCount() % SimControl.TRIAL_HOUR_TICKS != 0) return;
        TrialLifeGameTest.check(!player.isRemoved() && player.isSpectator()
                        && player.getX() == capital.x + 0.5 && player.getZ() == capital.z + 0.5
                        && SandboxParams.get().nearEntities(player.getEyeY()),
                "首都近景旁观者离开了固定位置或近景高度");

        Set<Integer> realResidents = new HashSet<>();
        for (var resident : ResidentEntityService.residentsIn(level)) {
            if (resident.isAlive() && resident.getCityId() == capital.id) realResidents.add(resident.getResidentId());
        }
        peakRealResidents = Math.max(peakRealResidents, realResidents.size());
        if (!dayChanged) return;

        int outbound = 0;
        int returning = 0;
        int realOutbound = 0;
        int realReturning = 0;
        for (CivicJob job : sim.civic().jobs()) {
            if (job.cityId != capital.id || job.owner != capital.polityId) continue;
            if (job.stage == CivicJob.Stage.OUTBOUND) {
                outbound++;
                if (realResidents.contains(job.worker)) realOutbound++;
            } else if (job.stage == CivicJob.Stage.RETURNING) {
                returning++;
                if (realResidents.contains(job.worker)) realReturning++;
            }
        }
        LOGGER.info("[trial-life] observer seed={} day={} city={} realResidents={} peakRealResidents={} "
                        + "outbound={} realOutbound={} returning={} realReturning={}",
                seed, sim.day(), capital.id, realResidents.size(), peakRealResidents,
                outbound, realOutbound, returning, realReturning);
    }

    void checkMaterialized() {
        TrialLifeGameTest.check(peakRealResidents > 0, "首都近景观察中未生成居民真身");
    }

    void close() {
        if (player != null && !player.isRemoved()) level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
    }
}
