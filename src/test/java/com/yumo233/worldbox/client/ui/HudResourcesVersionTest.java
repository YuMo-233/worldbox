package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Item 366：样式/页面资源版本号随内容升级。
 *
 * <p>原来重解包只看手工常量 {@link HudResources#UI_VERSION}，改了页/样式忘了 +1，存量安装就永远
 * 拿不到新 CSS。现在版本戳 = {@code UI_VERSION:内容指纹}，钉住四件事：</p>
 * <ol>
 *   <li>戳里带 {@code UI_VERSION} 与 64 位 SHA-256 指纹，且指纹覆盖 {@code UI_FILES} 里每个页面/样式；</li>
 *   <li>任一页面/样式改一个字节，指纹就变（内容驱动，不靠人记）；</li>
 *   <li>缺文件与空文件、缺不同文件，指纹都分得开；</li>
 *   <li>存量安装的纯数字版本号（{@code 27}）一律算不一致，要重解包；戳一致且文件齐才跳过。</li>
 * </ol>
 */
class HudResourcesVersionTest {
    @Test
    void everyPageStartsWithItsLocalStylesBeforeTheBody() throws IOException {
        for (String file : HudResources.UI_FILES) {
            if (!file.endsWith(".html")) continue;
            String page = HudResources.styledPage(file);
            assertFalse(page.contains("rel=\"stylesheet\""), file);
            assertTrue(page.indexOf("<style>") >= 0 && page.lastIndexOf("</style>") < page.indexOf("</head>"), file);
        }
    }

    private static final String PREFIX = "worldbox/pages/hud/";

    private static byte[] bytes(String resource) throws IOException {
        try (InputStream in = HudResourcesVersionTest.class.getClassLoader().getResourceAsStream(resource)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    private static Map<String, byte[]> bundled() throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        for (String file : HudResources.UI_FILES) {
            if ("version.txt".equals(file)) {
                continue;
            }
            byte[] data = bytes(PREFIX + file);
            assertNotNull(data, "classpath 里缺页面/样式：" + PREFIX + file);
            assertTrue(data.length > 0, "页面/样式是空文件：" + PREFIX + file);
            files.put(PREFIX + file, data);
        }
        return files;
    }

    @Test
    @DisplayName("版本戳 = 手工版本号 : 64 位内容指纹，且调用前后一致")
    void stampIsManualVersionPlusContentFingerprint() {
        String stamp = HudResources.versionStamp();
        String fingerprint = HudResources.computeUiFingerprint();
        assertTrue(fingerprint.matches("[0-9a-f]{64}"), "指纹应是 64 位小写十六进制：" + fingerprint);
        assertEquals(HudResources.UI_VERSION + ":" + fingerprint, stamp);
        assertEquals(stamp, HudResources.versionStamp(), "同一进程里版本戳要稳定");
        assertEquals(fingerprint, HudResources.computeUiFingerprint(), "同一进程里指纹要稳定");
    }

    @Test
    @DisplayName("指纹覆盖 UI_FILES 里每个页面/样式：改任一个字节指纹就变")
    void fingerprintChangesWhenAnyBundledFileChanges() throws IOException {
        Map<String, byte[]> files = bundled();
        String base = HudResources.fingerprint(files::get);
        assertEquals(base, HudResources.fingerprint(files::get));
        for (String file : HudResources.UI_FILES) {
            if ("version.txt".equals(file)) {
                continue;
            }
            String key = PREFIX + file;
            Map<String, byte[]> changed = new HashMap<>(files);
            byte[] original = files.get(key);
            byte[] mutated = Arrays.copyOf(original, original.length + 1);
            mutated[original.length] = ' ';
            changed.put(key, mutated);
            assertNotEquals(base, HudResources.fingerprint(changed::get),
                    "改了 " + file + " 却没有改变指纹（它没被算进去？）");
        }
    }

    @Test
    @DisplayName("缺文件、空文件、缺不同文件，指纹彼此分得开")
    void fingerprintDistinguishesMissingFromEmpty() throws IOException {
        Map<String, byte[]> files = bundled();
        String base = HudResources.fingerprint(files::get);
        String emptyHud = HudResources.fingerprint(key ->
                (PREFIX + "hud.css").equals(key) ? new byte[0] : files.get(key));
        String missingHud = HudResources.fingerprint(key ->
                (PREFIX + "hud.css").equals(key) ? null : files.get(key));
        String missingEnding = HudResources.fingerprint(key ->
                (PREFIX + "ending.css").equals(key) ? null : files.get(key));
        assertNotEquals(base, emptyHud);
        assertNotEquals(base, missingHud);
        assertNotEquals(emptyHud, missingHud, "缺文件与空文件不能用同一份指纹");
        assertNotEquals(missingHud, missingEnding, "缺哪个文件要分得开");
    }

    @Test
    @DisplayName("存量安装的纯数字版本号要重解包；戳一致且文件齐才跳过")
    void needsRefreshHandlesLegacyNumericVersion() {
        String wanted = HudResources.versionStamp();
        assertTrue(HudResources.needsRefresh("27", wanted, false), "老安装的纯数字版本号必须重解包");
        assertTrue(HudResources.needsRefresh(HudResources.UI_VERSION, wanted, false));
        assertTrue(HudResources.needsRefresh("", wanted, false));
        assertTrue(HudResources.needsRefresh(null, wanted, false));
        assertTrue(HudResources.needsRefresh("27:" + "0".repeat(64), wanted, false),
                "上一版内容留下的旧指纹要重解包");
        assertFalse(HudResources.needsRefresh(wanted, wanted, false));
        assertFalse(HudResources.needsRefresh("  " + wanted + "\n", wanted, false),
                "戳文件前后空白不该触发重解包");
        assertTrue(HudResources.needsRefresh(wanted, wanted, true), "页面文件缺了就要重解包");
    }
}
