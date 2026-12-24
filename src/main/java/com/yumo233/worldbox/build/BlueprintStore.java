package com.yumo233.worldbox.build;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;

/**
 * Item 529 预烘焙蓝图的运行时读取：按 {@link BlueprintSeeds} 派生的 seed 读 jar 内烘焙资源
 * {@code data/worldbox/archigenx-blueprints/bp-&lt;seed&gt;.json}，返回原始 JsonArray。
 *
 * <p>运行时只读、零推理：产物是离线 {@code Generator.blueprint} 的输出，打包进 jar。
 * 缺失或解析失败返回 {@code null}，调用方（{@link ArchigenxHouses#blueprint(long)}）回退
 * 在线 ONNX——这是烘焙资源缺失时的最后兜底，正常发行包不应走到。</p>
 */
public final class BlueprintStore {

    private static final String RESOURCE_DIR = "/data/worldbox/archigenx-blueprints/";
    private static final String NAME_PREFIX = "bp-";
    private static final String SUFFIX = ".json";

    private static final ConcurrentHashMap<Long, JsonArray> CACHE = new ConcurrentHashMap<>();
    /** 已打过告警的 seed，缺失只 WARN 一次，避免每栋房刷屏。 */
    private static final Set<Long> WARNED = ConcurrentHashMap.newKeySet();

    private BlueprintStore() {}

    /** 按 seed 读预烘焙蓝图；缺失/解析失败返回 null。 */
    public static JsonArray load(long seed) {
        JsonArray cached = CACHE.get(seed);
        if (cached != null) {
            return cached;
        }
        String path = RESOURCE_DIR + NAME_PREFIX + seed + SUFFIX;
        JsonArray parsed = null;
        try (InputStream in = BlueprintStore.class.getResourceAsStream(path)) {
            if (in != null) {
                byte[] bytes = in.readAllBytes();
                parsed = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonArray();
            } else if (WARNED.add(seed)) {
                System.out.println("ARCHIGENX WARN 预烘焙蓝图缺失，回退在线 ONNX: " + path);
            }
        } catch (Exception e) {
            if (WARNED.add(seed)) {
                System.out.println("ARCHIGENX WARN 预烘焙蓝图解析失败，回退在线 ONNX: " + path + " " + e);
            }
        }
        if (parsed != null) {
            CACHE.put(seed, parsed);
        }
        return parsed;
    }
}
