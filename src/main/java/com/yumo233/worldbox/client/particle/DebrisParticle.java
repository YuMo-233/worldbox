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
 * 飞沙走石里的砂砾（Item 372 P1）。
 *
 * <p>颗粒小、深色、带重力，被交战气浪掀起来划个小弧再落回地面，跟扬尘互补。</p>
 */
public class DebrisParticle extends TextureSheetParticle {

    private static final ParticleRenderType RENDER_TYPE = ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;

    private final SpriteSet sprites;
    private final float startSize;
    private final float baseAlpha;
    private final double windX;
    private final double windZ;

    protected DebrisParticle(ClientLevel level, double x, double y, double z,
                             double vx, double vy, double vz, SpriteSet sprites) {
        super(level, x, y, z);
        this.sprites = sprites;
        RandomSource random = level.random;
        this.lifetime = 16 + random.nextInt(16);
        this.startSize = 0.09F + random.nextFloat() * 0.11F;
        this.baseAlpha = 0.85F + random.nextFloat() * 0.15F;
        this.windX = vx;
        this.windZ = vz;
        this.quadSize = this.startSize;
        this.hasPhysics = false;
        float shade = 0.75F + random.nextFloat() * 0.2F;
        this.rCol = 0.46F * shade;
        this.gCol = 0.36F * shade;
        this.bCol = 0.26F * shade;
        this.setAlpha(this.baseAlpha);
        this.setSpriteFromAge(sprites);
        this.xd = vx;
        this.yd = vy;
        this.zd = vz;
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
        this.yd -= 0.035D;
        this.xd += this.windX * 0.04D;
        this.zd += this.windZ * 0.04D;
        this.xd *= 0.97D;
        this.zd *= 0.97D;
        this.move(this.xd, this.yd, this.zd);
        float t = (float) this.age / (float) this.lifetime;
        this.setAlpha(this.baseAlpha * (1.0F - t * t));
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
            return new DebrisParticle(level, x, y, z, vx, vy, vz, this.sprites);
        }
    }
}
