package com.yumo233.worldbox.gametest;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.archigenx.gen.BuildingTemplate;
import com.archigenx.gen.Generator;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.WorldboxTemplates;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModFileInfo;
import net.neoforged.neoforgespi.locating.IModFile;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Item 447 P3：打包模板库的判据（见 docs/adr/0029）。
 *
 * <ul>
 * <li>判据1：打包 index 恰好是锁件 jar 自带的 5 份模板（default/timber/brick/azalea/sand）；</li>
 * <li>判据2：每份模板 schema 完整（width/height ≥ 1、roofStyle 合法、parts 四角色齐全，
 *     由 {@link WorldboxTemplates} 装载时校验，失败即抛）；</li>
 * <li>判据3：打包副本与运行期 classpath 上锁件 jar 自带的
 *     {@code data/archigenx/templates/<id>.json} 深度相等——打包不许偏离锁件；</li>
 * <li>判据4：每份打包模板真跑生成出块（blueprint + plan，blocks > 0）。</li>
 * </ul>
 *
 * <p>CI 日志抓结论：grep "ArchigenxTemplatePack"。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ArchigenxTemplatePackGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 锁件 jar（archigenx 1.7.0）自带的模板 id，顺序与 template-index.json 一致。 */
    private static final String[] EXPECTED_IDS = {"azalea", "brick", "default", "sand", "timber"};

    /** ArchiGenX 的 mod id（见锁件 jar 的 META-INF/neoforge.mods.toml）。 */
    private static final String ARCHIGENX_MODID = "archigenx";

    private static final long SEED_BASE = 20261221L;
    private static final double CELL = 1.0d;

    private static void log(String line) {
        System.out.println("[ArchigenxTemplatePack] " + line);
        System.out.flush();
        LOGGER.info("[ArchigenxTemplatePack] {}", line);
    }

    /**
     * 读锁件 jar 里自带的模板。必须走 FML 的 {@link IModFile}：锁件是独立的 mod jar
     * （SecureJar），跨 jar 的 {@code Class#getResourceAsStream} 在测试类的类加载器上
     * 拿不到，只会静默返回 null（Item 447 P3 实测踩坑，见 ADR 0029）。
     */
    private static JsonObject readArchigenxJarTemplate(String id) {
        String rel = "data/archigenx/templates/" + id + ".json";
        // 路子一：FML 的 IModFile（SecureJar 文件系统），锁件 jar 注册成 mod 时走这条。
        try {
            IModFileInfo info = ModList.get().getModFileById(ARCHIGENX_MODID);
            if (info != null) {
                Path path = info.getFile().findResource("data", "archigenx", "templates", id + ".json");
                if (path != null && Files.exists(path)) {
                    try (InputStreamReader r = new InputStreamReader(Files.newInputStream(path), StandardCharsets.UTF_8)) {
                        return JsonParser.parseReader(r).getAsJsonObject();
                    }
                }
                log("IModFile.findResource 取不到 " + rel + "，改用锁件自身类的资源查找");
            } else {
                log("ModList 里找不到 " + ARCHIGENX_MODID + "，改用锁件自身类的资源查找");
            }
        } catch (Exception e) {
            log("IModFile 读 " + rel + " 失败，改用锁件自身类的资源查找：" + e);
        }
        // 路子二：用锁件自己的类（{@link Generator}）取资源——它和模板在同一个 jar / 模块里，
        // 天然看得到；绝对不能用本测试类的 getResourceAsStream（那是 worldbox 的模块，只看得到自己）。
        try (InputStream in = Generator.class.getResourceAsStream("/" + rel)) {
            if (in == null) {
                log("锁件自身类也找不到 " + rel);
                return null;
            }
            try (InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(r).getAsJsonObject();
            }
        } catch (Exception e) {
            log("读取 ArchiGenX jar 模板失败：" + id + " -> " + e);
            return null;
        }
    }

    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxhouse")
    public static void archigenx_template_pack(GameTestHelper helper) {
        // 判据1：打包 index 与锁件 jar 一致。
        List<String> ids = WorldboxTemplates.ids();
        helper.assertTrue(ids.size() == EXPECTED_IDS.length, "打包模板数应=" + EXPECTED_IDS.length + "，实=" + ids);
        for (String id : EXPECTED_IDS) {
            helper.assertTrue(ids.contains(id), "打包模板缺 id：" + id);
        }

        for (int i = 0; i < EXPECTED_IDS.length; i++) {
            String id = EXPECTED_IDS[i];

            // 判据2：装载即校验（WorldboxTemplates 静态块已跑过 schema 校验，这里复核关键字段）。
            BuildingTemplate t = WorldboxTemplates.byId(id);
            helper.assertTrue(t != null, "byId 取不到模板：" + id);
            helper.assertTrue(t.width > 0 && t.height > 0, "模板尺寸非法：" + id + " w=" + t.width + " h=" + t.height);
            helper.assertTrue(BuildingTemplate.validRoofStyle(t.roofStyle), "roofStyle 非法：" + id + " -> " + t.roofStyle);

            // 判据3：打包副本与锁件 jar 自带模板深度相等。
            JsonObject bundled = readArchigenxJarTemplate(id);
            helper.assertTrue(bundled != null,
                    "锁件 jar 里找不到自带模板（经 IModFile）：data/archigenx/templates/" + id + ".json");
            JsonObject packaged = WorldboxTemplates.documentJson(id);
            helper.assertTrue(packaged != null && packaged.equals(bundled),
                    "打包模板与锁件 jar 自带模板不一致：" + id);

            // 判据4：每份打包模板真跑出块。
            long seed = SEED_BASE + i;
            JsonArray bp = Generator.blueprint(seed);
            helper.assertTrue(bp != null && bp.size() > 0, "blueprint 为空：" + id + " seed=" + seed);
            Generator.Plan plan = Generator.plan(bp, new Generator.Params(seed, CELL, Math.max(1, t.width)), t);
            int blocks = plan.blocks() == null ? 0 : plan.blocks().size();
            helper.assertTrue(blocks > 0, "模板生成 0 块：" + id + " seed=" + seed);
            log("PASS id=" + id + " width=" + t.width + " height=" + t.height
                    + " roofStyle=" + t.roofStyle + " seed=" + seed + " blocks=" + blocks);
        }

        log("==== template pack 判据全过：5 份打包模板与锁件一致且真跑出块 ====");
        helper.succeed();
    }
}
