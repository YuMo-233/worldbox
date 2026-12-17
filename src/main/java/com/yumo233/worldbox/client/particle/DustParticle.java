package com.yumo233.worldbox.client.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.RandomSource;

/**
 * 交战扬尘粒子（Item 372 P1）。
 *
 * <p>贴地起、随风横向漂、同时缓慢上涌，越老越大越淡。不用原版 {@code generic} 那套贴图糊，
 * 而是走自定义粒子类型 + 自己的粒子贴图，能按交战热度成片喷。</p>
 */
public class DustParticle extends TextureSheetParticle {

    private static final ParticleRenderType RENDER_TYPE = ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;

    private final SpriteSet sprites;
    private final float startSize;
    private final float grow;
    private final float baseAlpha;
    private final double windX;
    private final double windZ;
    private final double lift;

    protected DustParticle(ClientLevel level, double x, double y, double z,
                           double vx, double vy, double vz, SpriteSet sprites) {
        super(level, x, y, z);
        this.sprites = sprites;
        RandomSource random = level.random;
        this.lifetime = 30 + random.nextInt(22);
        this.startSize = 0.35F + random.nextFloat() * 0.35F;
        this.grow = 0.55F + random.nextFloat() * 0.55F;
        this.baseAlpha = 0.34F + random.nextFloat() * 0.18F;
        this.windX = vx;
        this.windZ = vz;
        this.lift = Math.max(0.004D, vy);
        this.quadSize = this.startSize;
        this.hasPhysics = false;
        float shade = 0.82F + random.nextFloat() * 0.12F;
        this.rCol = 0.80F * shade;
        this.gCol = 0.70F * shade;
        this.bCol = 0.55F * shade;
        this.setAlpha(this.baseAlpha);
        this.setSpriteFromAge(sprites);
        this.xd = vx + (random.nextDouble() - 0.5D) * 0.02D;
        this.yd = vy;
        this.zd = vz + (random.nextDouble() - 0.5D) * 0.02D;
    }

    @Override
    public void tick() {
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;
        if (this.age++ >= this.lifetime) {
            this.remove();
            return;
        }
        this.xd += this.windX * 0.05D;
        this.zd += this.windZ * 0.05D;
        this.yd += this.lift;
        this.xd *= 0.94D;
        this.yd *= 0.985D;
        this.zd *= 0.94D;
        this.move(this.xd, this.yd, this.zd);
        float t = (float) this.age / (float) this.lifetime;
        this.quadSize = this.startSize + this.grow * t;
        this.setAlpha(this.baseAlpha * (1.0F - t) * (1.0F - t));
        this.setSpriteFromAge(this.sprites);
    }

    @Override
    public ParticleRenderType getRenderType() {
        return RENDER_TYPE;
    }

    public static class Provider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public Provider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level,
                                       double x, double y, double z,
                                       double vx, double vy, double vz) {
            return new DustParticle(level, x, y, z, vx, vy, vz, this.sprites);
        }
    }
}
