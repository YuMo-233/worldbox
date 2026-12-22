package com.yumo233.worldbox.build;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.archigenx.gen.BuildingTemplate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Item 447 P3: worldbox 自带的模板库 —— 把 ArchiGenX 5 个模板（default / timber / brick /
 * azalea / sand）+ Item 528 新增的群系模板（birch / jungle，worldbox 侧自有）
 * 与 template-index.json 打进本仓库资源
 * （{@code src/main/resources/data/worldbox/archigenx-templates/}），运行时用
 * {@link BuildingTemplate} 的公开构造器装载。选「打包」而非「运行时依赖 ArchiGenX 自带模板库」
 * 的理由见 docs/adr/0029-archigenx-template-packaging.md。
 *
 * <p><b>与锁件 jar 的字节级一致是硬门禁</b>：锁件 jar（archigenx 1.7.0，fetch-archigenx.sh
 * 里 SHA-256 锁死）里的模板内容一旦变，CI 会先被 SHA-256 挡住；本副本与锁件的一致性由两条路
 * 把门：{@code tools/check_archigenx_templates.py}（静态、无 JVM，build job 逐字节比对 jar 内
 * 条目与打包副本；Item 528 起锁件 5 份仍逐字节比对，worldbox 侧新增的群系模板单独做
 * schema/装载校验，判据不放宽）与本类装载时做的 schema 校验（GameTest 再逐份 JSON 深度比对）。</p>
 *
 * <p>加载失败一律抛异常（fail fast）：模板库是硬依赖，缺一份都别想悄悄降级。</p>
 */
public final class WorldboxTemplates {

    /** 本仓库打包的模板目录（jar 根下）。 */
    public static final String RESOURCE_DIR = "data/worldbox/archigenx-templates/";

    /** template-index.json 的资源路径。 */
    public static final String INDEX_RESOURCE = RESOURCE_DIR + "template-index.json";

    /** parts 必须存在的四个构件角色（全部模板齐备；新增群系模板同样要齐）。 */
    private static final String[] PART_ROLES = {"pillar", "wall", "door", "facade"};

    private static final Map<String, JsonObject> DOCUMENTS = new LinkedHashMap<>();
    private static final List<BuildingTemplate> TEMPLATES;

    static {
        JsonArray index = readJsonArray(INDEX_RESOURCE);
        List<BuildingTemplate> list = new ArrayList<>();
        Map<String, JsonObject> docs = new LinkedHashMap<>();
        for (JsonElement el : index) {
            String id = el.getAsString();
            JsonObject json = readJsonObject(RESOURCE_DIR + id + ".json");
            validate(id, json);
            docs.put(id, json);
            list.add(new BuildingTemplate(id, json));
        }
        if (list.isEmpty()) {
            throw new IllegalStateException("模板库为空：" + INDEX_RESOURCE);
        }
        DOCUMENTS.putAll(docs);
        TEMPLATES = Collections.unmodifiableList(list);
    }

    private WorldboxTemplates() {}

    /** 全部模板，按 template-index.json 的顺序。 */
    public static List<BuildingTemplate> all() {
        return TEMPLATES;
    }

    /** 模板 id 列表（index 顺序）。 */
    public static List<String> ids() {
        return new ArrayList<>(DOCUMENTS.keySet());
    }

    /** 按 id 取模板；不存在返回 null（调用方决定是否回退）。 */
    public static BuildingTemplate byId(String id) {
        for (BuildingTemplate t : TEMPLATES) {
            if (t.id.equals(id)) {
                return t;
            }
        }
        return null;
    }

    /** 打包的原始 JSON（与锁件 jar 深度比对用，见 ArchigenxTemplatePackGameTest）。 */
    public static JsonObject documentJson(String id) {
        return DOCUMENTS.get(id);
    }

    private static JsonArray readJsonArray(String path) {
        JsonElement el = JsonParser.parseString(readResource(path));
        if (el == null || !el.isJsonArray()) {
            throw new IllegalStateException(path + " 不是 JSON 数组");
        }
        return el.getAsJsonArray();
    }

    private static JsonObject readJsonObject(String path) {
        JsonElement el = JsonParser.parseString(readResource(path));
        if (el == null || !el.isJsonObject()) {
            throw new IllegalStateException(path + " 不是 JSON 对象");
        }
        return el.getAsJsonObject();
    }

    private static String readResource(String path) {
        try (InputStream in = WorldboxTemplates.class.getResourceAsStream("/" + path)) {
            if (in == null) {
                throw new IllegalStateException("模板资源缺失：" + path
                        + "（打包进 src/main/resources/data/worldbox/archigenx-templates/）");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取模板资源失败：" + path + " -> " + e, e);
        }
    }

    /**
     * Template schema 校验（docs/archigenx-template-schema.md 是同一份事实的人读版）：
     * 顶层必填键、width/height ≥ 1、parts 四个角色齐全且每格是 [x,y,z,blockId,states] 五元组。
     * 校验失败即抛，CI 当场红，不让坏模板混进生成管线。
     */
    private static void validate(String id, JsonObject json) {
        for (String key : new String[] {"formatVersion", "name", "width", "height", "roof", "eaves", "gable",
                "roofStyle", "floor", "ceiling", "parts"}) {
            if (!json.has(key) || json.get(key).isJsonNull()) {
                throw new IllegalStateException("模板 " + id + " 缺必填键：" + key);
            }
        }
        int width = json.get("width").getAsInt();
        int height = json.get("height").getAsInt();
        if (width < 1 || height < 1) {
            throw new IllegalStateException("模板 " + id + " 尺寸非法：width=" + width + " height=" + height);
        }
        if (!BuildingTemplate.validRoofStyle(json.get("roofStyle").getAsString())) {
            throw new IllegalStateException("模板 " + id + " 的 roofStyle 非法："
                    + json.get("roofStyle").getAsString());
        }
        JsonObject parts = json.getAsJsonObject("parts");
        for (String role : PART_ROLES) {
            if (!parts.has(role) || !parts.get(role).isJsonArray()) {
                throw new IllegalStateException("模板 " + id + " 的 parts 缺角色：" + role);
            }
            JsonArray cells = parts.getAsJsonArray(role);
            if (cells.isEmpty()) {
                throw new IllegalStateException("模板 " + id + " 的 parts." + role + " 为空");
            }
            for (JsonElement cell : cells) {
                if (!cell.isJsonArray() || cell.getAsJsonArray().size() != 5) {
                    throw new IllegalStateException("模板 " + id + " 的 parts." + role
                            + " 里有非五元组格：" + cell);
                }
                JsonElement blockId = cell.getAsJsonArray().get(3);
                if (!blockId.isJsonPrimitive() || !blockId.getAsJsonPrimitive().isString()
                        || blockId.getAsString().isEmpty()) {
                    throw new IllegalStateException("模板 " + id + " 的 parts." + role
                            + " 里 blockId 非法：" + cell);
                }
            }
        }
    }
}
