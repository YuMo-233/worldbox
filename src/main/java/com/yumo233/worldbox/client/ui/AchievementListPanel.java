package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 成就列表（Item 304）：AUI 页 {@code worldbox/hud/achievements.html}，固定 5 行。
 *
 * <p>5 行<b>静态写在页面里</b>（{@code #ach-row-0..4}），不按数据动态建 DOM：名册就是
 * {@link AchievementCatalog} 那 5 个，跨版本截图能一行一行对。没解锁的行挂
 * {@code wb-ach-locked} 置灰，右边写「未达成」。</p>
 *
 * <p><b>什么时候显示</b>：默认自动（AUTO）—— 有结算数据、有成就数据、或夹具在跑时才出现，
 * 平时不占屏；{@code /worldbox achievements on|off} 可强制显示 / 藏起来（拍图要用）。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class AchievementListPanel {

    /** AUI 页面路径（和 {@code HudResources} 的解压目录对齐）。 */
    public static final String PATH = "worldbox/hud/achievements.html";

    private static final String HIDDEN = "wb-hidden";
    private static final String LOCKED = "wb-ach-locked";

    /** 显示模式：默认自动，命令行可强制。 */
    public enum Mode {
        /** 有数据（或夹具）才显示。 */
        AUTO,
        /** 强制显示（没数据就是 5 行全灰）。 */
        ON,
        /** 强制藏起来。 */
        OFF
    }

    private static Mode mode = Mode.AUTO;

    private static Document doc;
    private static String writtenKey = "";
    private static long generation = -1L;
    private static int retryCooldown;
    private static boolean warned;

    private AchievementListPanel() {}

    public static Mode mode() {
        return mode;
    }

    public static void setMode(Mode next) {
        Mode wanted = next == null ? Mode.AUTO : next;
        if (wanted != mode) {
            mode = wanted;
            writtenKey = "";
            WorldBoxMod.LOGGER.info("[worldbox] 成就列表模式={}", mode.name());
        }
    }

    /** 每客户端 tick 调一次（由 {@link EndingHud#tick()} 驱动）。 */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            detach();
            return;
        }
        if (!shouldShow()) {
            detach();
            return;
        }
        if (!ensureDocument()) {
            return;
        }
        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            generation = refresh;
            writtenKey = "";
        }
        String wanted = contentKey();
        if (wanted.equals(writtenKey)) {
            return;
        }
        writtenKey = wanted;
        write();
    }

    /** AUTO 下的显隐判据。 */
    private static boolean shouldShow() {
        return switch (mode) {
            case ON -> true;
            case OFF -> false;
            case AUTO -> EndingClientState.isPreview()
                    || EndingClientState.hasEnding()
                    || !EndingClientState.achievements().isEmpty();
        };
    }

    public static void detach() {
        if (doc != null) {
            ApricityUI.removeDocument(PATH);
        }
        doc = null;
        writtenKey = "";
        generation = -1L;
        retryCooldown = 0;
        warned = false;
    }

    public static boolean available() {
        return doc != null && doc.isActive();
    }

    private static boolean ensureDocument() {
        if (doc != null && doc.isActive()) {
            return true;
        }
        if (retryCooldown > 0) {
            retryCooldown--;
            return false;
        }
        doc = Document.create(PATH);
        if (doc == null) {
            doc = null;
            retryCooldown = 100;
            if (!warned) {
                warned = true;
                WorldBoxMod.LOGGER.warn("worldbox 成就列表页面没建出来（{}），先不显示", PATH);
            }
            return false;
        }
        generation = -1L;
        return true;
    }

    private static String contentKey() {
        return generation + "|" + HudText.language() + "|" + EndingClientState.describeCatalog()
                + "|" + unlockedDays();
    }

    /** 解锁天数也参与去抖键：同一条成就的天数变了也要重写（不然停在旧数字）。 */
    private static String unlockedDays() {
        StringBuilder text = new StringBuilder();
        for (AchievementCatalog.Entry entry : AchievementCatalog.entries()) {
            AchievementInfo info = EndingClientState.find(entry.id());
            text.append(entry.id()).append('=').append(info == null ? -1 : info.unlockedDay()).append(';');
        }
        return text.toString();
    }

    private static void write() {
        Element root = doc.getElementById("achievements");
        if (root == null) {
            WorldBoxMod.LOGGER.warn("worldbox 成就列表页面缺 #achievements（{}）", PATH);
            return;
        }
        root.getClassList().remove(HIDDEN);
        int unlocked = EndingClientState.unlockedCount();
        setText("ach-count", HudText.tr("worldbox.ach.count", unlocked, AchievementCatalog.size()));
        setText("ach-preview", EndingClientState.isPreview()
                ? HudText.tr("worldbox.ending.preview") : "");

        List<String> readings = new ArrayList<>();
        for (int i = 0; i < AchievementCatalog.size(); i++) {
            AchievementCatalog.Entry entry = AchievementCatalog.entries().get(i);
            AchievementInfo info = EndingClientState.find(entry.id());
            boolean done = info != null && info.unlocked();
            Element row = doc.getElementById("ach-row-" + i);
            if (row == null) {
                continue;
            }
            // 名册外的行不画：页面写了 5 行，名册变了这里就按名册数来
            row.getClassList().remove(HIDDEN);
            if (done) {
                row.getClassList().remove(LOCKED);
            } else {
                row.getClassList().add(LOCKED);
            }
            setText("ach-name-" + i, HudText.tr(entry.nameKey()));
            setText("ach-state-" + i, done
                    ? HudText.tr("worldbox.ach.unlocked", info.unlockedDay())
                    : HudText.tr("worldbox.ach.locked"));
            readings.add(entry.id() + "=" + (done ? "已达成" : "未达成"));
        }
        // 名册缩到 <5 时，多出来的行藏掉（目前名册恒 5，这一行是给以后删成就留的口子）
        for (int i = AchievementCatalog.size(); i < 8; i++) {
            Element row = doc.getElementById("ach-row-" + i);
            if (row != null) {
                row.getClassList().add(HIDDEN);
            }
        }
        WorldBoxMod.LOGGER.info("[worldbox] 成就列表 显示=是 已达成={}/{} 行=[{}]",
                unlocked, AchievementCatalog.size(), String.join("|", readings));
    }

    /** 探针：根矩形 + 5 行实际文字（{@code /worldbox achievements status} 打这一行）。 */
    public static String rectDebug() {
        if (doc == null || !doc.isActive()) {
            return "成就列表 来源=无 根rect=(无)";
        }
        Element root = doc.getElementById("achievements");
        if (root == null) {
            return "成就列表 来源=AUI 根rect=(无)";
        }
        Element.DOMRect rect = root.getBoundingClientRect();
        Size size = doc.getViewportSize();
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < AchievementCatalog.size(); i++) {
            Element name = doc.getElementById("ach-name-" + i);
            Element state = doc.getElementById("ach-state-" + i);
            Element row = doc.getElementById("ach-row-" + i);
            boolean locked = row != null && row.getClassList().contains(LOCKED);
            rows.add((name == null ? "" : name.getTextContent())
                    + "/" + (state == null ? "" : state.getTextContent())
                    + (locked ? "/置灰" : ""));
        }
        Element lastRow = doc.getElementById("ach-row-" + (AchievementCatalog.size() - 1));
        Element.DOMRect lastRect = lastRow == null ? null : lastRow.getBoundingClientRect();
        return String.format(Locale.ROOT,
                "成就列表 来源=AUI 根rect=(%.1f,%.1f,%.1f,%.1f) 视口=%dx%d 模式=%s 预览=%s 已达成=%d/%d 末行底=%.1f 行=[%s]",
                rect == null ? 0.0 : rect.x, rect == null ? 0.0 : rect.y,
                rect == null ? 0.0 : rect.width, rect == null ? 0.0 : rect.height,
                (int) Math.round(size.width()), (int) Math.round(size.height()),
                mode.name(), EndingClientState.isPreview() ? "是" : "否",
                EndingClientState.unlockedCount(), AchievementCatalog.size(),
                lastRect == null ? 0.0 : lastRect.y + lastRect.height,
                String.join("|", rows));
    }

    /** 探针用：成就面板根矩形（不在场返回 {@code null}）。 */
    public static Element.DOMRect rootBox() {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Element root = doc.getElementById("achievements");
        return root == null ? null : root.getBoundingClientRect();
    }

    private static void setText(String id, String text) {
        Element el = doc.getElementById(id);
        if (el != null && !text.equals(el.getTextContent())) {
            el.setTextContent(text);
        }
    }
}
