package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.AdvisorClient;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.SimEventKind;

import net.minecraft.client.Minecraft;

/**
 * Item 373 Phase 2B：王座顶栏 + 加冕演出 + 战报演出的 AUI 驱动（纯客户端，只读快照，不写模拟）。
 *
 * <p>页面 {@code worldbox/hud/royal.html} 与状态条同一套平面文档；三块内容：</p>
 * <ul>
 *   <li>{@code #wb-throne}：国号 / 年号（承平 + 第几年）/ 在位天数 / 兵 · 粮 · 民心。</li>
 *   <li>{@code #wb-coronation}：开局一场加冕，王座 + 王冠 + 国号落印 + 一句「承平元年，你即位」，
 *       总长 {@link RoyalCourt#CORONATION_MILLIS}（≤3 秒），到点自己收场。</li>
 *   <li>{@code #wb-bulletin}：每赢一仗一条战报（一句人话 + 兵数对比），停
 *       {@link RoyalBulletin#SHOW_MILLIS} 毫秒后收场，没有按钮。</li>
 * </ul>
 *
 * <p>探针都写在<b>写完 DOM 之后</b>、从 DOM 回读：</p>
 * <pre>
 * [royal] throne nation=大周 era=承平元年 reign=在位 0 天 troops=120 food=340 mood=62
 * [royal] throne-src nation=大周 troops=120 food=340 mood=62 reignDays=0 cities=1
 * [royal] coronation start day=0 nation=大周 ms=2600
 * [royal] coronation stage=1 nation=大周 line=承平元年，你即位 crown=yes seal=yes
 * [royal] coronation end elapsed=2612 ms=2600 line=承平元年，你即位
 * [royal] bulletin day=3 defended=false foe=... line=... numbers=出征 120 兵 → 归家 96 兵
 * </pre>
 */
public final class RoyalHud {

    /** AUI 页面路径（和 {@code HudResources} 的解压目录对齐）。 */
    public static final String PATH = "worldbox/hud/royal.html";

    private static final String HIDDEN = "wb-hidden";
    private static final String ON = "wb-on";

    private static Document doc;
    private static long generation = -1L;
    private static int retryCooldown;
    private static boolean warned;

    private static String throneKey = "";

    /** Item 416：王座明细的 hover 展开——常态一行，兵/粮/民心 hover 才展开；140ms，减少动效直达终态。 */
    private static final HudReveal THRONE_REVEAL = new HudReveal();
    private static long throneRevealGeneration = -1L;
    private static double throneDetailHeight = -1.0d;

    private static int lastPhase = SimSnapshot.PHASE_IDLE;
    private static long lastDay = -1L;

    private static long coronationStart = -1L;
    private static int coronationWritten = -2;

    private static RoyalBulletin.Tracker tracker;
    private static int trackerSelf = -1;
    private static long bulletinStart = -1L;

    private RoyalHud() {}

    static Element.DOMRect activeBox() {
        if (doc == null || !doc.isActive()) return null;
        for (String id : List.of("wb-coronation", "wb-bulletin", "wb-throne")) {
            Element el = doc.getElementById(id);
            if (el == null || el.getClassList().contains(HIDDEN)) continue;
            Element.DOMRect box = el.getBoundingClientRect();
            if (box != null && box.width > 0 && box.height > 0) return box;
        }
        return null;
    }

    /** 每 tick 刷一次（调用点 {@link AuiHud#tick()}）。{@code null} 快照 = 拆文档。 */
    public static void update(SimSnapshot snapshot) {
        if (snapshot == null) {
            detach();
            return;
        }
        if (!ensureDocument()) {
            return;
        }
        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            generation = refresh;
            throneKey = "";
            coronationWritten = -2;
        }
        String uuid = playerUuid(Minecraft.getInstance());
        SimSnapshot.PolityInfo me = selfPolity(snapshot, uuid);

        long day = snapshot.day();
        int phase = snapshot.phase();
        boolean running = phase == SimSnapshot.PHASE_RUNNING;
        if (running && (lastPhase != SimSnapshot.PHASE_RUNNING || (lastDay >= 0L && day < lastDay))) {
            tracker = null;
            trackerSelf = -1;
            bulletinStart = -1L;
            if (me != null && RoyalCourt.arrivingAtFounding(day, lastPhase == SimSnapshot.PHASE_PLACING, lastDay)) {
                coronationStart = System.currentTimeMillis();
                coronationWritten = -2;
                WorldBoxMod.LOGGER.info("[royal] coronation start day={} nation={} ms={}",
                        day, me.name(), RoyalCourt.CORONATION_MILLIS);
            }
        }
        if (!running && coronationStart > 0L) {
            hideCoronation(System.currentTimeMillis() - coronationStart);
        }
        lastPhase = phase;
        lastDay = day;

        updateCoronation(me);
        updateBulletin(snapshot, me);
        // 短通知占用紧凑窗口的同一行，消退后恢复王座和悬停明细。
        boolean showThrone = running && !EndingPanel.available() && coronationStart < 0L && bulletinStart < 0L;
        updateThrone(snapshot, me, day, showThrone);
        updateThroneReveal(showThrone && me != null);
    }

    /** 拆掉整份文档（HUD 关掉、退出沙盘、断开连接时调）。 */
    public static void detach() {
        if (doc != null) {
            ApricityUI.removeDocument(PATH);
        }
        doc = null;
        generation = -1L;
        retryCooldown = 0;
        warned = false;
        throneKey = "";
        lastPhase = SimSnapshot.PHASE_IDLE;
        lastDay = -1L;
        coronationStart = -1L;
        coronationWritten = -2;
        tracker = null;
        trackerSelf = -1;
        bulletinStart = -1L;
        throneRevealGeneration = -1L;
        throneDetailHeight = -1.0d;
        THRONE_REVEAL.snap(false);
    }

    private static boolean ensureDocument() {
        if (doc != null) {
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
                WorldBoxMod.LOGGER.warn("worldbox 王座页面没建出来（{}），王座栏 / 加冕 / 战报先不显示", PATH);
            }
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ 王座顶栏

    private static String defenseAlert(int polityId) {
        if (AdvisorClient.selfPolityId() != polityId) return "";
        var alerts = AdvisorClient.alerts();
        if (alerts.isEmpty()) return "";
        var first = alerts.getFirst();
        return switch (first.kind()) {
            case INCOMING -> first.arrivalDays() == 0
                    ? HudText.tr("worldbox.royal.gate", first.cityId(), first.troops())
                    : HudText.tr("worldbox.royal.incoming", first.cityId(), first.troops(), first.arrivalDays());
            case ATTACKED -> HudText.tr("worldbox.royal.held", first.cityId());
            case CITY_LOST -> HudText.tr("worldbox.royal.lost", first.cityId());
        };
    }

    private static void updateThrone(SimSnapshot snapshot, SimSnapshot.PolityInfo me, long day, boolean running) {
        Element root = doc.getElementById("wb-throne");
        if (root == null) {
            return;
        }
        if (!running || me == null) {
            if (!"hidden".equals(throneKey)) {
                throneKey = "hidden";
                root.getClassList().add(HIDDEN);
            }
            return;
        }
        int food = 0;
        long happySum = 0;
        int count = 0;
        for (SimSnapshot.CityInfo c : snapshot.cities()) {
            if (c.polityId() != me.id()) {
                continue;
            }
            food += c.food();
            happySum += c.happiness();
            count++;
        }
        int mood = count == 0 ? 0 : (int) Math.round((double) happySum / count);
        RoyalCourt.Throne t = RoyalCourt.currentThrone(me.name(), day, me.totalTroops(), food, mood);
        String alert = defenseAlert(me.id());
        String key = generation + "|" + HudText.language() + "|" + t.nation() + "|" + t.era()
                + "|" + t.reignDays() + "|" + t.troops() + "|" + t.food() + "|" + t.mood() + "|" + alert;
        if (key.equals(throneKey)) {
            return;
        }
        throneKey = key;
        root.getClassList().remove(HIDDEN);
        setText("throne-title", HudText.tr("worldbox.royal.title"));
        setText("throne-nation", t.nation());
        setText("throne-era", t.era());
        setText("throne-reign", HudText.tr("worldbox.royal.reign", t.reignDays()));
        setText("throne-alert", alert);
        if (alert.isEmpty()) root.getClassList().remove("wb-under-attack");
        else root.getClassList().add("wb-under-attack");
        setInline(doc.getElementById("throne-alert"), "display", alert.isEmpty() ? "none" : "block");
        setText("throne-troops-label", HudText.tr("worldbox.royal.troops"));
        setText("throne-food-label", HudText.tr("worldbox.royal.food"));
        setText("throne-mood-label", HudText.tr("worldbox.royal.mood"));
        setText("throne-troops", Integer.toString(t.troops()));
        setText("throne-food", Integer.toString(t.food()));
        setText("throne-mood", Integer.toString(t.mood()));
        WorldBoxMod.LOGGER.info("[royal] throne nation={} era={} reign={} troops={} food={} mood={}",
                read("throne-nation"), read("throne-era"), read("throne-reign"),
                read("throne-troops"), read("throne-food"), read("throne-mood"));
        WorldBoxMod.LOGGER.info("[royal] throne-src nation={} troops={} food={} mood={} reignDays={} cities={}",
                me.name(), me.totalTroops(), food, mood, t.reignDays(), count);
    }

    // ------------------------------------------------------------------ 王座明细 hover 展开（Item 416）

    /**
     * 常态只留一行「陛下 + 国名 + 纪元 + 在位」；兵 / 粮 / 民心收进 {@code #throne-detail}，
     * hover 王座那一行才展开，长度 {@link HudReveal#DURATION_MS}（≤150ms），
     * {@code /worldbox ui motion off} 时直达终态。
     *
     * <p>明细行不用 {@code display:none}，而是高度压 0 —— {@code #throne-troops} 等仍留在 DOM 里，
     * item373 门禁回读数字不受影响。自然高度取常驻行的实测高，展开时按进度放大。</p>
     */
    private static void updateThroneReveal(boolean throneVisible) {
        if (doc == null || !throneVisible) {
            THRONE_REVEAL.snap(false);
            return;
        }
        Element root = doc.getElementById("wb-throne");
        Element detail = doc.getElementById("throne-detail");
        if (root == null || detail == null) {
            return;
        }
        if (throneRevealGeneration != generation) {
            throneRevealGeneration = generation;
            throneDetailHeight = -1.0d;
            THRONE_REVEAL.snap(false);
        }
        double[] pointer = AuiHud.pointerGui();
        boolean hover = pointer != null && AuiHud.insideRectFor(root, pointer[0], pointer[1]);
        long now = System.currentTimeMillis();
        double progress = THRONE_REVEAL.update(hover, now, AuiHud.hudMotionEnabled());
        paintThroneDetail(detail, progress);
    }

    private static void paintThroneDetail(Element detail, double progress) {
        double p = Math.max(0.0d, Math.min(1.0d, progress));
        if (throneDetailHeight <= 0.0d) {
            Element line = doc == null ? null : doc.getElementById("throne-line");
            Element.DOMRect rect = line == null ? null : line.getBoundingClientRect();
            throneDetailHeight = rect == null || rect.height <= 0.0d ? 18.0d : rect.height;
        }
        setInline(detail, "height", oneDecimal(throneDetailHeight * p) + "px");
        setInline(detail, "opacity", clamped(p));
    }

    private static void setInline(Element element, String property, String value) {
        if (element == null) {
            return;
        }
        if (value.equals(element.getInlineStylePropertyValue(property))) {
            return;
        }
        element.setInlineStyleProperty(property, value);
    }

    private static String oneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String clamped(double value) {
        return String.format(Locale.ROOT, "%.2f", Math.max(0.0d, Math.min(1.0d, value)));
    }

    // ------------------------------------------------------------------ 加冕演出

    private static void updateCoronation(SimSnapshot.PolityInfo me) {
        if (coronationStart < 0L) {
            return;
        }
        Element wrap = doc.getElementById("wb-coronation");
        if (wrap == null) {
            return;
        }
        long elapsed = System.currentTimeMillis() - coronationStart;
        int stage = RoyalCourt.coronationStage(elapsed);
        if (stage < 0) {
            hideCoronation(elapsed);
            return;
        }
        if (stage == coronationWritten) {
            return;
        }
        coronationWritten = stage;
        wrap.getClassList().remove(HIDDEN);
        setOn("coronation-seat", true);
        setOn("coronation-crown", true);
        setOn("coronation-line", true);
        String lineText = HudText.tr("worldbox.royal.coronation");
        Element line = doc.getElementById("coronation-line");
        if (line != null && !lineText.equals(line.getTextContent())) {
            line.setTextContent(lineText);
        }
        boolean sealOn = stage >= 1;
        Element seal = doc.getElementById("coronation-seal");
        String nation = me == null ? "" : me.name();
        if (sealOn && seal != null && !nation.equals(seal.getTextContent())) {
            seal.setTextContent(nation);
        }
        setOn("coronation-seal", sealOn);
        WorldBoxMod.LOGGER.info("[royal] coronation stage={} nation={} line={} crown={} seal={} elapsed={}",
                stage, seal == null ? "" : seal.getTextContent(), read("coronation-line"),
                doc.getElementById("coronation-crown") == null ? "no" : "yes",
                sealOn ? "yes" : "no", elapsed);
    }

    private static void hideCoronation(long elapsed) {
        coronationStart = -1L;
        coronationWritten = -2;
        Element wrap = doc.getElementById("wb-coronation");
        if (wrap == null) {
            return;
        }
        String lineRead = read("coronation-line");
        String sealRead = read("coronation-seal");
        Element line = doc.getElementById("coronation-line");
        if (line != null) {
            line.setTextContent("");
        }
        Element seal = doc.getElementById("coronation-seal");
        if (seal != null) {
            seal.setTextContent("");
        }
        setOn("coronation-seat", false);
        setOn("coronation-crown", false);
        setOn("coronation-seal", false);
        setOn("coronation-line", false);
        wrap.getClassList().add(HIDDEN);
        WorldBoxMod.LOGGER.info("[royal] coronation end elapsed={} ms={} line={} seal={}",
                elapsed, RoyalCourt.CORONATION_MILLIS, lineRead, sealRead);
    }

    // ------------------------------------------------------------------ 战报演出

    private static void updateBulletin(SimSnapshot snapshot, SimSnapshot.PolityInfo me) {
        long now = System.currentTimeMillis();
        if (me != null) {
            if (tracker == null || trackerSelf != me.id()) {
                trackerSelf = me.id();
                tracker = new RoyalBulletin.Tracker(me.id());
            }
            List<RoyalBulletin.Army> armies = new ArrayList<>();
            int maxSelfArmy = 0;
            for (SimSnapshot.ArmyInfo a : snapshot.armies()) {
                armies.add(new RoyalBulletin.Army(a.id(), a.polityId(), a.strength(), a.marching()));
                if (a.polityId() == me.id() && a.strength() > maxSelfArmy) {
                    maxSelfArmy = a.strength();
                }
            }
            int maxSelfGarrison = 0;
            for (SimSnapshot.CityInfo c : snapshot.cities()) {
                if (c.polityId() == me.id() && c.troops() > maxSelfGarrison) {
                    maxSelfGarrison = c.troops();
                }
            }
            int fallback = Math.max(maxSelfArmy, maxSelfGarrison);
            List<RoyalBulletin.Battle> battles = new ArrayList<>();
            for (SimSnapshot.EventInfo e : snapshot.events()) {
                if (e.eventKind() != SimEventKind.BATTLE) {
                    continue;
                }
                List<String> p = e.params();
                battles.add(new RoyalBulletin.Battle(e.seq(), e.day(), e.polityId(), e.otherPolityId(),
                        paramInt(p, 0), paramInt(p, 1), "1".equals(paramAt(p, 2))));
            }
            List<RoyalBulletin.Report> reports = tracker.observe(armies, battles, fallback);
            if (!reports.isEmpty()) {
                RoyalBulletin.Report r = reports.get(reports.size() - 1);
                if (coronationStart >= 0L) hideCoronation(now - coronationStart);
                bulletinStart = now;
                writeBulletin(snapshot, r);
            }
        }
        if (bulletinStart > 0L && now - bulletinStart >= RoyalBulletin.SHOW_MILLIS) {
            long elapsed = now - bulletinStart;
            bulletinStart = -1L;
            Element wrap = doc.getElementById("wb-bulletin");
            if (wrap != null) {
                wrap.getClassList().add(HIDDEN);
            }
            WorldBoxMod.LOGGER.info("[royal] bulletin end elapsed={} ms={}",
                    elapsed, RoyalBulletin.SHOW_MILLIS);
        }
    }

    private static void writeBulletin(SimSnapshot snapshot, RoyalBulletin.Report r) {
        Element wrap = doc.getElementById("wb-bulletin");
        if (wrap == null) {
            return;
        }
        String foe = "";
        for (SimSnapshot.PolityInfo p : snapshot.polities()) {
            if (p.id() == r.foeId()) {
                foe = p.name();
                break;
            }
        }
        if (foe.isEmpty()) {
            foe = "敌国";
        }
        String line = r.defended()
                ? String.format(Locale.ROOT, HudText.tr("worldbox.royal.bulletin.defend"), foe)
                : String.format(Locale.ROOT, HudText.tr("worldbox.royal.bulletin.win"), foe);
        String numbers = r.defended()
                ? String.format(Locale.ROOT, HudText.tr("worldbox.royal.bulletin.garrison"), r.ownLoss(), r.foeLoss())
                : String.format(Locale.ROOT, HudText.tr("worldbox.royal.bulletin.march"), r.sent(), r.returned());
        wrap.getClassList().remove(HIDDEN);
        setText("bulletin-line", line);
        setText("bulletin-numbers", numbers);
        WorldBoxMod.LOGGER.info("[royal] bulletin day={} defended={} foe={} sent={} returned={} line={} numbers={}",
                r.day(), r.defended(), foe, r.sent(), r.returned(), read("bulletin-line"), read("bulletin-numbers"));
        bulletinStart = System.currentTimeMillis();
    }

    // ------------------------------------------------------------------ 小工具

    private static String playerUuid(Minecraft minecraft) {
        if (minecraft == null || minecraft.player == null) {
            return "";
        }
        return minecraft.player.getUUID().toString();
    }

    private static SimSnapshot.PolityInfo selfPolity(SimSnapshot snapshot, String uuid) {
        if (uuid == null || uuid.isEmpty()) {
            return null;
        }
        String plain = uuid.replace("-", "");
        for (SimSnapshot.PolityInfo p : snapshot.polities()) {
            String owner = p.playerUuid();
            if (owner == null || owner.isEmpty()) {
                continue;
            }
            if (owner.equalsIgnoreCase(uuid) || owner.replace("-", "").equalsIgnoreCase(plain)) {
                return p;
            }
        }
        return null;
    }

    private static String paramAt(List<String> params, int index) {
        return params != null && index >= 0 && index < params.size() && params.get(index) != null
                ? params.get(index) : "";
    }

    private static int paramInt(List<String> params, int index) {
        try {
            return Integer.parseInt(paramAt(params, index).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void setText(String id, String text) {
        Element el = doc.getElementById(id);
        if (el == null) {
            return;
        }
        String wanted = text == null ? "" : text;
        if (!wanted.equals(el.getTextContent())) {
            el.setTextContent(wanted);
        }
    }

    private static String read(String id) {
        Element el = doc.getElementById(id);
        return el == null ? "" : el.getTextContent();
    }

    private static void setOn(String id, boolean on) {
        Element el = doc.getElementById(id);
        if (el == null) {
            return;
        }
        if (on) {
            el.getClassList().remove(HIDDEN);
            el.getClassList().add(ON);
        } else {
            el.getClassList().remove(ON);
        }
    }
}
