package com.yumo233.worldbox.tools;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

import com.archigenx.gen.Generator;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import com.yumo233.worldbox.build.BlueprintSeeds;
import com.yumo233.worldbox.build.HouseTypeCatalog;

/**
 * Item 687 预烘焙工具（云端专用，仿 {@link ArchigenxBench} 的 JavaExec 链路，本机不起 JVM 别跑）：
 * 离线用 {@code Generator.blueprint} 把 {@link BlueprintSeeds#allFull()} 覆盖的全矩阵
 * (group 群系组 × tier × typeOrdinal 建筑类型 × index) 各自独立户型烘成资源 JSON，
 * 打进 jar 后运行时只读、零 ONNX 推理。
 *
 * <p>输出（outDir，默认 {@code build/archigenx-blueprints}）：</p>
 * <ul>
 *   <li>{@code bp-<seed>.json}——每户型的蓝图 JSON 数组（Gson 序列化，确定性，两次跑字节一致）；</li>
 *   <li>{@code index.json}——烘焙清单：schema / seed 公式 / 各 tier 容量 / 每条目的
 *       group、tier、typeOrdinal、index、seed、文件路径、sha256、字节数、块数、buildingType 标签。
 *       清单确定性排序、无时间戳，是确定性门禁的基准。</li>
 * </ul>
 *
 * <p>buildingType 标签对齐 Item 534/687 类型目录：每条目按自身 typeOrdinal 打标签
 * （0=residential、1=civic、2=dining、3=living），四类各自独立烘焙、种子不共用。</p>
 *
 * <p>任何户型生成失败、蓝图为空、或输出无法写出：打 BAKE FAIL 并退出码 1，CI 直接红。
 * CI 日志认 BAKE 行；门禁另有「两次烘焙字节一致」与「仓库内产物与重烘焙字节一致」两道。</p>
 */
public final class ArchigenxBake {

    private static final Gson GSON = new Gson();

    /** jar 内资源子目录（BlueprintStore 的读取前缀，去掉开头斜杠）。 */
    private static final String RESOURCE_SUBDIR = "data/worldbox/archigenx-blueprints";
    private static final String NAME_PREFIX = "bp-";
    private static final String SUFFIX = ".json";
    private static final String INDEX_NAME = "index.json";

    /** 建筑类型名（typeOrdinal → 小写名），对齐 HouseTypeCatalog.BuildingType 词汇表。 */
    private static String buildingTypeName(int typeOrdinal) {
        return HouseTypeCatalog.BuildingType.values()[typeOrdinal].name().toLowerCase(java.util.Locale.ROOT);
    }

    private ArchigenxBake() {}

    public static void main(String[] args) {
        Path outDir = Path.of(args.length > 0 ? args[0] : "build/archigenx-blueprints");
        System.out.println("BAKE start: out=" + outDir + " entries=" + BlueprintSeeds.countFull());
        System.out.flush();

        // 纯 JavaExec 里没有 FML 的 mod 加载期。blueprint(seed) 是纯 ONNX，不读 MC registry，
        // bootstrap 失败也不影响；照 bench 的惯例 try 一下、失败只记一行。
        long tb = System.nanoTime();
        try {
            net.minecraft.server.Bootstrap.bootStrap();
            System.out.println("BAKE bootstrap ms=" + (System.nanoTime() - tb) / 1_000_000L);
        } catch (Throwable t) {
            System.out.println("BAKE bootstrap WARN: " + t);
        }
        System.out.flush();

        try {
            Files.createDirectories(outDir);
        } catch (Exception e) {
            System.out.println("BAKE FAIL 输出目录创建失败 " + outDir + " " + e);
            System.exit(1);
            return;
        }
        cleanPrevious(outDir);

        List<JsonObject> entries = new ArrayList<>();
        long totalBytes = 0;
        long tAll = System.nanoTime();
        for (BlueprintSeeds.FullEntry e : BlueprintSeeds.allFull()) {
            long t0 = System.nanoTime();
            try {
                JsonArray bp = Generator.blueprint(e.seed());
                if (bp == null || bp.isEmpty()) {
                    System.out.println("BAKE FAIL seed=" + e.seed() + " 蓝图为空（tier=" + e.tier()
                            + " index=" + e.index() + "）");
                    System.exit(1);
                    return;
                }
                Path file = outDir.resolve(NAME_PREFIX + e.seed() + SUFFIX);
                byte[] bytes = (GSON.toJson(bp) + "\n").getBytes(StandardCharsets.UTF_8);
                Files.write(file, bytes);
                totalBytes += bytes.length;

                JsonObject entry = new JsonObject();
                entry.addProperty("group", e.group());
                entry.addProperty("tier", e.tier());
                entry.addProperty("typeOrdinal", e.typeOrdinal());
                entry.addProperty("index", e.index());
                entry.addProperty("seed", e.seed());
                entry.addProperty("file", RESOURCE_SUBDIR + "/" + file.getFileName().toString());
                entry.addProperty("sha256", sha256Hex(bytes));
                entry.addProperty("bytes", bytes.length);
                entry.addProperty("blocks", bp.size());
                entry.addProperty("buildingType", buildingTypeName(e.typeOrdinal()));
                entries.add(entry);

                System.out.println("BAKE group=" + e.group() + " tier=" + e.tier() + " type=" + e.typeOrdinal()
                        + " index=" + e.index() + " seed=" + e.seed()
                        + " blocks=" + bp.size() + " bytes=" + bytes.length
                        + " ms=" + (System.nanoTime() - t0) / 1_000_000L);
            } catch (Throwable th) {
                StringWriter sw = new StringWriter();
                th.printStackTrace(new PrintWriter(sw));
                System.out.println("BAKE FAIL seed=" + e.seed() + "\n" + sw);
                System.exit(1);
                return;
            }
            System.out.flush();
        }

        // index.json：确定性排序（按 allFull() 插入序：可达通道→连续性通道→覆盖填充）+ 无时间戳，保证两次烘焙字节一致。
        JsonObject index = new JsonObject();
        index.addProperty("schema", 2);
        index.addProperty("item", "687");
        index.addProperty("seedBase", BlueprintSeeds.SEED_BASE);
        index.addProperty("seedFormula",
                "splitmix64(SEED_BASE + A*(group*4+tier) + C1*(typeOrdinal*16+index_mod_cap))，A=0x9E3779B97F4A7C15，C1=0xBF58476D1CE4E5B9，见 BlueprintSeeds.seedFull");
        index.addProperty("groupCount", BlueprintSeeds.GROUP_COUNT);
        index.addProperty("capSource", "CityPlots.HOUSE_CAP");
        JsonObject caps = new JsonObject();
        for (int tier = BlueprintSeeds.MIN_TIER; tier <= BlueprintSeeds.MAX_TIER; tier++) {
            caps.addProperty(String.valueOf(tier), BlueprintSeeds.capForTier(tier));
        }
        index.add("cap", caps);
        index.addProperty("total", entries.size());
        index.addProperty("buildingTypeNote",
                "Item 687 全矩阵：group(群系组)×tier×typeOrdinal(0住宅/1市政/2餐饮/3生活)×index 各自独立烘焙，buildingType 为该条目建筑类型标签");
        JsonArray arr = new JsonArray();
        for (JsonObject entry : entries) {
            arr.add(entry);
        }
        index.add("houses", arr);
        byte[] indexBytes = (GSON.toJson(index) + "\n").getBytes(StandardCharsets.UTF_8);
        try {
            Files.write(outDir.resolve(INDEX_NAME), indexBytes);
        } catch (Exception ex) {
            System.out.println("BAKE FAIL index.json 写出失败 " + ex);
            System.exit(1);
            return;
        }
        totalBytes += indexBytes.length;

        System.out.printf(java.util.Locale.ROOT,
                "BAKE summary entries=%d total_bytes=%d total_ms=%d out=%s%n",
                entries.size(), totalBytes, (System.nanoTime() - tAll) / 1_000_000L, outDir);
        System.out.flush();
    }

    /** 只清本工具的历史产物（bp-*.json 与 index.json），不碰目录里的其他文件。 */
    private static void cleanPrevious(Path outDir) {
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(outDir)) {
            for (Path p : ds) {
                String name = p.getFileName().toString();
                if (name.startsWith(NAME_PREFIX) && name.endsWith(SUFFIX) || name.equals(INDEX_NAME)) {
                    Files.deleteIfExists(p);
                }
            }
        } catch (Exception e) {
            System.out.println("BAKE WARN 清理旧产物失败（继续写）" + outDir + " " + e);
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
