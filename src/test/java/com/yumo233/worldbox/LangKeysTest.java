package com.yumo233.worldbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.LogText;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.ResidentActivity;

/**
 * 语言键防漂移（Item 175）：{@code zh_cn.json} 与 {@code en_us.json} 的键集合必须一模一样，
 * 代码与页面里引用的每个键都必须两份都在。
 *
 * <p>为什么会漂：键是字符串，删一边、拼错一个字母、页面上手写一个新键，游戏里就原样印出
 * {@code worldbox.hud.xxx}，谁也不会报错。这个测试把「引用 → 语言文件」这条边钉死。</p>
 *
 * <p>扫描认得三种「引用」形态：① translator 调用（{@code Component.translatable(}、
 * {@code HudText.tr(}、{@code tr(}、{@code DiplomacyText.phrase(}）所在的语句里的 {@code "worldbox.…"}
 * 字面量；② 直接返回键的 switch 分支（{@code case OK -> "worldbox.setup.hint.ok"}）；
 * ③ 页面里的 {@code <translation>键</translation>}、{@code <title>键</title>} 与 {@code data-i18n="键"}。
 * 只认这三处，是为了不把 {@code -Dworldbox.sprites.off} 这类<b>系统属性名</b>误当语言键。
 * 以 {@code .} 结尾的是拼出来的前缀（{@code "worldbox.diplomacy.kind." + name}），不参与比对。</p>
 *
 * <p>反向（语言文件里有、没人引用）只打印警告不断言：{@code worldbox.configuration.*} 与键位名是给
 * NeoForge 自己按惯例取的，代码里搜不到属于正常。</p>
 */
class LangKeysTest {

    private static final List<String> LANGUAGES = List.of("zh_cn", "en_us");

    /** 语言键最小形状：{@code worldbox.} 开头，段内只允许小写字母、数字、下划线、点。 */
    private static final Pattern KEY_LITERAL = Pattern.compile("\"(worldbox\\.[a-z0-9_.]+)\"");

    /** translator 调用标记：出现它就说明同一语句里的 {@code "worldbox.…"} 是语言键。 */
    private static final Pattern TRANSLATOR_CALL = Pattern.compile(
            "translatable\\(|HudText\\.tr\\(|DiplomacyText\\.phrase\\(|\\btr\\(");

    /** 页面里的三种引用形态。 */
    private static final Pattern PAGE_KEY = Pattern.compile(
            "<translation>(worldbox\\.[a-z0-9_.]+)</translation>"
                    + "|<title>(worldbox\\.[a-z0-9_.]+)</title>"
                    + "|data-i18n=\"(worldbox\\.[a-z0-9_.]+)\"");

    @Test
    void languageFilesShareTheSameKeySet() throws IOException {
        Set<String> zh = langKeys("zh_cn");
        Set<String> en = langKeys("en_us");

        Set<String> onlyZh = new TreeSet<>(zh);
        onlyZh.removeAll(en);
        Set<String> onlyEn = new TreeSet<>(en);
        onlyEn.removeAll(zh);

        assertEquals(new TreeSet<>(), onlyZh, "zh_cn.json 有、en_us.json 缺的键：" + onlyZh);
        assertEquals(new TreeSet<>(), onlyEn, "en_us.json 有、zh_cn.json 缺的键：" + onlyEn);
        assertTrue(zh.size() > 100, "语言文件只读到 " + zh.size() + " 个键，读取方式坏了");
    }

    @Test
    void everyKeyUsedInCodeOrPagesExistsInBothLanguages() throws IOException {
        Set<String> used = new TreeSet<>();
        used.addAll(javaKeyReferences());
        used.addAll(pageKeyReferences());
        assertTrue(used.size() > 100, "只扫到 " + used.size() + " 处引用，扫描器坏了（路径或正则不对）");

        for (String language : LANGUAGES) {
            Set<String> keys = langKeys(language);
            List<String> missing = new ArrayList<>();
            for (String key : used) {
                if (!keys.contains(key)) {
                    missing.add(key);
                }
            }
            assertTrue(missing.isEmpty(), language + ".json 缺这些被引用的键：" + missing);
        }
    }

    @Test
    void creatureNamesAndActivitiesHaveTranslations() throws IOException {
        Set<String> required = new TreeSet<>();
        for (CreatureSpecies species : CreatureSpecies.ALL) {
            required.add("entity.worldbox." + species.entityId());
            required.add("worldbox.species." + species.key());
        }
        for (CreatureState state : CreatureState.values()) {
            required.add("worldbox.creature.activity." + state.name().toLowerCase(Locale.ROOT));
        }
        for (ResidentActivity activity : ResidentActivity.values()) required.add(activity.translationKey());

        for (String language : LANGUAGES) {
            Map<String, String> values = langValues(language);
            for (String key : required) {
                String translation = values.getOrDefault(key, "");
                assertFalse(translation.isBlank() || translation.equals(key),
                        language + " 缺少可显示的名称或行动翻译：" + key);
            }
        }
    }

    @Test
    void unusedKeysAreOnlyWarned() throws IOException {
        Set<String> used = new TreeSet<>();
        used.addAll(javaKeyReferences());
        used.addAll(pageKeyReferences());
        Set<String> unused = new TreeSet<>(langKeys("zh_cn"));
        unused.removeAll(used);
        unused.removeIf(key -> !key.startsWith("worldbox."));
        // 只警告：预留键、NeoForge 按惯例取的键（配置项 / 键位分类）都在这里
        System.out.println("[LangKeys] 语言文件里没人引用的键（可能是预留，不影响门禁）：" + unused);
    }

    /**
     * 带 {@code §} 颜色码的日志模板必须能解析成非空段落（Item 175 阶段二）。
     *
     * <p>语言文件里写的是 {@code §} 转义，游戏里原样印出来就是「§6宣战」，所以模板本身
     * 能不能被 {@link LogText#parse(String)} 切成「有文字的段 + 金色段」得钉死。这里只验模板，
     * 不验参数替换（参数是运行时拼的），要求：至少 10 条带码模板、解析后拼起来非空、不留 §、
     * 至少有一段挂颜色或加粗。</p>
     */
    @Test
    void styledLogTemplatesParseToNonEmptySegments() throws IOException {
        for (String language : LANGUAGES) {
            Map<String, String> values = langValues(language);
            List<String> styled = new ArrayList<>();
            for (Map.Entry<String, String> entry : values.entrySet()) {
                if (entry.getKey().startsWith("worldbox.log.") && entry.getValue().contains("§")) {
                    styled.add(entry.getKey());
                }
            }
            assertTrue(styled.size() >= 10,
                    language + " 带 § 的日志模板只有 " + styled.size() + " 条，模板丢了颜色码？" + styled);

            for (String key : styled) {
                String raw = values.get(key);
                List<LogText.Segment> segments = LogText.parse(raw);
                assertFalse(segments.isEmpty(), language + " 的 " + key + " 解析后没有任何段落：" + raw);
                StringBuilder joined = new StringBuilder();
                boolean hasStyle = false;
                for (LogText.Segment segment : segments) {
                    joined.append(segment.text());
                    String color = segment.colorName();
                    if ((color != null && !color.isEmpty()) || segment.bold()) {
                        hasStyle = true;
                    }
                    assertFalse(segment.text().contains("§"),
                            language + " 的 " + key + " 解析后段落里还留着 §：" + segment.text());
                }
                assertFalse(joined.toString().isEmpty(), language + " 的 " + key + " 解析后没有文字：" + raw);
                assertTrue(hasStyle, language + " 的 " + key + " 解析后没有任何带色/加粗的段：" + raw);
            }
        }
    }

    // ---------------------------------------------------------------- 扫描

    /** {@code src/main/java} 下每一条 translator 语句 / switch 分支里的语言键。 */
    private static Set<String> javaKeyReferences() throws IOException {
        Set<String> keys = new LinkedHashSet<>();
        Path root = projectDir().resolve("src/main/java");
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                Matcher matcher = KEY_LITERAL.matcher(source);
                while (matcher.find()) {
                    String key = matcher.group(1);
                    if (key.endsWith(".")) {
                        continue; // 拼出来的前缀，后面接枚举名
                    }
                    if (isTranslationContext(source.substring(statementStart(source, matcher.start()), matcher.start()))) {
                        keys.add(key);
                    }
                }
            }
        }
        return keys;
    }

    /** 语句开头：上一个 {@code ;} 或 {@code {} 之后（够看到 {@code Component.translatable(} 与 {@code case X ->}）。 */
    private static int statementStart(String source, int position) {
        int start = 0;
        for (int i = position - 1; i >= 0; i--) {
            char c = source.charAt(i);
            if (c == ';' || c == '{' || c == '}') {
                start = i + 1;
                break;
            }
        }
        return start;
    }

    private static boolean isTranslationContext(String leading) {
        return TRANSLATOR_CALL.matcher(leading).find() || leading.stripTrailing().endsWith("->");
    }

    /** 页面里的 {@code <translation>} / {@code <title>} / {@code data-i18n} 键。 */
    private static Set<String> pageKeyReferences() throws IOException {
        Set<String> keys = new LinkedHashSet<>();
        Path root = projectDir().resolve("src/main/resources/worldbox/pages");
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".html")).toList()) {
                String html = Files.readString(file, StandardCharsets.UTF_8);
                Matcher matcher = PAGE_KEY.matcher(html);
                while (matcher.find()) {
                    for (int group = 1; group <= matcher.groupCount(); group++) {
                        if (matcher.group(group) != null) {
                            keys.add(matcher.group(group));
                        }
                    }
                }
            }
        }
        return keys;
    }

    // ---------------------------------------------------------------- 读语言文件

    /** 读 {@code assets/worldbox/lang/<language>.json} 的键集合。 */
    private static Set<String> langKeys(String language) throws IOException {
        String resource = "assets/worldbox/lang/" + language + ".json";
        try (InputStream in = LangKeysTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "classpath 里没有 " + resource);
            return parseFlatKeys(new String(in.readAllBytes(), StandardCharsets.UTF_8), resource);
        }
    }

    /**
     * 两个语言文件必须是合法 JSON：少一个逗号，Minecraft 会整份丢掉，屏幕上所有文字原样印成键名，
     * 而按键逐行取值的测试照样能过（它只认行形状，不认整份结构）。
     */
    @Test
    void language_files_are_valid_json() throws IOException {
        for (String language : LANGUAGES) {
            String resource = "assets/worldbox/lang/" + language + ".json";
            try (InputStream in = LangKeysTest.class.getClassLoader().getResourceAsStream(resource)) {
                assertNotNull(in, "classpath 里没有 " + resource);
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                try {
                    assertTrue(com.google.gson.JsonParser.parseString(text).isJsonObject(),
                            resource + " 顶层不是 JSON 对象");
                } catch (RuntimeException e) {
                    fail(resource + " 不是合法 JSON（缺逗号会让整个文件失效、文字全印成键名）：" + e.getMessage());
                }
            }
        }
    }

    /**
     * 读 {@code assets/worldbox/lang/<language>.json} 的键值表（只给带 § 的模板用）。
     *
     * <p>值里的 {@code §}（JSON 转义）在这里还原成 {@code §}，不然测出来的模板和
     * 游戏里实际拿到的不一样。</p>
     */
    private static Map<String, String> langValues(String language) throws IOException {
        String resource = "assets/worldbox/lang/" + language + ".json";
        try (InputStream in = LangKeysTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "classpath 里没有 " + resource);
            Map<String, String> values = new LinkedHashMap<>();
            for (String rawLine : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String line = rawLine.strip();
                Matcher matcher = FLAT_LINE.matcher(line);
                if (!matcher.matches()) {
                    continue;
                }
                values.put(matcher.group(1), unescapeJson(matcher.group(2)));
            }
            assertTrue(values.size() > 100, resource + " 只读到 " + values.size() + " 条键值，读取方式坏了");
            return values;
        }
    }

    /** 平表一行的形状：{@code "键": "值"}，行尾可有逗号。 */
    private static final Pattern FLAT_LINE = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"(.*)\"\\s*,?");

    private static String unescapeJson(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\' || i + 1 >= value.length()) {
                out.append(c);
                continue;
            }
            char next = value.charAt(++i);
            switch (next) {
                case 'u' -> {
                    if (i + 4 < value.length()) {
                        out.append((char) Integer.parseInt(value.substring(i + 1, i + 5), 16));
                        i += 4;
                    } else {
                        out.append("\\u");
                    }
                }
                case 'n' -> out.append('\n');
                case 't' -> out.append('\t');
                case 'r' -> out.append('\r');
                default -> out.append(next);
            }
        }
        return out.toString();
    }

    /**
     * 这份语言文件是平的（一层对象、一个键一行），所以按行取键，不引 JSON 库：
     * 形状一变就当场红，不会静默退回空集合。
     */
    private static Set<String> parseFlatKeys(String json, String resource) {
        Set<String> keys = new TreeSet<>();
        for (String rawLine : json.split("\n")) {
            String line = rawLine.strip();
            if (line.isEmpty() || line.equals("{") || line.equals("}")) {
                continue;
            }
            int colon = line.indexOf(':');
            String head = colon < 0 ? "" : line.substring(0, colon);
            if (!head.startsWith("\"") || !head.endsWith("\"") || head.length() < 2) {
                fail(resource + " 不是平的一层键值表，这一行没解析出来：" + line);
                return keys;
            }
            keys.add(head.substring(1, head.length() - 1));
        }
        return keys;
    }

    /** 仓库根：测试的工作目录是工程根；顺着往上找一个有 {@code src/main/java} 的。 */
    private static Path projectDir() {
        Path dir = Paths.get("").toAbsolutePath();
        Path candidate = dir;
        for (int depth = 0; depth < 5 && candidate != null; depth++) {
            if (Files.isDirectory(candidate.resolve("src/main/java"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        fail("找不到 src/main/java —— 测试工作目录不是仓库根：" + dir);
        return dir;
    }
}
