package com.yumo233.worldbox.client.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;

import net.minecraft.resources.ResourceLocation;

import com.yumo233.worldbox.WorldBoxMod;

/**
 * 种族清单（工单 §4）：数据驱动，运行时读 {@code <gameDir>/apricity/worldbox/races/*.json}。
 *
 * <p>加一个种族 = 丢一个 json（+ 一张实体贴图进资源包），不改代码。名下没有 json 的种族
 * 一律按人类处理（玩家皮肤头）。</p>
 */
public final class RaceProfiles {

    private static final Gson GSON = new Gson();

    private static Map<String, Race> races = Map.of();
    private static boolean loaded;

    private RaceProfiles() {}

    /** 一个种族：id、显示名、头像来源。 */
    public record Race(String id, String name, String avatar, String texture, int faceU, int faceV,
            int faceWidth, int faceHeight, String tint) {

        static Race from(RaceJson json) {
            String id = json.id == null ? "" : json.id.trim();
            String avatar = json.avatar == null ? "player" : json.avatar.trim().toLowerCase();
            List<Integer> face = json.face;
            int u = face != null && face.size() >= 4 ? face.get(0) : 8;
            int v = face != null && face.size() >= 4 ? face.get(1) : 8;
            int w = face != null && face.size() >= 4 ? face.get(2) : 8;
            int h = face != null && face.size() >= 4 ? face.get(3) : 8;
            return new Race(id, json.name == null ? id : json.name, avatar, json.texture, u, v, w, h,
                    json.tint);
        }
    }

    /** json 结构（字段名保持人类可读，不做缩写）。 */
    private static final class RaceJson {
        String id;
        String name;
        String avatar;
        String texture;
        List<Integer> face;
        String tint;

        @SerializedName("enabled")
        Boolean enabled;
    }

    /** 读一遍磁盘上的种族清单；文件坏了就跳过那一个，不影响别的种族。 */
    public static void reload() {
        Path dir = HudResources.racesDirectory();
        Map<String, Race> loaded = new LinkedHashMap<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                files.filter(path -> path.getFileName().toString().endsWith(".json"))
                        .sorted()
                        .forEach(path -> read(path, loaded));
            } catch (IOException exception) {
                WorldBoxMod.LOGGER.warn("worldbox 种族清单读取失败: {}", dir, exception);
            }
        }
        races = loaded;
        RaceProfiles.loaded = true;
    }

    private static void read(Path path, Map<String, Race> into) {
        try {
            RaceJson json = GSON.fromJson(Files.readString(path), RaceJson.class);
            if (json == null || json.id == null || json.id.isBlank()) {
                return;
            }
            if (Boolean.FALSE.equals(json.enabled)) {
                return;
            }
            Race race = Race.from(json);
            into.put(race.id(), race);
        } catch (Exception exception) {
            WorldBoxMod.LOGGER.warn("worldbox 种族文件解析失败: {}", path.getFileName(), exception);
        }
    }

    private static void ensureLoaded() {
        if (!loaded) {
            reload();
        }
    }

    /** 这个种族的头像要不要裁原版实体贴图；人类（或未知种族）返回 null，走玩家皮肤。 */
    public static ResourceLocation entityTexture(String raceId) {
        ensureLoaded();
        if (raceId == null || raceId.isBlank()) {
            return null;
        }
        Race race = races.get(raceId);
        if (race == null || race.texture() == null || race.texture().isBlank()) {
            return null;
        }
        if (!"entity".equals(race.avatar())) {
            return null;
        }
        try {
            return ResourceLocation.parse(race.texture());
        } catch (Exception exception) {
            WorldBoxMod.LOGGER.warn("worldbox 种族贴图坐标不合法: {} -> {}", raceId, race.texture());
            return null;
        }
    }

    /** 种族头像的 UV 窗口（贴图像素坐标，左上角 + 宽高）。 */
    public static int[] faceWindow(String raceId) {
        ensureLoaded();
        Race race = races.get(raceId);
        if (race == null) {
            return new int[] {8, 8, 8, 8};
        }
        return new int[] {race.faceU(), race.faceV(), race.faceWidth(), race.faceHeight()};
    }

    public static Map<String, Race> all() {
        ensureLoaded();
        return races;
    }
}