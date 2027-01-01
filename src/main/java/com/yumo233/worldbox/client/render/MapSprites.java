package com.yumo233.worldbox.client.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.render.ResidentRenderer.Batch;
import com.yumo233.worldbox.client.render.ResidentRenderer.Builder;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SurfaceOre;
import com.yumo233.worldbox.sim.CreatureSpecies;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;

/** 与居民共用绘制批、脚底锚点和屏幕尺寸下限。静态矿石独立于动物轨迹更新。 */
final class MapSprites {
    static final ResourceLocation ATLAS = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID,
            "textures/sprites/map-life.png");
    private static final int SIZE = ForestPreview.REGION_SIZE;
    private static final Map<CreatureSpecies, Tile> CREATURES = Map.of(
            CreatureSpecies.SHEEP, new Tile(0, 19, 16),
            CreatureSpecies.WOLF, new Tile(1, 21, 15),
            CreatureSpecies.BOAR, new Tile(2, 21, 14),
            CreatureSpecies.RAT, new Tile(3, 15, 9),
            CreatureSpecies.LOCUST, new Tile(4, 15, 9),
            CreatureSpecies.BANDIT, new Tile(5, 15, 21));
    private static final Map<SurfaceOre, Tile> ORES = Map.of(
            SurfaceOre.COAL, new Tile(6, 13, 9),
            SurfaceOre.IRON, new Tile(7, 13, 9),
            SurfaceOre.DIAMOND, new Tile(8, 13, 10),
            SurfaceOre.COPPER, new Tile(9, 13, 9),
            SurfaceOre.GOLD, new Tile(10, 13, 9),
            SurfaceOre.LAPIS, new Tile(11, 13, 10),
            SurfaceOre.REDSTONE, new Tile(12, 13, 9),
            SurfaceOre.EMERALD, new Tile(13, 13, 10));

    private static List<CreatureDotSource.Animal> animals = List.of();
    private static Batch wildlife;
    private static Region[] regions = new Region[0];
    private static final List<List<SurfaceOre.Site>> VISIBLE_ORES = new ArrayList<>();
    private static boolean forIris;

    private MapSprites() {}

    record Tile(int index, int width, int height) {
        int left() { return index % 4 * 32 + 16 - width / 2; }
        int top() { return index / 4 * 32 + 31 - height; }

        void draw(Builder builder, SpriteMotion.Path path, boolean live) {
            float unit = ResidentPresentation.pixelSize();
            float half = width * 0.5f * unit;
            // 128 像素图集映到居民批的 0..64 UV 空间。
            builder.quad(path, live, -half, half, 0, height * unit, left() * 0.5f, top() * 0.5f,
                    (left() + width) * 0.5f, (top() + height) * 0.5f, ResidentRenderer.PERSON_HEIGHT);
        }
    }

    static Tile tile(CreatureSpecies species) { return CREATURES.get(species); }
    static Tile tile(SurfaceOre ore) { return ORES.get(ore); }
    static List<CreatureDotSource.Animal> animals() { return animals; }
    static List<List<SurfaceOre.Site>> visibleOres() { return VISIBLE_ORES; }

    static SpriteMotion.Point oreFeet(SurfaceOre.Site site) {
        return new SpriteMotion.Point(site.x() + 0.5f, site.y() + 1 + ResidentSpritePositions.FEET_LIFT,
                site.z() + 0.5f);
    }

    static void collect(List<Batch> visible, ClientLevel level, SimSnapshot snapshot,
                        ResidentSpritePositions.Frame frame, Matrix4f view, Matrix4f projection, boolean iris) {
        int side = Math.ceilDiv(SandboxParams.clamp(snapshot.size()), SIZE);
        if (forIris != iris || regions.length != side * side) {
            reset();
            forIris = iris;
            regions = new Region[side * side];
        }
        TreeSiteStore.poll();
        VISIBLE_ORES.clear();
        var frustum = new FrustumIntersection(new Matrix4f(projection).mul(view));
        for (int z = 0; z < side; z++) {
            for (int x = 0; x < side; x++) {
                if (!frustum.testAab(x * SIZE - 4, level.getMinBuildHeight(), z * SIZE - 4,
                        (x + 1) * SIZE + 4, level.getMaxBuildHeight(), (z + 1) * SIZE + 4)) continue;
                int index = z * side + x;
                int version = TreeSiteStore.oreVersion(x, z);
                Region region = regions[index];
                if (region == null || region.version != version) {
                    if (region != null) region.release();
                    regions[index] = region = new Region(version, x, z);
                }
                if (region.batch != null) {
                    visible.add(region.batch);
                    VISIBLE_ORES.add(region.sites);
                }
            }
        }

        var next = CreatureDotSource.sample(level, snapshot, frame.seconds());
        if (animals != next) {
            if (wildlife != null) wildlife.release();
            wildlife = null;
            animals = next;
            if (!animals.isEmpty()) {
                Builder builder = new Builder(ATLAS, iris);
                for (var animal : animals) tile(animal.species()).draw(builder, animal.path(), animal.live());
                wildlife = builder.bake(ATLAS);
            }
        }
        if (wildlife != null) visible.add(wildlife);
    }

    static void reset() {
        VISIBLE_ORES.clear();
        for (Region region : regions) if (region != null) region.release();
        regions = new Region[0];
        if (wildlife != null) wildlife.release();
        wildlife = null;
        animals = List.of();
    }

    private static final class Region {
        final int version;
        final Batch batch;
        final List<SurfaceOre.Site> sites;

        Region(int version, int x, int z) {
            this.version = version;
            Builder builder = null;
            sites = TreeSiteStore.oresInRegion(x, z);
            for (var site : sites) {
                if (builder == null) builder = new Builder(ATLAS, forIris);
                // 使用实测的方块高度，和实体一样跳过 Iris 对远景名册的地形补高。
                tile(site.ore()).draw(builder, SpriteMotion.Path.still(oreFeet(site)), true);
            }
            batch = builder == null ? null : builder.bake(ATLAS);
        }

        void release() {
            if (batch != null) batch.release();
        }
    }
}
