package com.yumo233.worldbox.client.ui;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Function;

import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.loader.ClientLoader;

import net.neoforged.fml.loading.FMLPaths;

import com.yumo233.worldbox.WorldBoxMod;

/**
 * 把 jar 里的 AUI 页面、图标、种族数据释放到 {@code <gameDir>/apricity/worldbox/}（工单 §2）。
 *
 * <p>抄的是 yumoai 的 {@code YumoAiRuntime#extractPages()}：先比 {@code version.txt}，
 * 版本戳变了或缺文件才重拷；每个文件先写 {@code .tmp} 再原子替换，不会留下半个文件。</p>
 *
 * <p>图标只存一份：{@code assets/worldbox/textures/gui/icons/*.png} 既是 MC 纹理管理器给
 * 世界名牌加载的图，也在这里复制成 AUI 页面能 {@code <img src>} 的文件。图都是 72×72 的
 * 原创像素图（绘图源在 {@code tools/paint_worldbox_icons.py}），按目标尺寸缩着画。</p>
 */
public final class HudResources {

/**
     * 改了页面/图标就要 +1，客户端下次启动会重拷。
     * v5 两条线各改了一次（放置确认面板页 item 138 / 图标换 72×72 高清 Twemoji + hud.css 去 pixelated），
     * 合并后统一提到 v6，保证手上已经是 v5 的客户端会把图标与 css 重拷一遍；
     * v6 同时加了「对局设置界面」页 {@code setup.html}；
     * v7 加了「外交面板」页 {@code diplomacy.html} 与配套 css。
     * v12 = 对局设置卡的卡头换成「标题 + 括号明细」（setup.html 的 {@code val-*} 换成
     * {@code title-*}/{@code detail-*}，hud.css 的 {@code .wb-card-val} 换成 {@code .wb-card-detail}）。
     * v13 = 明细对齐改钉底边（去掉 globalSpeed 卡的明细节点、颜色换成灰色注解系）。
     * v14 = 明细字号比标题矮一档（9→8 / 13→12），hud.css 的 {@code .wb-card-detail} 两处字号。
     * v15 = 放置确认面板按词换行（item 138）：place.html 加 {@code aui-hyphen-break} meta，
     * hud.css 的 {@code .wb-place .wb-hint} 由 {@code break-all} 改 {@code normal}。
     * v16 = 外交面板加「我的宗主 / 我的附庸」两栏、联盟与停战行池 3 → 8（item 216）。
     * v17 = 这两栏挪到面板最上面（放底部会被 max-height 裁在屏幕外），item 216 云端判据的可见性修正。
     * v18 = 栏位标签列宽按实测字宽下发（不再写死 40px，`My overlord` 曾被切成 `My overl**`）、
     * 五栏空着时显示「暂无」占位（item 216 打回）。
     * v19 = 上帝面板（Item 200）：新增 {@code god.html} 与 hud.css 的 {@code .wb-god*} 段
     * （master 上编号是 16，与 item 216 的 16 撞号，合并时顺延到这里）。
     * v20 = 联盟行行首加握手图标（{@code ally.png} 首次被页面引用）、联盟行改成「图标 + 文字」两段，
     * 选城面板的联盟行行首也加同一个图标（item 188）。
     * v21 = 地图图层常驻行（Item 242）：新增 {@code maplayer.html} 与 hud.css 的 {@code .wb-maplayer*}
     * / {@code .wb-legend*} 段（底部缩放补偿的页也一起补上）。
     * v22 = 上帝面板能力格换高清 emoji 图标（item 245）：god.html 的格子由文字改 {@code <img>}，
     * 新增 12 张 72×72 Twemoji（{@code god-*.png}，与 {@code com.yumo233.worldbox.god.GodActionKind}
     * 一一对应），hud.css 加图标 / 悬停名 / 快捷栏名条 / 近景详情面板的样式。
     * v23 = item 245 收回订正：4 张图标的码点改回主人指定的那四个（抹平 {@code 1f3d5}、
     * 扩地 {@code 1f310}、地震 {@code 1f30b}、关门 {@code 1f6aa}），老安装要重解包。
     * v24 = 新增终局结算页 {@code ending.html} 与独立样式 {@code ending.css}。
     * v26 = 「清空重来」二次确认（Item 328）：setup.html 高级区新增 {@code ui-reset} 按钮与
     * {@code ui-reset-confirm} 提示行，页面内容变了必须升版重解包。
     * v27 = 开局实验预设（Item 322）：setup.html 加一排 {@code scene-*} 按钮与
     * hud.css 的 {@code .wb-start-presets} 段，页面内容变了必须升版重解包。
     * v29 = Item 414 退役左侧重复选择面板：删掉 {@code selection.html} 与 hud.css 的 {@code .wb-panel} 段，
     * 事件日志顶边从「城市信息下面」改成固定 50（左上只剩日志一块）。
     * Item 366 起重解包不再只靠这个号：{@link #versionStamp()} 把 {@code UI_VERSION} 与
     * {@link #UI_FILES} 的内容指纹拼成版本戳写进 {@code hud/version.txt}，页面/样式改一个字节
     * 戳就变，存量安装下次启动自动重拷；这里只在要强制所有客户端重解包时手工 +1。
     */
    // Item 384 Phase C 没改 HUD 页面，但 Phase B 之后的行号/指纹口径照规矩再升一版，防旧包串页。
    // Item 416 改了王座栏与联盟图例的页面 / 样式，按 Item 366 的规矩手工升一版，防旧包串页。
    public static final String UI_VERSION = "40";

    private static final String VERSION_FILE = "version.txt";
    private static final String JAR_UI_PREFIX = "worldbox/pages/hud/";
    private static final String APRICITY_ROOT = "apricity/worldbox/";

    /** 页面（相对 {@code apricity/worldbox/hud/}）。 */
    static final List<String> UI_FILES = List.of(
            "status.html",
            "eventlog.html",
            "panel.html",
            "place.html",
            "setup.html",
            "diplomacy.html",
            "trial.html",
            "setup-map.css",
            "realm-question.html",
            // Item 200：上帝面板（沙盘里有权限时常驻显示）
            "god.html",
            // Item 242：地图图层常驻行（一行当前图层 + 联盟图例）
            "maplayer.html",
            // Item 373 Phase 2B：王座顶栏 + 加冕演出 + 战报演出（独立文档，样式并进 hud.css）
            "royal.html",
            "ending.html",
            "ending.css",
            "hud.css",
            VERSION_FILE);

    /** AUI 页面里用到的图标名（图源是 assets 里的同一批 PNG）。 */
    private static final List<String> ICON_NAMES = List.of(
            "player-food", "player-gather", "player-expand", "player-hunt",
            "player-war", "player-work", "player-research", "player-mine",
            "player-field", "player-attack", "player-wood", "player-ore",
            "day", "speed", "city", "army", "clock", "population", "food", "happiness",
            "tech", "tier", "walls", "territory", "troops", "target", "crown", "ally",
            "grip", "caret-down", "caret-up",
            // Item 245：上帝面板 12 个能力图标（GodActionKind#iconName 生成同样的名字）
            "god-sculpt-raise", "god-sculpt-lower", "god-sculpt-flatten", "god-sculpt-undo",
            "god-settle", "god-order-expand", "god-order-attack", "god-disaster-fire",
            "god-disaster-plague", "god-disaster-quake", "god-view-god-on", "god-view-god-off");

    /** 开合图标独立于翻译文本，避免每帧重新加载相同的图片。 */
    static void updateCaret(Element icon, boolean open) {
        if (icon == null) return;
        String src = open ? "/worldbox/icons/caret-up.png" : "/worldbox/icons/caret-down.png";
        if (!src.equals(icon.getAttribute("src"))) {
            icon.setAttribute("src", src);
        }
    }

    /** 种族数据（相对 {@code apricity/worldbox/races/}）。 */
    private static final List<String> RACE_FILES = List.of("human.json", "zombie.json", "skeleton.json",
            "pillager.json");

    private static boolean extracted;

    /** 页面/样式内容指纹缓存：同一进程里 classpath 不变，只算一次。 */
    private static volatile String cachedFingerprint;

    private HudResources() {}

    public static Path root() {
        return FMLPaths.GAMEDIR.get().resolve(APRICITY_ROOT);
    }

    public static Path racesDirectory() {
        return root().resolve("races");
    }

    public static Path iconsDirectory() {
        return root().resolve("icons");
    }

    /**
     * 释放资源。返回 true 表示写过文件，调用方要 {@link ClientLoader#reloadResources()}。
     * 每个客户端进程只干一次。
     */
    public static boolean ensureExtracted() {
        if (extracted) {
            return false;
        }
        extracted = true;
        Path root = root();
        boolean changed = false;
        try {
            Files.createDirectories(root.resolve("hud"));
            Files.createDirectories(iconsDirectory());
            Files.createDirectories(racesDirectory());
            Path hudDirectory = root.resolve("hud");
            String wanted = versionStamp();
            String current = readString(hudDirectory.resolve(VERSION_FILE));
            boolean missing = false;
            for (String file : UI_FILES) {
                if (!Files.isRegularFile(hudDirectory.resolve(file))) {
                    missing = true;
                    break;
                }
            }
            if (needsRefresh(current, wanted, missing)) {
                for (String file : UI_FILES) {
                    if (VERSION_FILE.equals(file)) {
                        continue;
                    }
                    if (file.endsWith(".html")) {
                        changed |= writeString(hudDirectory.resolve(file), styledPage(file));
                    } else {
                        changed |= copyClasspath(JAR_UI_PREFIX + file, hudDirectory.resolve(file));
                    }
                }
                changed |= writeString(hudDirectory.resolve(VERSION_FILE), wanted);
            }
            for (String name : ICON_NAMES) {
                changed |= copyClasspath("assets/worldbox/textures/gui/icons/" + name + ".png",
                        iconsDirectory().resolve(name + ".png"));
            }
            for (String file : RACE_FILES) {
                changed |= copyClasspath("worldbox/races/" + file, racesDirectory().resolve(file));
            }
        } catch (IOException exception) {
            WorldBoxMod.LOGGER.warn("worldbox AUI 资源释放失败", exception);
            return false;
        }
        return changed;
    }

    /**
     * 资源版本戳 = 手工版本号 + 页面/样式内容指纹（{@code UI_VERSION:sha256}）。
     *
     * <p>指纹按 {@link #UI_FILES}（不含 {@code version.txt} 本身，它就是装这个戳的）逐项取 jar 里的
     * 字节算出：改了任一页面或样式，戳就变，客户端下次启动自动重解包。</p>
     */
    static String versionStamp() {
        String fingerprint = cachedFingerprint;
        if (fingerprint == null) {
            fingerprint = computeUiFingerprint();
            cachedFingerprint = fingerprint;
        }
        return UI_VERSION + ":" + fingerprint;
    }

    /** 对 jar 里当前的页面/样式算 SHA-256（小写十六进制）。 */
    static String computeUiFingerprint() {
        return fingerprint(HudResources::readClasspathBytes);
    }

    /**
     * 指纹本体：按 {@link #UI_FILES} 顺序把「文件名 + 长度 + 字节」喂给 SHA-256；
     * 读不到的项单独打缺文件标记（与空文件区分）。
     */
    static String fingerprint(Function<String, byte[]> reader) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String file : UI_FILES) {
                if (VERSION_FILE.equals(file)) {
                    continue;
                }
                byte[] bytes = reader.apply(JAR_UI_PREFIX + file);
                digest.update(file.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                if (bytes == null) {
                    digest.update((byte) 0);
                } else {
                    digest.update((byte) 1);
                    digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                    digest.update(bytes);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JVM 缺少 SHA-256", exception);
        }
    }

    /** 戳不一致（含存量安装的纯数字版本号）或页面文件缺了，就要重解包。 */
    static boolean needsRefresh(String recordedStamp, String wantedStamp, boolean anyUiFileMissing) {
        if (anyUiFileMissing) {
            return true;
        }
        return !wantedStamp.equals(recordedStamp == null ? "" : recordedStamp.trim());
    }

    private static byte[] readClasspathBytes(String resource) {
        try (InputStream stream = HudResources.class.getClassLoader().getResourceAsStream(resource)) {
            return stream == null ? null : stream.readAllBytes();
        } catch (IOException exception) {
            return null;
        }
    }

    // AUI 异步解析 link，可能在 CSS 到达前就绘制文字。只在释放本地模板时展开，
    // 保持样式顺序，避免每次开面板重复读取外部文件。
    static String styledPage(String file) throws IOException {
        String page = requiredText(file);
        for (String css : UI_FILES) {
            if (!css.endsWith(".css")) continue;
            String link = "<link rel=\"stylesheet\" href=\"" + css + "\">";
            if (page.contains(link)) page = page.replace(link, "<style>\n" + requiredText(css) + "\n</style>");
        }
        return page;
    }

    private static String requiredText(String file) throws IOException {
        byte[] bytes = readClasspathBytes(JAR_UI_PREFIX + file);
        if (bytes == null) throw new IOException("缺少界面资源 " + file);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String readString(Path path) {
        try {
            return Files.isRegularFile(path) ? Files.readString(path) : "";
        } catch (IOException exception) {
            return "";
        }
    }

    private static boolean writeString(Path path, String text) throws IOException {
        Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
        Files.writeString(tmp, text);
        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
        return true;
    }

    /** 拷一个 classpath 资源，内容一样就跳过。 */
    private static boolean copyClasspath(String resource, Path target) throws IOException {
        if (Files.isRegularFile(target) && Files.size(target) > 0 && sameAsClasspath(resource, target)) {
            return false;
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try (InputStream stream = HudResources.class.getClassLoader().getResourceAsStream(resource)) {
            if (stream == null) {
                WorldBoxMod.LOGGER.warn("worldbox AUI 资源缺失: {}", resource);
                return false;
            }
            Files.copy(stream, tmp, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        return true;
    }

    private static boolean sameAsClasspath(String resource, Path target) {
        try (InputStream stream = HudResources.class.getClassLoader().getResourceAsStream(resource)) {
            if (stream == null) {
                return false;
            }
            return java.util.Arrays.equals(stream.readAllBytes(), Files.readAllBytes(target));
        } catch (IOException exception) {
            return false;
        }
    }
}
