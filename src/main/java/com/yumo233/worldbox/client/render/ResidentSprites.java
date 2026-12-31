package com.yumo233.worldbox.client.render;

import static com.yumo233.worldbox.client.render.ResidentSpriteArt.COLUMNS;
import static com.yumo233.worldbox.client.render.ResidentSpriteArt.HEIGHT;
import static com.yumo233.worldbox.client.render.ResidentSpriteArt.SHEET_HEIGHT;
import static com.yumo233.worldbox.client.render.ResidentSpriteArt.SHEET_WIDTH;
import static com.yumo233.worldbox.client.render.ResidentSpriteArt.WIDTH;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.google.common.hash.Hashing;
import com.mojang.authlib.SignatureState;
import com.mojang.authlib.properties.Property;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.sprite.SpriteMath;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.RaceProfile;
import com.yumo233.worldbox.sim.ResidentAppearance;
import com.yumo233.worldbox.sim.ResidentJob;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.HttpTexture;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.client.resources.SkinManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.EquipmentSlot;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

/**
 * 居民纸片入口。仅在渲染线程持有客户端对象；异步任务只交还普通像素数组。
 * 返回 null 时让原有部位绘制接手，绝不拿别人的图或默认脸顶替尚未就绪的纹理。
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class ResidentSprites {
    /** 与 ResidentRenderer.Builder.quad 相同的 0..64 UV；含帽饰留白，身体仍高 21 像素。 */
    public record Tile(ResourceLocation texture, float u0, float v0, float u1, float v1) {}

    private record Look(ResourceLocation source, boolean slim, boolean bone, ResidentJob outfit, ResidentSpriteArt.Era era,
                        AbstractTexture registered, ResidentAppearance appearance) {
        Look withAppearance(ResidentAppearance variant) {
            return new Look(source, slim, bone, outfit, era, registered, variant);
        }
    }


    private static final int MAX_SHEETS = 96;
    private static final int MAX_VARIANT_SHEETS = 24;
    private static final Map<Look, Sheet> SHEETS = new LinkedHashMap<>(MAX_SHEETS, 0.75f, true);
    private static final Map<Look, Sheet> VARIANTS = new LinkedHashMap<>(MAX_VARIANT_SHEETS, 0.75f, true);
    private static final Map<Integer, ResidentMotion> MOTIONS = new HashMap<>();
    private static final Map<UUID, Binding> OWNERS = new HashMap<>();
    private static final float[] BASIS = new float[4];
    private static Object session;
    private static double tick;
    private static long pass;
    private static int starts, uploads, probes = 2, localUploads = 1;

    private ResidentSprites() {}

    /**
     * 原先构造的空 GameProfile 未携带 textures。仅使用同一属主在客户端已有的档案，
     * 只认已注册的纹理和已有本地缓存。不能在这里调 PlayerInfo.getSkin()，它会触发下载。
     */
    public static ResidentSkin.Skin boundSkin(String owner) {
        if (ResidentSkin.usesFallback(owner)) return ResidentSkin.fallback(owner);
        Minecraft client = Minecraft.getInstance();
        if (session != client.level) {
            reset();
            session = client.level;
        }
        UUID id = UUID.fromString(owner);
        var connection = client.getConnection();
        var player = connection == null ? null : connection.getPlayerInfo(id);
        var service = client.getMinecraftSessionService();
        Property property = player != null && id.equals(player.getProfile().getId())
                ? service.getPackedTextures(player.getProfile()) : null;
        if (property == null && client.player != null && id.equals(client.player.getUUID())) {
            property = service.getPackedTextures(client.player.getGameProfile());
        }
        // 玩家离开跟踪范围时沿用本局最后一次同 UUID 绑定。新属性即使解析失败也淘汰旧皮。
        Binding bound = OWNERS.get(id);
        if (property != null && (bound == null || !bound.property.equals(property))) {
            if (bound != null) bound.release();
            else if (OWNERS.size() >= 256) return ResidentSkin.skin(owner);
            bound = new Binding(property, localSkin(client, id, property));
            OWNERS.put(id, bound);
        } else if (player != null && property == null) {
            if (bound != null) OWNERS.remove(id).release();
            bound = null;
        }
        ResidentSkin.Skin source = bound == null ? null : bound.resolve(client);
        return source != null ? source : ResidentSkin.skin(owner);
    }

    private static final class Binding {
        final Property property;
        final ResidentSkin.Skin skin;
        private ResidentSkin.Skin local;
        private CompletableFuture<int[]> pending;
        private long retry;

        Binding(Property property, ResidentSkin.Skin skin) {
            this.property = property;
            this.skin = skin;
        }

        ResidentSkin.Skin resolve(Minecraft client) {
            if (skin == null) return null;
            var manager = client.getTextureManager();
            AbstractTexture found = manager.getTexture(skin.texture(), null);
            if (found instanceof HttpTexture || found instanceof DynamicTexture) {
                if (local != null || pending != null) release();
                return skin;
            }
            // 俯视开局可能从未绘制玩家。按此档案的原版键只读本机缓存，绝不要求先显示玩家。
            if (local != null) return local;
            if (pending == null && pass >= retry && probes > 0) {
                probes--;
                var skins = client.getSkinManager();
                String hash = skin.texture().getPath().substring("skins/".length());
                pending = CompletableFuture.supplyAsync(() -> cachedPixels(skins, hash), Util.backgroundExecutor())
                        .exceptionally(missing -> null);
            }
            if (pending == null || !pending.isDone() || localUploads == 0) return null;
            int[] pixels = pending.getNow(null);
            pending = null;
            if (pixels == null) {
                retry = pass + 600;
                return null;
            }
            // 也给原有 drawParts 一张可直接采样的过渡皮，不能污染原版的纹理命名空间。
            localUploads--;
            DynamicTexture raw = upload(pixels, 64);
            ResourceLocation name = manager.register("worldbox_resident_source", raw);
            local = new ResidentSkin.Skin(skin.uuid(), name, true, skin.slim());
            return local;
        }

        void release() {
            if (local != null) Minecraft.getInstance().getTextureManager().release(local.texture());
            if (pending != null) pending.cancel(false);
            local = null;
            pending = null;
        }
    }

    private static int[] cachedPixels(SkinManager manager, String hash) {
        // 1.21.1 没有公开本地缓存根。只用签名校验后的档案键，不从 URL 拼路径。
        try {
            Field skins = SkinManager.class.getDeclaredField("skinTextures");
            if (!skins.trySetAccessible()) return null;
            Object files = skins.get(manager);
            Field root = files.getClass().getDeclaredField("root");
            if (!root.trySetAccessible() || !(root.get(files) instanceof Path dir)) return null;
            try (InputStream input = Files.newInputStream(dir.resolve(hash.substring(0, 2)).resolve(hash));
                    NativeImage image = NativeImage.read(input)) {
                return copy(image);
            }
        } catch (IOException | ReflectiveOperationException | SecurityException missing) {
            return null;
        }
    }

    private static DynamicTexture upload(int[] data, int width) {
        DynamicTexture texture = new DynamicTexture(width, data.length / width, false);
        NativeImage image = texture.getPixels();
        for (int i = 0; i < data.length; i++) image.setPixelRGBA(i % width, i / width, swap(data[i]));
        texture.upload();
        texture.setFilter(false, false);
        return texture;
    }

    @SuppressWarnings("deprecation") // 与 1.21.1 SkinManager.TextureCache 的资源名算法一致。
    private static ResidentSkin.Skin localSkin(Minecraft client, UUID id, Property property) {
        try {
            var textures = client.getMinecraftSessionService().unpackTextures(property);
            if (!client.isLocalPlayer(id) && textures.signatureState() != SignatureState.SIGNED) return null;
            var skin = textures.skin();
            if (skin == null) return null;
            String name = Hashing.sha1().hashUnencodedChars(skin.getHash()).toString();
            boolean slim = PlayerSkin.Model.byName(skin.getMetadata("model")) == PlayerSkin.Model.SLIM;
            return new ResidentSkin.Skin(id.toString(), ResourceLocation.withDefaultNamespace("skins/" + name), true, slim);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public static void beginFrame(Object world, double ticks, float yawDegrees) {
        if (session != world || ticks < tick - 1) reset();
        session = world;
        tick = ticks;
        SpriteMath.uprightBasis(yawDegrees, BASIS);
        starts = probes = 2;
        uploads = localUploads = 1;
        if (++pass % 60 == 0) {
            MOTIONS.values().removeIf(m -> tick - m.lastSeen() > 40);
            SHEETS.values().removeIf(ResidentSprites::releaseExpired);
            VARIANTS.values().removeIf(ResidentSprites::releaseExpired);
        }
    }

    private static boolean releaseExpired(Sheet sheet) {
        if (pass - sheet.used <= 600) return false;
        sheet.release();
        return true;
    }

    static Tile frame(int id, double x, double z, ResourceLocation texture, boolean slim, boolean skeleton,
                      ResidentJob job, ResidentSpriteArt.Era era, AbstractResident entity, float partialTick) {
        ResidentAppearance appearance = entity != null && entity.getResidentId() == id
                ? entity.getAppearance() : ResidentAppearance.founder(id);
        return frame(id, x, z, texture, slim, skeleton, job, era, entity, partialTick, appearance);
    }

    static Tile frame(int id, double x, double z, ResourceLocation texture, boolean slim, boolean skeleton,
                      ResidentJob job, ResidentSpriteArt.Era era, AbstractResident entity, float partialTick,
                      ResidentAppearance appearance) {
        ResidentMotion motion = MOTIONS.computeIfAbsent(id, key -> new ResidentMotion());
        boolean liveEntity = entity != null && entity.getResidentId() == id;
        var signals = liveEntity ? signals(entity, partialTick) : ResidentMotion.Signals.NONE;
        var pose = motion.sample(id, tick, x, z, BASIS[0], BASIS[1], signals);
        var manager = Minecraft.getInstance().getTextureManager();
        AbstractTexture live = manager.getTexture(texture, null);
        // 幼儿只缩放四边形，共用平民的图集。
        ResidentJob outfit = job == ResidentJob.CHILD ? ResidentJob.NONE : job;
        Look key = new Look(texture, slim, skeleton, outfit, era,
                live instanceof DynamicTexture || live instanceof HttpTexture ? live : null, null);
        int tile = ResidentSpriteArt.index(pose.face(), pose.action(), pose.frame());
        Sheet base = sheet(key, false);
        if (base == null || base.tiles == null) return null;
        if (appearance == null || skeleton || texture.equals(RaceProfile.ZOMBIE.texture())
                || outfit == ResidentJob.WARRIOR || liveEntity && !entity.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) {
            return base.tiles[tile];
        }
        Sheet exact = sheet(key.withAppearance(appearance), true);
        if (exact != null && exact.tiles != null) return exact.tiles[tile];
        // 变体未烘好或超出额度时，共用同一皮肤、职业、时代及发色的图集。
        for (var style : ResidentAppearance.HairStyle.values()) {
            if (style == appearance.hairStyle()) continue;
            Sheet similar = VARIANTS.get(key.withAppearance(ResidentAppearance.of(style, appearance.hairColor())));
            if (similar != null && similar.tiles != null) {
                similar.used = pass;
                return similar.tiles[tile];
            }
        }
        return base.tiles[tile];
    }

    private static Sheet sheet(Look key, boolean variant) {
        Map<Look, Sheet> cache = variant ? VARIANTS : SHEETS;
        Sheet sheet = cache.get(key);
        if (sheet == null) {
            if (starts == 0) return null;
            if (SHEETS.size() + VARIANTS.size() >= MAX_SHEETS || variant && VARIANTS.size() >= MAX_VARIANT_SHEETS) {
                if (!evictStale(VARIANTS) && (variant || !evictStale(SHEETS))) return null;
            }
            sheet = new Sheet();
            cache.put(key, sheet);
        }
        if (sheet.used != pass && (sheet.tiles == null || key.registered instanceof DynamicTexture)) sheet.prepare(key);
        sheet.used = pass;
        return sheet;
    }

    private static boolean evictStale(Map<Look, Sheet> cache) {
        var oldest = cache.values().iterator();
        if (!oldest.hasNext()) return false;
        Sheet victim = oldest.next();
        // 当前/上一帧仍可见的图集不能换出，否则批中的 UV 会指向已释放的纹理。
        if (pass - victim.used <= 1) return false;
        oldest.remove();
        victim.release();
        return true;
    }

    private static ResidentMotion.Signals signals(AbstractResident e, float partial) {
        float age = e.tickCount + partial;
        float hurt = e.hurtTime > 0 ? Math.max(0, 1 - (e.hurtTime - partial) / Math.max(1, e.hurtDuration)) : -1;
        float swing = e.swinging ? e.getAttackAnim(partial) : -1;
        return new ResidentMotion.Signals(e.getYRot(), e.mealAge(age), e.workAge(age),
                !e.getConstructionHeldState().isAir(), swing, hurt);
    }

    public static void forget(int id) { MOTIONS.remove(id); }

    public static void reset() {
        session = null;
        tick = 0;
        probes = 2;
        localUploads = 1;
        MOTIONS.clear();
        OWNERS.values().forEach(Binding::release);
        OWNERS.clear();
        SHEETS.values().forEach(Sheet::release);
        SHEETS.clear();
        VARIANTS.values().forEach(Sheet::release);
        VARIANTS.clear();
    }

    @SubscribeEvent
    public static void onReload(RegisterShadersEvent event) {
        Minecraft.getInstance().execute(() -> {
            reset();
            ResidentAppearanceLayer.releaseTextures();
        });
    }

    private static final class Sheet {
        long used, retry;
        int[] lastPixels;
        CompletableFuture<int[]> pending;
        ResourceLocation texture;
        Tile[] tiles;

        void prepare(Look look) {
            if (pending == null) {
                if (pass < retry || starts == 0) return;
                // 同对象原地改像素也能换肤。定期只比较 CPU 副本，内容没变绝不重烘。
                int[] dynamic = look.registered instanceof DynamicTexture cpu ? copy(cpu.getPixels()) : null;
                if (look.registered instanceof DynamicTexture) {
                    retry = pass + 60;
                    starts--;
                    if (dynamic == null || tiles != null && Arrays.equals(lastPixels, dynamic)) return;
                    lastPixels = dynamic;
                } else {
                    starts--;
                }
                ResourceManager resources = Minecraft.getInstance().getResourceManager();
                pending = CompletableFuture.supplyAsync(() -> bake(look, resources, dynamic), Util.backgroundExecutor())
                        .exceptionally(failure -> {
                            LogUtils.getLogger().debug("Resident sprite unavailable", failure);
                            return null;
                        });
            }
            if (!pending.isDone() || uploads == 0) return;
            int[] data = pending.getNow(null);
            pending = null;
            if (data == null) {
                lastPixels = null;
                retry = pass + 180;
                return;
            }
            uploads--;
            DynamicTexture page = upload(data, SHEET_WIDTH);
            var manager = Minecraft.getInstance().getTextureManager();
            if (texture != null) manager.release(texture);
            texture = manager.register("worldbox_resident", page);
            tiles = new Tile[ResidentSpriteArt.FRAMES];
            for (int i = 0; i < tiles.length; i++) {
                float u = i % COLUMNS * WIDTH, v = i / COLUMNS * HEIGHT;
                tiles[i] = new Tile(texture, u * 64 / SHEET_WIDTH, v * 64 / SHEET_HEIGHT,
                        (u + WIDTH) * 64 / SHEET_WIDTH, (v + HEIGHT) * 64 / SHEET_HEIGHT);
            }
        }

        void release() {
            if (texture != null) Minecraft.getInstance().getTextureManager().release(texture);
            if (pending != null) pending.cancel(false);
        }
    }

    private static int[] bake(Look look, ResourceManager resources, int[] pixels) {
        if (!(look.registered instanceof DynamicTexture)) {
            try (InputStream input = open(look, resources)) {
                if (input == null) return null;
                try (NativeImage image = NativeImage.read(input)) {
                    pixels = copy(image);
                }
            } catch (IOException | ReflectiveOperationException | SecurityException missing) {
                return null;
            }
        }
        if (pixels == null) return null;
        return new ResidentSpriteArt(pixels, look.slim, look.bone, look.source.equals(RaceProfile.ZOMBIE.texture()),
                look.outfit, look.era, look.appearance).bake();
    }

    private static InputStream open(Look look, ResourceManager resources) throws IOException, ReflectiveOperationException {
        if (!(look.registered instanceof HttpTexture http)) return resources.open(look.source);
        // 1.21.1 上传后立刻关闭 NativeImage；只读这个已注册对象指向的缓存，不猜启动器目录，
        // 不触发 HttpTexture.load，不回读 GPU。字段不可见时返回旧纸片。
        if (!look.source.getPath().startsWith("skins/")) return null;
        Field field = HttpTexture.class.getDeclaredField("file");
        if (!field.trySetAccessible() || !(field.get(http) instanceof File cache)) return null;
        if (!look.source.getPath().equals("skins/" + cache.getName())) return null;
        return Files.newInputStream(cache.toPath());
    }

    /** 允许资源包使用同一 UV 的整数倍分辨率。皮肤像素取每个原生格中心，绝不插值。 */
    private static int[] copy(NativeImage image) {
        if (image == null || image.format() != NativeImage.Format.RGBA) return null;
        int scale = image.getWidth() / 64;
        if (scale < 1 || scale > 16 || image.getWidth() != 64 * scale
                || (image.getHeight() != 64 * scale && image.getHeight() != 32 * scale)) return null;
        int[] pixels = new int[64 * (image.getHeight() / scale)];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = swap(image.getPixelRGBA(i % 64 * scale + scale / 2, i / 64 * scale + scale / 2));
        }
        return pixels;
    }

    private static int swap(int color) {
        return (color & 0xff00ff00) | (color & 255) << 16 | (color >>> 16 & 255);
    }
}
