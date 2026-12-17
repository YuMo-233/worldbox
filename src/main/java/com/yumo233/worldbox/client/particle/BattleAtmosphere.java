package com.yumo233.worldbox.client.particle;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.pixel.WarArtGeometry;
import com.yumo233.worldbox.client.pixel.WarArtLayer;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.particle.WorldBoxParticles;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimEventKind;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 战斗氛围喷粒子（Item 372 P1）。
 *
 * <p><b>只读 sim 的交战状态</b>：从客户端快照 {@link SimClientState#snapshot()} 的
 * {@link SimSnapshot.EventInfo} 里捞 {@link SimEventKind#BATTLE}，不改 sim 任何逻辑。
 * 每场战斗记一个「战场站点」，站点 20 秒内持续喷扬尘 / 砂砾；同一处连着报仗就叠热度，
 * 越激烈（heat 越高）每 tick 喷得越密 —— 越打越浑。</p>
 *
 * <p>只在近景段喷（俯瞰正交里世界粒子会缩成网格上的小点、反而糊）并且沙盘世界里有远景网格。
 * 位置由近景地表高度决定：{@code WarArtGeometry.nearSurfaceY} 跟血迹走同一套地面换算。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class BattleAtmosphere {

    /** 站点寿命（墙钟 20 秒）：跟血迹 10 秒错开，让烟尘比血多飘一会。 */
    private static final long SITE_LIFETIME_NANOS = 20_000_000_000L;
    /** 同屏最多站点数。 */
    private static final int MAX_SITES = 24;
    /** 单 tick 最多喷出的粒子数（硬上限，防止长局爆量）。 */
    private static final int MAX_EMIT_PER_TICK = 12;
    /** 同一处战斗事件判定半径（格）。 */
    private static final double MERGE_RADIUS_SQ = 64.0D;

    private static final List<Site> SITES = new ArrayList<>();
    private static long lastSeq = Long.MIN_VALUE;
    private static boolean seqInitialized;
    private static long dustSpawned;
    private static long debrisSpawned;

    private BattleAtmosphere() {
    }

    private static final class Site {
        final double x;
        final double z;
        final long bornNanos;
        int heat;

        Site(double x, double z, long bornNanos) {
            this.x = x;
            this.z = z;
            this.bornNanos = bornNanos;
            this.heat = 1;
        }

        float life(long nowNanos) {
            float f = 1.0F - (float) (nowNanos - this.bornNanos) / (float) SITE_LIFETIME_NANOS;
            return Math.max(0.0F, Math.min(1.0F, f));
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || !SandboxDimension.isSandbox(level)) {
            reset();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        long now = System.nanoTime();
        if (snapshot != null) {
            harvest(snapshot.events(), now);
        }
        prune(now);
        if (SITES.isEmpty()) {
            return;
        }
        if (WarArtLayer.overviewPhase() || !FarTerrainClient.hasMesh()) {
            return;
        }
        emit(level, now);
    }

    private static void harvest(List<SimSnapshot.EventInfo> events, long nowNanos) {
        long maxSeq = Long.MIN_VALUE;
        for (SimSnapshot.EventInfo e : events) {
            if (e.seq() > maxSeq) {
                maxSeq = e.seq();
            }
        }
        if (!seqInitialized) {
            seqInitialized = true;
            lastSeq = maxSeq;
            return;
        }
        if (maxSeq == Long.MIN_VALUE) {
            return;
        }
        if (maxSeq < lastSeq) {
            SITES.clear();
            lastSeq = Long.MIN_VALUE;
        }
        for (SimSnapshot.EventInfo e : events) {
            if (e.seq() <= lastSeq || e.eventKind() != SimEventKind.BATTLE) {
                continue;
            }
            recordBattle(e.x() + 0.5D, e.z() + 0.5D, nowNanos);
            lastSeq = e.seq();
        }
    }

    private static void recordBattle(double x, double z, long nowNanos) {
        for (Site s : SITES) {
            double dx = s.x - x;
            double dz = s.z - z;
            if (dx * dx + dz * dz <= MERGE_RADIUS_SQ) {
                s.heat = Math.min(8, s.heat + 1);
                return;
            }
        }
        if (SITES.size() >= MAX_SITES) {
            SITES.remove(0);
        }
        SITES.add(new Site(x, z, nowNanos));
    }

    private static void prune(long nowNanos) {
        Iterator<Site> it = SITES.iterator();
        while (it.hasNext()) {
            if (it.next().life(nowNanos) <= 0.0F) {
                it.remove();
            }
        }
    }

    private static void emit(ClientLevel level, long nowNanos) {
        RandomSource rnd = level.random;
        double windX = 0.10D + 0.05D * Math.sin(nowNanos / 1.0E9D * 0.7D);
        double windZ = 0.04D + 0.04D * Math.cos(nowNanos / 1.0E9D * 0.5D);
        int budget = MAX_EMIT_PER_TICK;
        int minBuild = level.getMinBuildHeight();
        for (Site s : SITES) {
            float life = s.life(nowNanos);
            int n = 1 + Math.min(5, s.heat);
            for (int i = 0; i < n && budget > 0; i++, budget--) {
                double ang = rnd.nextDouble() * Math.PI * 2.0D;
                double r = Math.sqrt(rnd.nextDouble()) * 5.0D;
                double x = s.x + Math.cos(ang) * r;
                double z = s.z + Math.sin(ang) * r;
                int bx = (int) Math.floor(x);
                int bz = (int) Math.floor(z);
                int topAir = level.getHeight(Heightmap.Types.WORLD_SURFACE, bx, bz);
                int farY = FarTerrainClient.surfaceYAt(bx, bz);
                int y = WarArtGeometry.nearSurfaceY(topAir, minBuild, farY);
                double baseY = y + 0.15D;
                level.addParticle(WorldBoxParticles.DUST.get(),
                        x, baseY + rnd.nextDouble() * 0.6D, z,
                        windX * (0.6D + rnd.nextDouble() * 0.8D),
                        0.012D + rnd.nextDouble() * 0.02D,
                        windZ * (0.6D + rnd.nextDouble() * 0.8D));
                dustSpawned++;
                if (life > 0.3F && rnd.nextFloat() < 0.45F) {
                    level.addParticle(WorldBoxParticles.DEBRIS.get(),
                            x, baseY + 0.1D, z,
                            windX * (1.0D + rnd.nextDouble()) + (rnd.nextDouble() - 0.5D) * 0.12D,
                            0.10D + rnd.nextDouble() * 0.12D,
                            windZ * (1.0D + rnd.nextDouble()) + (rnd.nextDouble() - 0.5D) * 0.12D);
                    debrisSpawned++;
                }
            }
            if (budget <= 0) {
                break;
            }
        }
    }

    private static void reset() {
        SITES.clear();
        lastSeq = Long.MIN_VALUE;
        seqInitialized = false;
    }

    /** 诊断读数：当前还活着的战场站点数。 */
    public static int activeSites() {
        return SITES.size();
    }

    /** 诊断读数：本次世界加载以来累计喷出的扬尘粒子数。 */
    public static long dustSpawned() {
        return dustSpawned;
    }

    /** 诊断读数：本次世界加载以来累计喷出的砂砾粒子数。 */
    public static long debrisSpawned() {
        return debrisSpawned;
    }
}
