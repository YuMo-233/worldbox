package com.yumo233.worldbox.client.render;

import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.far.VoxelSurface;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import org.joml.Matrix4f;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Locale;

/** 合成场景专用。逐帧写入预分配的内存，采样结束后才写盘。 */
final class FarSpriteProfile {
    enum Metric {
        FRAME, ELAPSED_NS, PHASE, PATH, PASSES, READY, G58_NS, PASS_NS, FRAME_TAIL_NS,
        POLL_NS, ATLAS_LOOKUP_NS, CITY_VIEWS_NS, TREE_BAKE_NS, HOUSE_BAKE_NS, CITY_DOT_BAKE_NS,
        UPLOAD_NS, BUFFER_SUBMIT_NS, EMIT_NS, IRIS_BUFFER_NS, TEXTURE_NS, TEXTURE_MISS_NS, TEXTURE_MISSES,
        ANCHOR_NS, ANCHORS, TREE_REBUILDS, HOUSE_REBUILDS, CITY_DOT_REBUILDS, TREES, HOUSES,
        TREE_DOTS, CITY_DOTS, DETAILS, ANCHOR_CLOCK, VIEW_PROGRESS
    }

    private enum Phase { COLD, SETUP, HOLD, SWITCH, REBUILD }

    private static final String COMMIT = System.getProperty("worldbox.spriteProfileCommit", "");
    private static final boolean ENABLED = Boolean.getBoolean("worldbox.spriteProfile") && COMMIT.matches("[0-9a-f]{40}");
    private static final boolean DETAILS = Boolean.getBoolean("worldbox.spriteProfileDetails");
    private static final boolean ANCHOR_CLOCK = DETAILS && Boolean.getBoolean("worldbox.spriteProfileAnchors");
    private static final int CAPACITY = 16_384;
    private static final Metric[] METRICS = Metric.values();
    private static final long[] CURRENT = ENABLED ? new long[METRICS.length] : null;
    private static final long[] SAMPLES = ENABLED ? new long[CAPACITY * METRICS.length] : null;
    private static boolean recording = ENABLED;
    private static Phase phase = Phase.COLD;
    private static int frame;
    private static int rows;
    private static int dropped;
    private static long firstPass;
    private static long lastPassEnd;
    private static String poseName;
    private static boolean rebuildRequested;

    private FarSpriteProfile() {}

    static void register(RegisterClientCommandsEvent event) {
        if (!ENABLED) return;
        var command = Commands.literal("worldbox_sprite_profile");
        for (Phase next : Phase.values()) {
            if (next != Phase.COLD) {
                command.then(Commands.literal(next.name().toLowerCase(Locale.ROOT)).executes(context -> {
                    if (!recording || next.ordinal() != phase.ordinal() + 1) return 0;
                    phase = next;
                    rebuildRequested = next == Phase.REBUILD;
                    return 1;
                }));
            }
        }
        command.then(Commands.literal("stop").executes(context -> {
            if (!recording || phase != Phase.REBUILD) return 0;
            recording = false;
            try {
                dump();
                return 1;
            } catch (IOException error) {
                context.getSource().sendFailure(Component.literal("精灵采样写盘失败"));
                return 0;
            }
        }));
        command.then(Commands.literal("pose").then(Commands.argument("name", StringArgumentType.word())
                .executes(context -> {
                    String name = StringArgumentType.getString(context, "name");
                    if (recording || poseName != null || !name.matches("[a-z][a-z0-9-]{0,23}")) return 0;
                    poseName = name;
                    return 1;
                })));
        event.getDispatcher().register(command);
    }

    static void preFrame() {
        if (!recording) return;
        frame++;
        lastPassEnd = 0;
        Arrays.fill(CURRENT, 0);
        CURRENT[Metric.FRAME.ordinal()] = frame;
        CURRENT[Metric.PHASE.ordinal()] = phase.ordinal();
        CURRENT[Metric.DETAILS.ordinal()] = DETAILS ? 1 : 0;
        CURRENT[Metric.ANCHOR_CLOCK.ordinal()] = ANCHOR_CLOCK ? 1 : 0;
    }

    static void beginPass(boolean iris) {
        if (!recording) return;
        if (firstPass == 0) firstPass = System.nanoTime();
        CURRENT[Metric.PATH.ordinal()] = iris ? 2 : 1;
        count(Metric.PASSES);
    }

    static boolean takeRebuildRequest() {
        boolean requested = rebuildRequested;
        rebuildRequested = false;
        return requested;
    }

    static void viewProgress(float progress) {
        if (recording) CURRENT[Metric.VIEW_PROGRESS.ordinal()] = Math.round(progress * 1000.0f);
    }

    static void endPass(long passStart, long legacyNanos, boolean ready,
                        int trees, int houses, int treeDots, int cityDots) {
        if (!recording) return;
        lastPassEnd = System.nanoTime();
        CURRENT[Metric.PASS_NS.ordinal()] += lastPassEnd - passStart;
        CURRENT[Metric.G58_NS.ordinal()] += legacyNanos;
        CURRENT[Metric.READY.ordinal()] = ready ? 1 : 0;
        CURRENT[Metric.TREES.ordinal()] = trees;
        CURRENT[Metric.HOUSES.ordinal()] = houses;
        CURRENT[Metric.TREE_DOTS.ordinal()] = treeDots;
        CURRENT[Metric.CITY_DOTS.ordinal()] = cityDots;
    }

    static void postFrame() {
        if (!recording || firstPass == 0) return;
        if (rows == CAPACITY) {
            dropped++;
            return;
        }
        long end = System.nanoTime();
        CURRENT[Metric.ELAPSED_NS.ordinal()] = end - firstPass;
        if (lastPassEnd != 0) CURRENT[Metric.FRAME_TAIL_NS.ordinal()] = end - lastPassEnd;
        System.arraycopy(CURRENT, 0, SAMPLES, rows * METRICS.length, METRICS.length);
        rows++;
    }

    static long passClock() {
        return recording ? System.nanoTime() : 0;
    }

    static boolean detailing() {
        return DETAILS && recording;
    }

    static long clock() {
        return DETAILS ? passClock() : 0;
    }

    static long anchorClock() {
        return ANCHOR_CLOCK ? clock() : 0;
    }

    static void count(Metric metric) {
        if (recording) CURRENT[metric.ordinal()]++;
    }

    static void duration(Metric metric, long start) {
        if (start != 0) CURRENT[metric.ordinal()] += System.nanoTime() - start;
    }

    static void textureLookup(long start, boolean missing) {
        if (start == 0) return;
        long nanos = System.nanoTime() - start;
        CURRENT[Metric.TEXTURE_NS.ordinal()] += nanos;
        if (missing) {
            CURRENT[Metric.TEXTURE_MISS_NS.ordinal()] += nanos;
            count(Metric.TEXTURE_MISSES);
        }
    }

    static boolean evidenceEnabled() {
        return ENABLED;
    }

    static boolean wantsPose() {
        return poseName != null;
    }

    static void pose(Camera camera, Matrix4f view, Matrix4f projection, int width, int height,
                     float pixelScale, float perspective, float ortho, boolean iris,
                     float[] tree, float[] house, float[] city, float[] cityDot, VoxelSurface surface) {
        String name = poseName;
        poseName = null;
        var minecraft = Minecraft.getInstance();
        var position = camera.getPosition();
        JsonObject data = new JsonObject();
        data.addProperty("commit", COMMIT);
        data.addProperty("time", minecraft.level.getDayTime());
        data.addProperty("camera", position.x + "," + position.y + "," + position.z);
        data.addProperty("yaw", camera.getYRot());
        data.addProperty("pitch", camera.getXRot());
        data.addProperty("projection", Arrays.toString(projection.get(new float[16])));
        data.addProperty("view", Arrays.toString(view.get(new float[16])));
        data.addProperty("viewport", width + "x" + height);
        data.addProperty("framebuffer", minecraft.getWindow().getWidth() + "x" + minecraft.getWindow().getHeight());
        data.addProperty("path", iris ? "iris" : "classic");
        if (surface != null) {
            data.addProperty("terrain_lod", surface.lod());
            data.addProperty("fine_window", surface.fineX0() + "," + surface.fineZ0() + "," + surface.fineSpan());
        }
        data.addProperty("pixel_scale", pixelScale);
        data.addProperty("perspective_scale", perspective);
        data.addProperty("ortho_density", ortho);
        data.addProperty("tree", Arrays.toString(tree));
        data.addProperty("house", Arrays.toString(house));
        data.addProperty("city", Arrays.toString(city));
        data.addProperty("city_dot", Arrays.toString(cityDot));
        try {
            Files.writeString(directory().resolve(name + ".json"), data.toString(),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException error) {
            LogUtils.getLogger().error("无法写出精灵场景读数", error);
        }
    }

    private static Path directory() throws IOException {
        return Files.createDirectories(Minecraft.getInstance().gameDirectory.toPath().resolve("worldbox-sprite-profile"));
    }

    private static void dump() throws IOException {
        Path directory = directory();
        Path pending = directory.resolve("frames.csv.part");
        try (var writer = Files.newBufferedWriter(pending,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            writer.write("commit," + COMMIT);
            writer.newLine();
            writer.write("dropped," + dropped);
            writer.newLine();
            String separator = "";
            for (Metric metric : METRICS) {
                writer.write(separator + metric.name().toLowerCase(Locale.ROOT));
                separator = ",";
            }
            writer.newLine();
            for (int row = 0; row < rows; row++) {
                separator = "";
                for (int column = 0; column < METRICS.length; column++) {
                    writer.write(separator + SAMPLES[row * METRICS.length + column]);
                    separator = ",";
                }
                writer.newLine();
            }
        }
        Files.move(pending, directory.resolve("frames.csv"));
    }
}
