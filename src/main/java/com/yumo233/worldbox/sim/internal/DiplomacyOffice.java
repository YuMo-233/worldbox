package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.yumo233.worldbox.sim.Alliance;
import com.yumo233.worldbox.sim.AlliancePalette;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;

/**
 * 外交办公室维护信箱、同盟、备战日程、停战冷却和附庸账本。
 * 已决议的宣战按 {@link #dailyTick(SandboxSim)} 推进到开战日。
 */
public final class DiplomacyOffice {

    private static final int INDEPENDENCE_WARNING_DAYS = 3 * SimRules.AI_DIPLOMACY_PERIOD;
    // 末尾空格只由办公室设置。普通发信会 trim，旧玩家附言不会被当成 AI 预警。
    private static final String INDEPENDENCE_AI_NOTE = "贡赋与战事难支，请求和平独立（限期协商） ";
    private static final String INDEPENDENCE_PLAYER_NOTE = "贡赋与战事难支，请求和平独立（请答复） ";

    /** 一次动作的结果。{@code mail} 成功发起信件时才有值，失败为 null。 */
    public record Result(boolean ok, String message, DiplomacyMail mail) {

        public static Result ok(String message) {
            return new Result(true, message, null);
        }

        public static Result ok(String message, DiplomacyMail mail) {
            return new Result(true, message, mail);
        }

        public static Result fail(String message) {
            return new Result(false, message, null);
        }
    }

    /** 全部信件，插入序 = id 升序（确定性）。收件箱 / 发件箱都是这张表的过滤视图。 */
    private final List<DiplomacyMail> mails = new ArrayList<>();
    private final DiplomaticMemory history = new DiplomaticMemory();
    final GrainShipments grainShipments = new GrainShipments();

    private long nextMailId = 1L;

    /**
     * 服务端 tick 账本：{@code SandboxSim.pollAdvance()} 每被调一次加 1（速度为 0 时不涨，
     * 暂停中的回复窗口跟着停）。玩家可见的回复窗口（{@link SimRules#REPLY_WINDOW_TICKS}）
     * 与界面「还剩 N 秒」都按它算，与游戏速度无关（Item 312）。
     *
     * <p>做成公开字段而不是公开方法：net 侧（{@code DiplomacyService}）要读它，
     * 加公开方法会动 sim 公开面计数（tools/sim_surface_report.py），字段不计。
     * 不进存档：读档后从 0 重数，旧信等于重开一个窗口（见 {@link DiplomacyMail#createdTick}）。</p>
     */
    public long tickCount = 0L;

    /**
     * Item 402：当前难度（{@link SimRules#DIFFICULTY_SOFT} / BALANCED / HARD）。
     * 做成公开字段而不是公开方法：不加公开方法，sim 公开面计数不变；默认太平档，基线逐位不变。
     */
    public int difficulty = SimRules.DIFFICULTY_SOFT;

    /** 联盟：key = 联盟 id。 */
    private final Map<Integer, Alliance> alliances = new LinkedHashMap<>();

    private int nextAllianceId = 1;

    /**
     * 关系键会把双方按编号排序，备战时另记进攻方，以便开战时年表和战报归属正确。
     */
    record WarPreparation(long day, int attacker) {}
    private final Map<Long, WarPreparation> warStartDay = new LinkedHashMap<>();

    /**
     * 停战冷却：key 同上，value = 冷却结束日（含当天）。{@code day <= value} 期间不许再宣战。
     */
    private final Map<Long, Long> peaceCooldownUntil = new LinkedHashMap<>();

    /** 附庸上次上缴是哪天：key = 附庸王国 id。 */
    private final Map<Integer, Long> lastTributeDay = new LinkedHashMap<>();

    /** 全服公告（append-only）。{@link #drainAnnouncements()} 只推进广播游标，不删历史。 */
    private final List<String> announcements = new ArrayList<>();

    /** 广播游标：已经交给 {@code SimHost} 念出去几条。 */
    private int announcedCursor = 0;

    /**
     * 备战期天数。由外部（{@code SimHost}）从 {@code GameRules.warPrepDays} 同步进来，
     * 默认 {@link SimRules#WAR_PREP_DAYS_DEFAULT}。热项：改了对**下一次**宣战生效，
     * 已经在倒计时的对子仍按宣战当天记下的日子走。
     */
    private int warPrepDays = SimRules.WAR_PREP_DAYS_DEFAULT;

    // ---------------------------------------------------------------- 查询

    public List<DiplomacyMail> mails() {
        return List.copyOf(mails);
    }

    DiplomaticMemory.View memory() {
        return history.view(mails);
    }

    public DiplomacyMail mail(long id) {
        for (DiplomacyMail mail : mails) {
            if (mail.id == id) {
                return mail;
            }
        }
        return null;
    }

    /** 收件箱：寄给 {@code polityId} 的，新的在前。 */
    public List<DiplomacyMail> inbox(int polityId) {
        List<DiplomacyMail> out = new ArrayList<>();
        for (int i = mails.size() - 1; i >= 0; i--) {
            DiplomacyMail mail = mails.get(i);
            if (mail.addressedTo(polityId)) {
                out.add(mail);
            }
        }
        return out;
    }

    /** 发件箱：{@code polityId} 寄出的，新的在前。 */
    public List<DiplomacyMail> outbox(int polityId) {
        List<DiplomacyMail> out = new ArrayList<>();
        for (int i = mails.size() - 1; i >= 0; i--) {
            DiplomacyMail mail = mails.get(i);
            if (mail.sentBy(polityId)) {
                out.add(mail);
            }
        }
        return out;
    }

    public Collection<Alliance> alliances() {
        return java.util.Collections.unmodifiableCollection(alliances.values());
    }

    public Alliance alliance(int allianceId) {
        return alliances.get(allianceId);
    }

    /** {@code polityId} 所在的联盟，没有返回 null。 */
    public Alliance allianceOf(int polityId) {
        for (Alliance alliance : alliances.values()) {
            if (alliance.has(polityId)) {
                return alliance;
            }
        }
        return null;
    }

    /** 联盟等级上限（跟 {@link SimRules#ALLIANCE_MAX_LEVEL} 一致，方便外部引用）。 */
    public static final int MAX_ALLIANCE_LEVEL = SimRules.ALLIANCE_MAX_LEVEL;

    /** {@code polityId} 所在联盟的等级，不在联盟返回 0。 */
    public int allianceLevel(int polityId) {
        Alliance alliance = allianceOf(polityId);
        return alliance == null ? 0 : alliance.level;
    }

    /**
     * 让两个王国结盟（item 97）：已有共同联盟就复用，没有就新建一个。
     * 不写 stance —— 调用方 {@code SandboxSim.setStance(ALLIANCE)} 负责。
     *
     * <p>联盟色不看 {@code colorArgb}，一律按新联盟的编号从 {@link AlliancePalette} 取
     * （Item 248）：联盟是跨王国的实体，配色不该跟着某个成员国的旗色走 —— 改前直接抄创始国的
     * 王国色，同一个国家拉起来的两个盟生下来就同色，图上分不出是两个盟。</p>
     *
     * @param colorArgb 旧参数，已不参与取色（保留形参只是为了不惊动既有调用点）
     * @return 同盟
     */
    public Alliance formAlliance(int polityA, int polityB, long day, String name, int colorArgb) {
        Alliance alliance = allianceOf(polityA);
        if (alliance == null) {
            alliance = allianceOf(polityB);
        }
        if (alliance == null) {
            int allianceId = nextAllianceId++;
            alliance = new Alliance(allianceId, name == null ? "联盟" : name,
                    AlliancePalette.colorOf(allianceId), day);
            alliances.put(alliance.id, alliance);
        }
        joinAlliance(alliance, polityA, day);
        joinAlliance(alliance, polityB, day);
        return alliance;
    }

    private void joinAlliance(Alliance alliance, int polityId, long day) {
        if (alliance.memberPolityIds.add(polityId) && day > alliance.foundedDay) {
            history.remember(DiplomaticMemory.Kind.JOINED, polityId, alliance.id, day, 0);
        }
    }

    private boolean isNewPact(Alliance alliance, int a, int b, long day) {
        long joined = Math.max(history.joinedDay(a, alliance.id, alliance.foundedDay),
                history.joinedDay(b, alliance.id, alliance.foundedDay));
        return day >= joined && day - joined < DiplomaticMemory.NEW_PACT_DAYS;
    }

    /**
     * 把 {@code polityId} 所在联盟升一级，满级或不在联盟返回 {@code false}。
     * 只给调试 / 事件演示用；正常升级由 {@link #tickAlliances} 按存在天数推。
     */
    boolean raiseAllianceLevel(int polityId) {
        Alliance alliance = allianceOf(polityId);
        if (alliance == null || alliance.level >= MAX_ALLIANCE_LEVEL) {
            return false;
        }
        alliance.level++;
        return true;
    }

    /**
     * 给自己的联盟改名（item 214 M10）：只有联盟成员能改。
     *
     * <p>{@code Alliance.name} 是<b>唯一一份真名</b> —— 外交面板、名牌、{@code alliance list}
     * 都是从它现读（面板走每 20 tick 的状态包、指令走现算），所以改完不用另外同步。</p>
     */
    public Result renameAlliance(int polityId, String rawName) {
        Alliance alliance = allianceOf(polityId);
        if (alliance == null) {
            return Result.fail("你不在任何联盟里，没得改名");
        }
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty()) {
            return Result.fail("联盟名不能为空");
        }
        if (name.codePointCount(0, name.length()) > SimRules.MAX_ALLIANCE_NAME_CHARS) {
            return Result.fail("联盟名太长：最多 " + SimRules.MAX_ALLIANCE_NAME_CHARS + " 个字，现在 "
                    + name.codePointCount(0, name.length()) + " 个");
        }
        if (name.equals(alliance.name)) {
            return Result.fail("联盟本来就叫「" + name + "」");
        }
        String before = alliance.name;
        alliance.name = name;
        announce("🏷 联盟「" + before + "」改名为「" + name + "」");
        return Result.ok("联盟「" + before + "」改名为「" + name + "」（# " + alliance.id + "）");
    }

    /**
     * 一场攻城结束后的停战（item 99）：记 {@link SimRules#PEACE_COOLDOWN_DAYS} 天冷却，
     * 期间 {@link #declareWar} 会被拦。stance 由 {@code SandboxSim} 置成 {@link Stance#TRUCE}。
     */
    public void startTruce(int polityA, int polityB, long day) {
        peaceCooldownUntil.put(SimRules.stanceKey(polityA, polityB),
                day + SimRules.PEACE_COOLDOWN_DAYS);
    }

    /** 这一对王国现在是不是在停战 / 冷却期（{@code day <= 结束日} 都算）。 */
    public boolean inTruce(int polityA, int polityB, long day) {
        Long until = peaceCooldownUntil.get(SimRules.stanceKey(polityA, polityB));
        return until != null && day <= until;
    }

    /** 停战结束日（含当天），没有返回 -1。 */
    public long truceUntilDay(int polityA, int polityB) {
        Long until = peaceCooldownUntil.get(SimRules.stanceKey(polityA, polityB));
        return until == null ? -1L : until;
    }

    /**
     * 清掉今天已经过期的停战冷却，返回被清的 key（逗号分隔的高低 id 打包）。
     * {@code SandboxSim} 拿它把还在 TRUCE 的关系改回 PEACE。
     */
    List<Long> takeExpiredTruces(long day) {
        List<Long> expired = new ArrayList<>();
        for (Map.Entry<Long, Long> entry : peaceCooldownUntil.entrySet()) {
            if (entry.getValue() < day) {
                expired.add(entry.getKey());
            }
        }
        for (Long key : expired) {
            peaceCooldownUntil.remove(key);
        }
        return expired;
    }

    /** 灭国时清掉跟它有关的停战记录。 */
    void clearTrucesFor(int polityId) {
        for (Long key : new ArrayList<>(peaceCooldownUntil.keySet())) {
            if (lowIdOf(key) == polityId || highIdOf(key) == polityId) {
                peaceCooldownUntil.remove(key);
            }
        }
        for (Long key : new ArrayList<>(warStartDay.keySet())) {
            if (lowIdOf(key) == polityId || highIdOf(key) == polityId) {
                warStartDay.remove(key);
            }
        }
    }

    /**
     * 灭国后的外交台账清理：从所有联盟的成员表里摘掉它，联盟不足两人就解散；
     * 附庸记录、停战记录一并清。不留悬挂引用。
     */
    void removePolity(int polityId) {
        for (Alliance alliance : new ArrayList<>(alliances.values())) {
            alliance.memberPolityIds.remove(polityId);
            if (alliance.memberPolityIds.size() < 2) {
                alliances.remove(alliance.id);
            }
        }
        lastTributeDay.remove(polityId);
        clearTrucesFor(polityId);
    }

    /** stanceKey 里的低 id。 */
    static int lowIdOf(long stanceKey) {
        return (int) (stanceKey >>> 32);
    }

    /** stanceKey 里的高 id。 */
    static int highIdOf(long stanceKey) {
        return (int) stanceKey;
    }

    /** {@code polityId} 的附庸们（按 id 升序）。 */
    public List<Polity> vassalsOf(SimControl ctl, int overlordPolityId) {
        SandboxSim sim = (SandboxSim) ctl;
        List<Polity> out = new ArrayList<>();
        for (Polity polity : sim.polities()) {
            if (polity.vassalOf == overlordPolityId) {
                out.add(polity);
            }
        }
        return out;
    }

    /** {@code polityId} 的宗主；不是附庸（或宗主已经没了）返回 {@code null}。 */
    public Polity overlordOf(SandboxSim sim, int polityId) {
        Polity self = sim.polity(polityId);
        if (self == null || self.vassalOf <= 0) {
            return null;
        }
        return sim.polity(self.vassalOf);
    }

    /** 上次上缴是哪天；没有记录（刚称臣 / 已经解除）返回 -1。 */
    long lastTributeDayOf(int vassalPolityId) {
        Long last = lastTributeDay.get(vassalPolityId);
        return last == null ? -1L : last;
    }
    /**
     * 立附庸时登记上缴起点（与「VASSAL 信被接受」同一条路径、同一口径）。
     * 不登记的话 {@link #daysUntilTribute} 会一直返回 -1，面板上「距下次上缴」就会显示成「-」。
     */
    public void beginTribute(int vassalPolityId, long day) {
        lastTributeDay.put(vassalPolityId, day);
    }

    /** 距下一次上缴还有几天；不是附庸返回 -1。 */
    public long daysUntilTribute(SandboxSim sim, int vassalPolityId) {
        long last = lastTributeDayOf(vassalPolityId);
        if (last < 0) {
            return -1L;
        }
        return Math.max(0L, last + SimRules.VASSAL_TRIBUTE_DAYS - sim.day());
    }

    /**
     * 这个王国名下各城累计被上缴扣掉的兵（正数＝少了多少兵；宗主一侧是收到的）。
     * 面板 / 指令的「上缴读数」直接读它，读的就是 {@link City#tributeDelta} 的真值。
     */
    public int tributeDeltaOf(SimControl ctl, int polityId) {
        SandboxSim sim = (SandboxSim) ctl;
        Polity polity = sim.polity(polityId);
        if (polity == null) {
            return 0;
        }
        int sum = 0;
        for (int cityId : polity.cityIds) {
            City city = sim.city(cityId);
            if (city != null) {
                sum += city.tributeDelta;
            }
        }
        return sum;
    }

    /**
     * 直接立一个两国联盟（成员就是 {@code polityA} 与 {@code polityB}），同时把这一对的姿态设成
     * {@link Stance#ALLIANCE}。
     *
     * <p>正式入盟走 {@link #respond}（一封 ALLIANCE 信被接受后建盟），这里给的是同一条路的
     * 「先有盟」入口：开局造场景（{@code /worldbox setup diplo}）与单测要摆「我已经在 4 个联盟里」
     * 这种局面，没必要为了造数据去伪造四封信再逐封接受。建出来的联盟与信里建的完全同构，
     * 之后照样能被解盟 / 退盟 / 涨级路径处理。</p>
     */
    public Alliance foundAlliance(SimControl sim, int polityA, int polityB, String name) {
        if (sim.polity(polityA) == null || sim.polity(polityB) == null) {
            throw new IllegalArgumentException("王国不存在：" + polityA + " / " + polityB);
        }
        if (polityA == polityB) {
            throw new IllegalArgumentException("自己跟自己不用结盟");
        }
        Polity founder = sim.polity(polityA);
        String allianceName = name == null || name.isBlank() ? founder.name + "联盟" : name;
        int allianceId = nextAllianceId++;
        Alliance alliance = new Alliance(allianceId, allianceName, AlliancePalette.colorOf(allianceId), sim.day());
        alliances.put(alliance.id, alliance);
        alliance.memberPolityIds.add(polityA);
        alliance.memberPolityIds.add(polityB);
        sim.setStance(polityA, polityB, Stance.ALLIANCE);
        return alliance;
    }

    /**
     * 最终宗主：一路顺着 {@code vassalOf} 往上爬，爬到不是附庸的那一国。
     * 不是附庸的国返回它自己。链条断在不存在 / 成环（最多爬 64 层）时，返回能爬到的最后一国。
     *
     * <p>胜负判定以后要按这个算：附庸算宗主一方，所以「还剩几国」只数 root。</p>
     */
    public int rootPolityOf(SimControl ctl, int polityId) {
        SandboxSim sim = (SandboxSim) ctl;
        int current = polityId;
        for (int guard = 0; guard < 64; guard++) {
            Polity polity = sim.polity(current);
            if (polity == null || polity.vassalOf == 0 || polity.vassalOf == current) {
                return current;
            }
            current = polity.vassalOf;
        }
        return current;
    }

    /** 某对国家的备战开战日，没有倒计时返回 -1。 */
    public long warStartDay(int polityA, int polityB) {
        WarPreparation prep = warStartDay.get(SimRules.stanceKey(polityA, polityB));
        return prep == null ? -1L : prep.day();
    }

    /** 某对国家的停战冷却结束日，没有冷却返回 -1。 */
    public long peaceCooldownUntil(int polityA, int polityB) {
        Long day = peaceCooldownUntil.get(SimRules.stanceKey(polityA, polityB));
        return day == null ? -1L : day;
    }

    public int warPrepDays() {
        return warPrepDays;
    }

    public void setWarPrepDays(int days) {
        this.warPrepDays = Math.max(SimRules.WAR_PREP_DAYS_MIN, Math.min(SimRules.WAR_PREP_DAYS_MAX, days));
    }

    /** 从开天辟地到现在的公告总条数（含已经被广播过的）。 */
    long announcementTotal() {
        return announcements.size();
    }

    /** 公告全文（调试 / 测试用，不消费游标）。 */
    public List<String> announcements() {
        return List.copyOf(announcements);
    }

    /** 有多少条公告提到了 {@code keyword}。 */
    public long countAnnouncementsContaining(String keyword) {
        long count = 0L;
        for (String line : announcements) {
            if (line.contains(keyword)) {
                count++;
            }
        }
        return count;
    }

    /** 取走还没广播的公告（推进游标）。{@code SimHost} 每次 tick 调一次。 */
    public List<String> drainAnnouncements() {
        if (announcedCursor >= announcements.size()) {
            return List.of();
        }
        List<String> fresh = new ArrayList<>(announcements.subList(announcedCursor, announcements.size()));
        announcedCursor = announcements.size();
        return fresh;
    }

    // ---------------------------------------------------------------- 发信

    /**
     * 通牒类先过本国决策流程，其余类型发到对方信箱等待答复。
     */
    public Result send(SimControl ctl, int fromPolityId, int toPolityId, MailType type, String note) {
        SandboxSim sim = (SandboxSim) ctl;
        if (type == null) {
            return Result.fail("没有这种外交类型");
        }
        return switch (type) {
            case DECLARE_WAR -> declareWar(sim, fromPolityId, toPolityId);
            case BETRAY -> WarCounsel.request(sim, fromPolityId, toPolityId, MailType.BETRAY);
            default -> sendRequest(sim, fromPolityId, toPolityId, type, note);
        };
    }

    private Result sendRequest(SandboxSim sim, int from, int to, MailType type, String note) {
        Polity sender = sim.polity(from);
        Polity receiver = sim.polity(to);
        if (sender == null || receiver == null) {
            return Result.fail("王国不存在：" + (sender == null ? "#" + from : "#" + to));
        }
        if (from == to) {
            return Result.fail("不能给自己发外交信");
        }
        if (type == MailType.VASSAL) {
            return requestVassal(sim, from, to, note);
        }
        if (type == MailType.ALLIANCE) {
            String distrust = allianceDistrust(sim, from, to);
            if (distrust != null) {
                return Result.fail(distrust);
            }
            if (sim.stance(from, to) != Stance.PEACE) {
                return Result.fail("当前关系不是和平，暂时不能递结盟信");
            }
            if (sender.renown < SimRules.ALLIANCE_RENOWN_MIN) {
                return Result.fail("声望不够：结盟要 " + SimRules.ALLIANCE_RENOWN_MIN
                        + "，现在只有 " + sender.renown);
            }
            if (allianceOf(from) != null && allianceOf(from) == allianceOf(to)) {
                return Result.fail("你们已经在同一个联盟里了");
            }
        }
        if (type == MailType.BREAK_ALLIANCE && !areAllies(from, to)) {
            return Result.fail("双方不在同一个联盟，没什么可解的");
        }
        if (type == MailType.RELEASE_VASSAL) {
            // 附庸递「请求解除」，宗主递「解放附庸」：两条都走正常协商，接受才散伙。
            boolean vassalAsks = sender.vassalOf == to;
            boolean overlordFrees = receiver.vassalOf == from;
            if (!vassalAsks && !overlordFrees) {
                return Result.fail("你和 " + receiver.name + " 之间没有附庸关系，没什么可解除的");
            }
        }
        if (type == MailType.PEACE && sim.stance(from, to) != Stance.WAR) {
            return Result.fail("你们没在打仗，不用求和");
        }
        if (hasPending(from, to, type)) {
            return Result.fail("已经有一封" + type.label() + "信在路上，等对方答复");
        }
        DiplomacyMail mail = createMailAt(sim, from, to, type, MailStatus.PENDING, note);
        return Result.ok(sender.name + " 向 " + receiver.name + " 递了" + type.label() + "信 #" + mail.id, mail);
    }

    private DiplomacyMail createMailAt(SandboxSim sim, int from, int to, MailType type, MailStatus status, String note) {
        DiplomacyMail mail = new DiplomacyMail(nextMailId++, from, to, type, sim.day(), tickCount, status, 0L,
                trimNote(note));
        mails.add(mail);
        return mail;
    }

    private static String trimNote(String note) {
        if (note == null) {
            return "";
        }
        String text = note.trim();
        if (text.length() <= SimRules.MAX_MAIL_NOTE_CHARS) {
            return text;
        }
        return text.substring(0, SimRules.MAX_MAIL_NOTE_CHARS);
    }

    boolean recentlySentUltimatum(int from, long day) {
        for (int i = mails.size() - 1; i >= 0; --i) {
            DiplomacyMail mail = mails.get(i);
            if (day - mail.createdDay >= SimRules.AI_ATTACK_COOLDOWN_DAYS) break;
            if (mail.fromPolityId == from && mail.status == MailStatus.ACCEPTED && WarCounsel.isHostileOrder(mail.type)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasPending(int from, int to, MailType type) {
        for (DiplomacyMail mail : mails) {
            if (mail.pending() && mail.type == type && mail.fromPolityId == from && mail.toPolityId == to) {
                return true;
            }
        }
        return false;
    }

    private boolean areAllies(int a, int b) {
        Alliance alliance = allianceOf(a);
        return alliance != null && alliance.has(b);
    }

    private String allianceDistrust(SandboxSim sim, int from, int to) {
        if (sim.isPlayerPolity(from) && sim.isPlayerPolity(to)) {
            return null;
        }
        var memory = memory().between(from, to);
        return memory.distrusts(sim.day())
                ? "旧约毁裂，重新结盟须等到第 " + memory.trustRecoversDay() + " 天" : null;
    }

    // ---------------------------------------------------------------- 宣战

    /**
     * 外交宣战：玩家发起政务请示，AI 直接执行。通牒公开发布，无需对方同意。
     *
     * <p>门槛 {@link SimRules#WAR_RENOWN_MIN} 声望。通过后：写一封 {@code DECLARE_WAR} 信（直接
     * {@code ACCEPTED}，因为通牒没有「待答复」这一说）、把双方置 {@link Stance#TENSION}、
     * 记下 {@code warStartDay = 当天 + warPrepDays}、发一条全服公告。到日子由
     * {@link #dailyTick} 转成 {@link Stance#WAR} 并再公告一条「正式开战」。</p>
     *
     * <p>攻守双方的宗主阵营和达级盟友按参战约定一起备战，共用同一个开战日。</p>
     */
    public Result declareWar(SimControl ctl, int from, int to) {
        return WarCounsel.request((SandboxSim) ctl, from, to, MailType.DECLARE_WAR);
    }

    String declarationProblem(SandboxSim sim, int from, int to) {
        Polity attacker = sim.polity(from);
        Polity defender = sim.polity(to);
        if (attacker == null || defender == null) {
            return "王国不存在：" + (attacker == null ? "#" + from : "#" + to);
        }
        if (from == to) {
            return "不能对自己宣战";
        }
        if (attacker.cityIds.isEmpty() || defender.cityIds.isEmpty()) {
            return "其中一方已失去所有城池，无法宣战";
        }
        if (attacker.vassalOf != 0) {
            Polity overlord = sim.polity(attacker.vassalOf);
            return "附庸不能宣战（你是 " + (overlord == null ? "#" + attacker.vassalOf : overlord.name)
                    + " 的附庸，要打就造反）";
        }
        if (rootPolityOf(sim, to) == from) {
            return defender.name + " 仍在你的附庸链中，解除附庸后才能宣战";
        }
        if (attacker.renown < SimRules.WAR_RENOWN_MIN) {
            return "声望不够：宣战要 " + SimRules.WAR_RENOWN_MIN + "，现在只有 " + attacker.renown;
        }
        long key = SimRules.stanceKey(from, to);
        Long cooldown = peaceCooldownUntil.get(key);
        if (cooldown != null && sim.day() <= cooldown) {
            return "停战冷却中，还要等 " + (cooldown - sim.day() + 1) + " 天才能再宣战";
        }
        // Item 319：目标是自己的盟友时不许宣战 —— 联盟还在就等于白吃 AllianceBonuses 开战，
        // 必须先走退盟（leaveAlliance）把关系断干净。变量名不用 mine，避免和下面联盟跟进块的
        // 同名局部变量撞车。
        Stance current = sim.stance(from, to);
        Alliance allyMine = allianceOf(from);
        if (allyMine != null && allyMine.has(to)) {
            return allianceDeclarationProblem(allyMine);
        }
        if (current == Stance.ALLIANCE || current == Stance.VASSAL) {
            return "双方仍有同盟或附庸关系，须先解除关系才能宣战";
        }
        if (current == Stance.WAR) {
            return "已经在打了";
        }
        WarPreparation planned = warStartDay.get(key);
        if (current == Stance.TENSION && planned != null) {
            return "已经在备战了，第 " + planned.day() + " 天开战";
        }
        return null;
    }

    Result executeDeclaration(SandboxSim sim, int from, int to) {
        String problem = declarationProblem(sim, from, to);
        if (problem != null) return Result.fail(problem);
        return scheduleDeclaration(sim, from, to);
    }

    Result executeMapDeclaration(SandboxSim sim, int from, int to) {
        String problem = declarationProblem(sim, from, to);
        if (problem != null) return Result.fail(problem);
        // 地图主动宣战要保护王国的每一份盟约。
        for (Alliance alliance : alliances.values()) {
            if (alliance.has(from) && alliance.has(to)) {
                return Result.fail(allianceDeclarationProblem(alliance));
            }
        }
        return scheduleDeclaration(sim, from, to);
    }

    private static String allianceDeclarationProblem(Alliance alliance) {
        return "你们还在「" + alliance.name + "」里，想宣战先退盟";
    }

    private Result scheduleDeclaration(SandboxSim sim, int from, int to) {
        Polity attacker = sim.polity(from);
        Polity defender = sim.polity(to);
        long key = SimRules.stanceKey(from, to);
        int prepDays = SimRules.difficultyWarPrepDays(warPrepDays, difficulty);
        long startDay = sim.day() + prepDays;
        sim.setStance(from, to, Stance.TENSION);
        warStartDay.put(key, new WarPreparation(startDay, from));

        // 通牒不需要答复，落地即生效：状态直接记 ACCEPTED
        DiplomacyMail mail = createMailAt(sim, from, to, MailType.DECLARE_WAR, MailStatus.ACCEPTED, "");
        announce("📜 " + SimRules.doctrineWarCry(attacker.doctrine) + attacker.name + " 向 "
                + defender.name + " 宣战，" + prepDays
                + " 天后（第 " + startDay + " 天）开战");
        honorWarPacts(sim, from, to, startDay, false);
        return Result.ok(attacker.name + " 向 " + defender.name + " 宣战，第 " + startDay + " 天开战（信 #" + mail.id + "）", mail);
    }

    private void honorWarPacts(SandboxSim sim, int from, int to, long startDay, boolean immediate) {
        List<Integer> attackers = pactFollowers(sim, from, to);
        List<Integer> defenders = pactFollowers(sim, to, from);
        // 同时受两方约束的成员留在原关系中。主战双方始终留在自己这一侧。
        Set<Integer> shared = new HashSet<>(attackers);
        shared.retainAll(defenders);
        attackers.removeAll(shared);
        defenders.removeAll(shared);
        attackers.addFirst(from);
        defenders.addFirst(to);
        for (int attacker : attackers) {
            for (int defender : defenders) {
                if (!canFollowWar(sim, attacker, defender)) continue;
                sim.setStance(attacker, defender, immediate ? Stance.WAR : Stance.TENSION);
                if (!immediate) {
                    warStartDay.put(SimRules.stanceKey(attacker, defender), new WarPreparation(startDay, attacker));
                }
                announce("🤝 参战约定生效，" + sim.polityName(attacker) + " 与 " + sim.polityName(defender)
                        + (immediate ? " 现已开战" : " 将于第 " + startDay + " 天开战"));
            }
        }
    }

    private List<Integer> pactFollowers(SandboxSim sim, int principal, int opponent) {
        Alliance alliance = allianceOf(principal);
        boolean bindsAllies = alliance != null && alliance.level >= SimRules.ALLY_WAR_FOLLOW_MIN_LEVEL;
        int root = rootPolityOf(sim, principal);
        var followers = new ArrayList<Integer>();
        for (Polity member : sim.state.polities.values()) {
            if (member.id == principal || member.id == opponent || member.cityIds.isEmpty()) continue;
            if (rootPolityOf(sim, member.id) == root || bindsAllies && alliance.has(member.id)) {
                followers.add(member.id);
            }
        }
        followers.sort(Integer::compare);
        return followers;
    }

    private boolean canFollowWar(SandboxSim sim, int from, int to) {
        if (rootPolityOf(sim, from) == rootPolityOf(sim, to)) return false;
        Stance existing = sim.stance(from, to);
        return (existing == Stance.PEACE || existing == Stance.TRUCE)
                && !areAllies(from, to) && !inTruce(from, to, sim.day())
                && peaceCooldownUntil.getOrDefault(SimRules.stanceKey(from, to), -1L) < sim.day();
    }

    /**
     * 背叛 / 造反：单方面撕破脸，跳过备战期当场开战，代价是声望
     * {@link SimRules#BETRAY_RENOWN_PENALTY}，并且全服公告。
     *
     * <p>两种情形走同一条路：盟友背叛（退出联盟）、附庸造反（解除附庸）。</p>
     */
    String betrayalProblem(SandboxSim sim, int from, int to) {
        Polity traitor = sim.polity(from);
        Polity victim = sim.polity(to);
        if (traitor == null || victim == null) {
            return "王国不存在：" + (traitor == null ? "#" + from : "#" + to);
        }
        if (from == to) return "不能背叛自己";
        if (traitor.cityIds.isEmpty() || victim.cityIds.isEmpty()) return "其中一方已失去所有城池，无法开战";
        if (sim.stance(from, to) == Stance.WAR) return "已经在打了";
        if (inTruce(from, to, sim.day())) return "双方仍在停战期，期满才能开战";
        if (traitor.vassalOf != to && !areAllies(from, to)) {
            return "你和 " + victim.name + " 既不是盟友也不是附庸关系，谈不上背叛";
        }
        return null;
    }

    Result executeBetrayal(SandboxSim sim, int from, int to) {
        String problem = betrayalProblem(sim, from, to);
        if (problem != null) return Result.fail(problem);
        Polity traitor = sim.polity(from);
        Polity victim = sim.polity(to);
        boolean wasVassal = traitor.vassalOf == to;
        Alliance shared = allianceOf(from);
        boolean wasAlly = shared != null && shared.has(to);
        if (wasVassal) {
            traitor.vassalOf = 0;
            lastTributeDay.remove(from);
            expireReleaseRequests(from, to);
        }
        if (wasAlly) {
            withdrawFromAlliance(sim, from, to, shared);
        }
        int distrustDays = wasAlly && isNewPact(shared, from, to, sim.day())
                ? DiplomaticMemory.NEW_PACT_BETRAYAL_DAYS : DiplomaticMemory.BETRAYAL_DAYS;
        history.remember(DiplomaticMemory.Kind.RUPTURE, from, to, sim.day(), distrustDays);
        traitor.renown = Math.max(0, traitor.renown - SimRules.BETRAY_RENOWN_PENALTY);
        long key = SimRules.stanceKey(from, to);
        warStartDay.remove(key);
        peaceCooldownUntil.remove(key);
        sim.setStance(from, to, Stance.WAR);
        DiplomacyMail mail = createMailAt(sim, from, to, MailType.BETRAY, MailStatus.ACCEPTED, "");
        announce("🗡 " + traitor.name + (wasVassal ? " 造反，脱离 " : " 背叛了盟友 ") + victim.name
                + "，当场开战（声望 -" + SimRules.BETRAY_RENOWN_PENALTY
                + "），旧怨留到第 " + (sim.day() + distrustDays) + " 天");
        honorWarPacts(sim, from, to, sim.day(), true);
        emitMemory(sim, DiplomaticMemory.KEY_BETRAYAL, traitor, victim, SimEvent.NO_POS, SimEvent.NO_POS,
                traitor.name, victim.name, sim.day() + distrustDays);
        return Result.ok(traitor.name + (wasVassal ? " 造反" : " 背叛") + "，对 " + victim.name
                + " 立刻开战，声望掉到 " + traitor.renown, mail);
    }

    // ---------------------------------------------------------------- 答复

    /**
     * 答复一封信。
     *
     * @param decision    {@link MailStatus#ACCEPTED} / {@link MailStatus#REJECTED} / {@link MailStatus#COUNTERED}
     * @param counterType 反提时新信的类型，其它情况传 null
     * @param note        这条答复上带的附言；反提时随新信带给对方
     */
    /** 不带附言的答复（AI 与命令行走这条）。 */
    public Result respond(SimControl ctl, long mailId, int responderPolityId, MailStatus decision,
                          MailType counterType) {
        SandboxSim sim = (SandboxSim) ctl;
        return respond(sim, mailId, responderPolityId, decision, counterType, "");
    }


    public Result respond(SimControl ctl, long mailId, int responderPolityId, MailStatus decision,
                          MailType counterType, String note) {
        return respond((SandboxSim) ctl, mailId, responderPolityId, decision, counterType, note, false);
    }

    Result respond(SandboxSim sim, long mailId, int responderPolityId, MailStatus decision,
                   MailType counterType, String note, boolean approvedOrder) {
        DiplomacyMail mail = mail(mailId);
        if (mail == null) {
            return Result.fail("没有这封信：#" + mailId);
        }
        if (!mail.addressedTo(responderPolityId)) {
            return Result.fail("这封信不是寄给你的");
        }
        if (!mail.pending()) {
            return Result.fail("这封信已经结案了：" + mail.status.label());
        }
        if (decision == null) {
            return Result.fail("没有这种答复");
        }
        if (isIndependenceMail(mail)
                && (!VassalIndependence.isAiVassalOf(sim, sim.polity(mail.fromPolityId), sim.polity(mail.toPolityId))
                || !VassalIndependence.candidates(sim).containsKey(mail.fromPolityId))) {
            mail.status = MailStatus.EXPIRED;
            return Result.fail("独立请求已失效");
        }
        return switch (decision) {
            case ACCEPTED -> accept(sim, mail);
            case REJECTED -> {
                mail.status = MailStatus.REJECTED;
                yield Result.ok("已拒绝 #" + mail.id + "（" + mail.type.label() + "）");
            }
            case COUNTERED -> counter(sim, mail, counterType, note, approvedOrder);
            default -> Result.fail("答复只能是 accept / reject / counter");
        };
    }

    private Result counter(SandboxSim sim, DiplomacyMail mail, MailType counterType, String note, boolean approvedOrder) {
        if (counterType == null) {
            return Result.fail("反提要说明用什么类型");
        }
        if (WarCounsel.isHostileOrder(counterType)) {
            Result result = approvedOrder ? WarCounsel.execute(sim, mail.toPolityId, mail.fromPolityId, counterType)
                    : WarCounsel.requestCounter(sim, mail, counterType);
            if (result.mail() != null) {
                mail.status = MailStatus.COUNTERED;
                mail.counterId = result.mail().id;
            }
            return result;
        }
        mail.status = MailStatus.COUNTERED;
        DiplomacyMail fresh = createMailAt(sim, mail.toPolityId, mail.fromPolityId, counterType, MailStatus.PENDING, note);
        mail.counterId = fresh.id;
        return Result.ok("已反提 #" + fresh.id + "（" + counterType.label() + "）", fresh);
    }

    private Result accept(SandboxSim sim, DiplomacyMail mail) {
        Polity sender = sim.polity(mail.fromPolityId);
        Polity responder = sim.polity(mail.toPolityId);
        if (sender == null || responder == null) {
            mail.status = MailStatus.EXPIRED;
            return Result.fail("有一方已经不存在了，这封信作废");
        }
        boolean subjectPair = sender.vassalOf == responder.id || responder.vassalOf == sender.id;
        if (subjectPair && (mail.type == MailType.PEACE || mail.type == MailType.ALLIANCE
                || mail.type == MailType.BREAK_ALLIANCE)) {
            mail.status = MailStatus.EXPIRED;
            return Result.fail("双方已立下附庸关系，旧约作废");
        }
        switch (mail.type) {
            case PEACE -> {
                sim.setStance(mail.fromPolityId, mail.toPolityId, Stance.PEACE);
                long key = SimRules.stanceKey(mail.fromPolityId, mail.toPolityId);
                warStartDay.remove(key);
                peaceCooldownUntil.put(key, sim.day() + SimRules.PEACE_COOLDOWN_DAYS);
                mail.status = MailStatus.ACCEPTED;
                announce("🕊 " + sender.name + " 与 " + responder.name + " 停战，"
                        + SimRules.PEACE_COOLDOWN_DAYS + " 天内不得再宣战");
                return Result.ok("已接受求和，双方停战，冷却到第 "
                        + (sim.day() + SimRules.PEACE_COOLDOWN_DAYS) + " 天");
            }
            case ALLIANCE -> {
                String distrust = allianceDistrust(sim, sender.id, responder.id);
                if (distrust != null) {
                    mail.status = MailStatus.EXPIRED;
                    return Result.fail(distrust);
                }
                Alliance alliance = allianceOf(mail.fromPolityId);
                if (alliance == null) {
                    alliance = allianceOf(mail.toPolityId);
                }
                if (alliance == null) {
                    int allianceId = nextAllianceId++;
                    alliance = new Alliance(allianceId, sender.name + "联盟",
                            AlliancePalette.colorOf(allianceId), sim.day());
                    alliances.put(alliance.id, alliance);
                }
                joinAlliance(alliance, sender.id, sim.day());
                joinAlliance(alliance, responder.id, sim.day());
                sim.setStance(mail.fromPolityId, mail.toPolityId, Stance.ALLIANCE);
                mail.status = MailStatus.ACCEPTED;
                announce("🤝 " + sender.name + " 与 " + responder.name + " 结盟（" + alliance.name + " Lv" + alliance.level + "）");
                sim.recordAllianceFormed(sender.name, responder.name, "respond");
                return Result.ok("已结盟：" + alliance.describe());
            }
            case BREAK_ALLIANCE -> {
                Alliance shared = allianceOf(sender.id);
                if (shared == null || !shared.has(responder.id)) {
                    mail.status = MailStatus.EXPIRED;
                    return Result.fail("双方已经不在同一个联盟，旧信作废");
                }
                boolean early = isNewPact(shared, sender.id, responder.id, sim.day());
                withdrawFromAlliance(sim, sender.id, 0, shared);
                history.remember(DiplomaticMemory.Kind.PACT_ENDED, sender.id, responder.id, sim.day(), 0);
                mail.status = MailStatus.ACCEPTED;
                if (early) {
                    int renownLost = Math.min(sender.renown, SimRules.BETRAY_RENOWN_PENALTY / 2);
                    sender.renown -= renownLost;
                    long recoverDay = sim.day() + DiplomaticMemory.EARLY_BREAK_DAYS;
                    emitMemory(sim, DiplomaticMemory.KEY_EARLY_BREAK, sender, responder, SimEvent.NO_POS,
                            SimEvent.NO_POS, sender.name, responder.name, renownLost, recoverDay);
                    String cost = "新盟早退，" + sender.name + " 声望 -" + renownLost
                            + "，旧怨留到第 " + recoverDay + " 天";
                    announce("💔 " + sender.name + " 退出了与 " + responder.name + " 的联盟。" + cost);
                    return Result.ok("已接受解盟。" + cost);
                }
                announce("💔 " + sender.name + " 退出了与 " + responder.name + " 的联盟");
                return Result.ok("已接受解盟");
            }
            case VASSAL -> {
                String conflict = vassalageConflict(sim, sender, responder);
                if (conflict != null) {
                    mail.status = MailStatus.EXPIRED;
                    return Result.fail(conflict);
                }
                responder.vassalOf = mail.fromPolityId;
                lastTributeDay.put(responder.id, sim.day());
                long pair = SimRules.stanceKey(sender.id, responder.id);
                warStartDay.remove(pair);
                sim.state.tensionSince.remove(pair);
                sim.state.warDelay.remove(pair);
                sim.setStance(mail.fromPolityId, mail.toPolityId, Stance.VASSAL);
                expireIndependenceWarnings(responder.id);
                mail.status = MailStatus.ACCEPTED;
                announce("🏳 " + responder.name + " 向 " + sender.name + " 称臣，每 "
                        + SimRules.VASSAL_TRIBUTE_DAYS + " 天上缴一次");
                return Result.ok("已接受附庸：" + responder.name + " → " + sender.name);
            }
            case RELEASE_VASSAL -> {
                boolean independence = isIndependenceMail(mail);
                if (independence && !VassalIndependence.isAiVassalOf(sim, sender, responder)) {
                    mail.status = MailStatus.EXPIRED;
                    return Result.fail("独立请求已失效");
                }
                // 谁附庸谁：递信那侧或收信那侧，总有一个的 vassalOf 指向另一个。
                int vassalId = sender.vassalOf == responder.id ? sender.id
                        : (responder.vassalOf == sender.id ? responder.id : 0);
                if (vassalId == 0) {
                    mail.status = MailStatus.EXPIRED;
                    return Result.fail("附庸关系已经不存在了，这封信作废");
                }
                int overlordId = vassalId == sender.id ? responder.id : sender.id;
                mail.status = MailStatus.ACCEPTED;
                Result result = releaseVassal(sim, vassalId, overlordId);
                if (independence && result.ok()) {
                    startTruceBetween(sim, vassalId, overlordId);
                    sim.emit(SimEventKind.VASSAL_INDEPENDENCE_GRANTED, vassalId, overlordId,
                            SimEvent.NO_POS, SimEvent.NO_POS, SimEvent.KEY_VASSAL_INDEPENDENCE_GRANTED,
                            sender.name, responder.name);
                    announce("🕊 " + sender.name + " 已获准独立，双方约定停战至第 "
                            + peaceCooldownUntil(vassalId, overlordId) + " 天");
                }
                return result;
            }
            case THREAT -> {
                mail.status = MailStatus.ACCEPTED;
                return Result.ok("已回应威胁 #" + mail.id);
            }
            default -> {
                mail.status = MailStatus.ACCEPTED;
                return Result.ok("已接受 #" + mail.id);
            }
        }
    }

    /**
     * 退出所在联盟：移出成员表，只剩一国时解除联盟。
     *
     * <p>Item 319：从 {@code private} 放宽到<b>包内可见</b>，好让同包的客户端 / UI 侧直接调；
     * 退盟 UI 入口留给后续单，本棒只开可见性。</p>
     */
    void leaveAlliance(int polityId) {
        Alliance alliance = allianceOf(polityId);
        if (alliance == null) {
            return;
        }
        alliance.memberPolityIds.remove(polityId);
        if (alliance.memberPolityIds.size() < 2) {
            alliances.remove(alliance.id);
        }
    }

    /**
     * 和平解除附庸（item 208）：不经战争、不扣声望，双方回 {@link Stance#PEACE}。
     *
     * <p>造反（{@link #betray}）那条路仍然保留：它照样当场开战、扣声望，只是也走这里收尾。
     * 上缴账本当天就清，已经交出去的兵（{@code City.tributeDelta}）不会退回 —— 那些人是真的走了。</p>
     */
    private Result releaseVassal(SandboxSim sim, int vassalId, int overlordId) {
        Polity vassal = sim.polity(vassalId);
        Polity overlord = sim.polity(overlordId);
        if (vassal == null || overlord == null) {
            return Result.fail("有一方已经不在了，这桩附庸作废");
        }
        vassal.vassalOf = 0;
        lastTributeDay.remove(vassalId);
        history.remember(DiplomaticMemory.Kind.FREEDOM, overlordId, vassalId, sim.day(), 0);
        expireReleaseRequests(vassalId, overlordId);
        if (sim.stance(vassalId, overlordId) == Stance.VASSAL) {
            sim.setStance(vassalId, overlordId, Stance.PEACE);
        }
        announce("🕊 " + overlord.name + " 与 " + vassal.name + " 解除附庸关系（没打仗，也没掉声望）");
        return Result.ok(vassal.name + " 不再是 " + overlord.name + " 的附庸了");
    }

    private void withdrawFromAlliance(SandboxSim sim, int leaving, int betrayed, Alliance alliance) {
        leaveAlliance(leaving);
        for (int member : alliance.memberPolityIds) {
            if (member == betrayed || sim.polity(member) == null) {
                continue;
            }
            if (sim.stance(leaving, member) == Stance.ALLIANCE) {
                sim.setStance(leaving, member, Stance.PEACE);
            }
            if (isNewPact(alliance, leaving, member, sim.day())) {
                history.remember(DiplomaticMemory.Kind.RUPTURE, leaving, member, sim.day(),
                        DiplomaticMemory.EARLY_BREAK_DAYS);
            }
        }
    }

    private static void emitMemory(SandboxSim sim, String key, Polity from, Polity to,
                                   int x, int z, Object... params) {
        String text;
        if (DiplomaticMemory.KEY_RELIEF.equals(key)) {
            text = String.valueOf(params[0]) + " 向 " + params[1] + " 的 " + params[2]
                    + " 送来救济粮 " + params[3];
        } else if (DiplomaticMemory.KEY_EARLY_BREAK.equals(key)) {
            text = String.valueOf(params[0]) + " 刚与 " + params[1] + " 结盟便退盟，信任冷却至第 " + params[3] + " 天";
        } else {
            text = String.valueOf(params[0]) + " 背叛了 " + params[1] + "，旧怨留到第 " + params[2] + " 天";
        }
        sim.emitChronicleEvent(SimEventKind.ALLIANCE_FORMED, from.id, to.id, x, z, key, text, params);
    }

    // ---------------------------------------------------------------- 附庸

    /**
     * 要求对方当附庸。硬条件：对方总兵力 ≤ 自己总兵力的
     * {@link SimRules#VASSAL_STRENGTH_RATIO}（50%），也就是「打赢了才有资格提」。
     */
    public Result requestVassal(SimControl ctl, int overlordId, int targetId, String note) {
        SandboxSim sim = (SandboxSim) ctl;
        Polity overlord = sim.polity(overlordId);
        Polity target = sim.polity(targetId);
        if (overlord == null || target == null) {
            return Result.fail("王国不存在：" + (overlord == null ? "#" + overlordId : "#" + targetId));
        }
        if (overlordId == targetId) {
            return Result.fail("不能要求自己当附庸");
        }
        String conflict = vassalageConflict(sim, overlord, target);
        if (conflict != null) {
            return Result.fail(conflict);
        }
        int mine = overlord.totalTroops();
        int theirs = target.totalTroops();
        if (theirs > (int) (mine * SimRules.VASSAL_STRENGTH_RATIO)) {
            return Result.fail("打不服：对方兵力 " + theirs + "，要压到你的 " + mine + " 的 "
                    + Math.round(SimRules.VASSAL_STRENGTH_RATIO * 100) + "% 以下才有资格要求附庸");
        }
        if (hasPending(overlordId, targetId, MailType.VASSAL)) {
            return Result.fail("已经有一封附庸信在路上，等对方答复");
        }
        DiplomacyMail mail = createMailAt(sim, overlordId, targetId, MailType.VASSAL, MailStatus.PENDING, note);
        return Result.ok(overlord.name + " 要求 " + target.name + " 称臣（信 #" + mail.id + "）", mail);
    }

    private String vassalageConflict(SandboxSim sim, Polity overlord, Polity target) {
        if (target.vassalOf == overlord.id) {
            return target.name + " 已经是你的附庸了";
        }
        if (target.vassalOf != 0) {
            return target.name + " 已经是别国的附庸了";
        }
        if (overlord.vassalOf != 0) {
            return "附庸不能收附庸";
        }
        Alliance alliance = allianceOf(overlord.id);
        if (sim.stance(overlord.id, target.id) == Stance.ALLIANCE || (alliance != null && alliance.has(target.id))) {
            return "双方仍有盟约，须先解除盟约才能称臣";
        }
        if (inTruce(overlord.id, target.id, sim.day())) {
            return "双方仍在停战期，停战期满后才能要求称臣";
        }
        return null;
    }

    // ---------------------------------------------------------------- 每日推进

    /** 邮件的发信日和状态随存档保存。每轮 AI 外交复核仍待答的独立请求。 */
    void updateVassalIndependence(SandboxSim sim) {
        if (sim.state.polities.values().stream().noneMatch(polity -> polity.vassalOf != 0)) {
            return;
        }
        Map<Integer, VassalIndependence.Pressure> candidates = VassalIndependence.candidates(sim);
        Map<Integer, DiplomacyMail> latestNotices = new LinkedHashMap<>();
        Set<Long> pendingReleaseRequests = new HashSet<>();
        for (DiplomacyMail mail : mails) {
            if (isIndependenceMail(mail)) {
                if (!VassalIndependence.isAiVassalOf(sim, sim.polity(mail.fromPolityId), sim.polity(mail.toPolityId))) {
                    if (mail.pending()) {
                        mail.status = MailStatus.EXPIRED;
                    }
                    continue;
                }
                if (mail.pending() && !candidates.containsKey(mail.fromPolityId)) {
                    mail.status = MailStatus.EXPIRED;
                }
                latestNotices.put(mail.fromPolityId, mail);
            } else if (mail.type == MailType.RELEASE_VASSAL && mail.pending()) {
                pendingReleaseRequests.add(SimRules.stanceKey(mail.fromPolityId, mail.toPolityId));
            } else if (mail.type == MailType.VASSAL && mail.status == MailStatus.ACCEPTED) {
                // 新一轮称臣重新协商。此前同一对王国的拒绝和预警到此为止。
                DiplomacyMail earlier = latestNotices.get(mail.toPolityId);
                if (earlier != null && earlier.toPolityId == mail.fromPolityId) {
                    if (earlier.pending()) {
                        earlier.status = MailStatus.EXPIRED;
                    }
                    latestNotices.remove(mail.toPolityId);
                }
            }
        }

        for (int vassalId : candidates.keySet()) {
            VassalIndependence.Pressure pressure = candidates.get(vassalId);
            DiplomacyMail notice = latestNotices.get(vassalId);
            if (pressure == null) {
                if (notice != null && notice.pending()) {
                    notice.status = MailStatus.EXPIRED;
                }
                continue;
            }
            Polity vassal = sim.polity(vassalId);
            Polity overlord = sim.polity(vassal.vassalOf);
            long key = SimRules.stanceKey(vassal.id, overlord.id);
            if (pendingReleaseRequests.contains(key)) {
                continue;
            }
            boolean playerOverlord = VassalIndependence.isPlayerControlled(sim, overlord);
            if (notice != null && notice.pending()) {
                if (playerOverlord) {
                    notice.note = INDEPENDENCE_PLAYER_NOTE;
                } else if (INDEPENDENCE_AI_NOTE.equals(notice.note)
                        && sim.day() - notice.createdDay >= INDEPENDENCE_WARNING_DAYS) {
                    if (accept(sim, notice).ok()) {
                        // 解除一层臣属会改变其下属的宗主与战时压力。后续请求按新局面复核。
                        candidates = VassalIndependence.candidates(sim);
                    }
                }
                continue;
            }
            if (notice != null && (notice.status == MailStatus.REJECTED || notice.status == MailStatus.COUNTERED
                    || sim.day() - notice.createdDay < SimRules.MAIL_EXPIRE_DAYS)) {
                continue;
            }
            DiplomacyMail warning = createMailAt(sim, vassal.id, overlord.id, MailType.RELEASE_VASSAL,
                    MailStatus.PENDING, "");
            warning.note = playerOverlord ? INDEPENDENCE_PLAYER_NOTE : INDEPENDENCE_AI_NOTE;
            sim.emit(SimEventKind.VASSAL_INDEPENDENCE_WARNED, vassal.id, overlord.id,
                    SimEvent.NO_POS, SimEvent.NO_POS, SimEvent.KEY_VASSAL_INDEPENDENCE_WARNED,
                    vassal.name, overlord.name);
            String warPrefix = pressure == VassalIndependence.Pressure.GOVERNANCE ? " " : " 战事未平，";
            announce("🕊 " + vassal.name + warPrefix + pressure.description
                    + "，向 " + overlord.name + " 请求和平独立");
        }
    }

    private static boolean isIndependenceMail(DiplomacyMail mail) {
        return mail.type == MailType.RELEASE_VASSAL
                && (INDEPENDENCE_AI_NOTE.equals(mail.note) || INDEPENDENCE_PLAYER_NOTE.equals(mail.note));
    }

    private void expireIndependenceWarnings(int vassalId) {
        for (DiplomacyMail mail : mails) {
            if (mail.fromPolityId == vassalId && mail.pending() && isIndependenceMail(mail)) {
                mail.status = MailStatus.EXPIRED;
            }
        }
    }

    private void expireReleaseRequests(int vassalId, int overlordId) {
        long pair = SimRules.stanceKey(vassalId, overlordId);
        for (DiplomacyMail mail : mails) {
            if (mail.type == MailType.RELEASE_VASSAL && mail.pending()
                    && SimRules.stanceKey(mail.fromPolityId, mail.toPolityId) == pair) {
                mail.status = MailStatus.EXPIRED;
            }
        }
    }

    /**
     * 每天跑一次（{@code SandboxSim.tick()} 里 ⑤ 之后、⑥ 之前）。做四件事：
     * <ol>
     *   <li>备战倒计时到期 → TENSION 转 WAR，公告一次；</li>
     *   <li>联盟按存在天数涨级；</li>
     *   <li>附庸每 {@link SimRules#VASSAL_TRIBUTE_DAYS} 天上缴粮食和兵力；</li>
     *   <li>过期信件作废 + 声望自然增长。</li>
     * </ol>
     */
    void dailyTick(SandboxSim sim) {
        long day = sim.day();
        history.expire(day);
        expireMails(sim);
        tickWarCountdowns(sim, day);
        answerPlayerRequests(sim, day);
        tickAlliances(sim, day);
        tickTributes(sim, day);
        tickRenown(sim);
    }

    /** 玩家来信在次日由电脑收信国复核。真人收件、独立请求和纯模拟仍由原流程处理。 */
    private void answerPlayerRequests(SandboxSim sim, long day) {
        for (var letter : List.copyOf(mails)) {
            if (!letter.pending() || letter.createdDay >= day || !sim.isPlayerPolity(letter.fromPolityId)
                    || sim.isPlayerPolity(letter.toPolityId)
                    || letter.type != MailType.ALLIANCE && letter.type != MailType.VASSAL) continue;
            Polity sender = sim.polity(letter.fromPolityId);
            Polity receiver = sim.polity(letter.toPolityId);
            if (sender == null || receiver == null || sender.cityIds.isEmpty() || receiver.cityIds.isEmpty()) {
                letter.status = MailStatus.EXPIRED;
                continue;
            }
            boolean willing;
            if (letter.type == MailType.ALLIANCE) {
                willing = sim.stance(sender.id, receiver.id) == Stance.PEACE && !inTruce(sender.id, receiver.id, day)
                        && sender.renown >= SimRules.ALLIANCE_RENOWN_MIN && receiver.vassalOf == 0 && sender.vassalOf == 0
                        && allianceOf(receiver.id) == null && allianceDistrust(sim, sender.id, receiver.id) == null
                        && !sim.aiDiplomacy.canPressWar(receiver, sender);
            } else {
                // 出征不能让在外的兵力从对方的判断中消失。
                long mine = strengthInField(sim, sender);
                long theirs = strengthInField(sim, receiver);
                willing = mine > 0 && theirs <= mine * SimRules.VASSAL_STRENGTH_RATIO
                        && allianceOf(receiver.id) == null && vassalageConflict(sim, sender, receiver) == null;
            }
            var result = respond(sim, letter.id, receiver.id, willing ? MailStatus.ACCEPTED : MailStatus.REJECTED, null);
            if (result.ok() && !willing) announce(receiver.name + "拒绝了" + sender.name + "的" + letter.type.label() + "请求。");
            if (letter.status == MailStatus.ACCEPTED && letter.type == MailType.ALLIANCE) {
                for (var other : mails) {
                    if (other.pending() && other.type == MailType.ALLIANCE && other.fromPolityId == receiver.id
                            && other.toPolityId == sender.id) other.status = MailStatus.EXPIRED;
                }
            }
        }
    }

    private static long strengthInField(SandboxSim sim, Polity owner) {
        long total = 0;
        for (int id : owner.cityIds) {
            var city = sim.city(id);
            if (city != null && city.polityId == owner.id) total += city.troops;
        }
        for (var army : sim.armies()) if (army.polityId == owner.id) total += army.strength;
        return total;
    }

    private void expireMails(SandboxSim sim) {
        for (DiplomacyMail mail : mails) {
            if (!mail.pending()) {
                continue;
            }
            if (isIndependenceMail(mail)) {
                Polity overlord = sim.polity(mail.toPolityId);
                if (!VassalIndependence.isAiVassalOf(sim, sim.polity(mail.fromPolityId), overlord)) {
                    mail.status = MailStatus.EXPIRED;
                    continue;
                }
                // AI 之间按模拟天复核。玩家仍按服务端 tick 的正常答复窗口处理。
                if (INDEPENDENCE_AI_NOTE.equals(mail.note) && !VassalIndependence.isPlayerControlled(sim, overlord)) {
                    continue;
                }
            }
            if (tickCount - mail.createdTick >= SimRules.REPLY_WINDOW_TICKS) {
                mail.status = MailStatus.EXPIRED;
            }
        }
    }

    private void tickWarCountdowns(SandboxSim sim, long day) {
        if (warStartDay.isEmpty()) {
            return;
        }
        List<Long> due = new ArrayList<>();
        for (var entry : warStartDay.entrySet()) {
            if (day >= entry.getValue().day()) {
                due.add(entry.getKey());
            }
        }
        for (Long key : due) {
            int a = warStartDay.remove(key).attacker();
            int b = a == lowIdOf(key) ? highIdOf(key) : lowIdOf(key);
            if (sim.polity(a) == null || sim.polity(b) == null) {
                continue;
            }
            if (sim.stance(a, b) != Stance.TENSION) {
                continue;
            }
            sim.setStance(a, b, Stance.WAR);

            Polity pa = sim.polity(a);
            Polity pb = sim.polity(b);
            announce("⚔ 第 " + day + " 天，" + pa.name + " 与 " + pb.name + " 的备战期结束，正式开战");
        }
    }

    private void tickAlliances(SandboxSim sim, long day) {
        for (Alliance alliance : alliances.values()) {
            alliance.refreshLevel(day);
        }
    }

    private void tickTributes(SandboxSim sim, long day) {
        for (Polity vassal : sim.polities()) {
            if (vassal.vassalOf == 0) {
                continue;
            }
            long last = lastTributeDay.getOrDefault(vassal.id, day);
            if (day - last < SimRules.VASSAL_TRIBUTE_DAYS) {
                continue;
            }
            payTribute(sim, vassal);
            lastTributeDay.put(vassal.id, day);
        }
    }

    /**
     * 上缴：附庸每座城扣 20% 粮、10% 兵，汇总进宗主的都城。
     *
     * <p><b>兵是真扣的（item 208 修）</b>：驻军每天由「人口 / 10」重算，光在当天减
     * {@code city.troops} 第二天就按人口长回来，等于白交。所以这里同时把扣掉的数目记进
     * {@link City#tributeDelta}（持久项，存盘），宗主都城那侧记正数；每天的驻军重算都会把它
     * 算进去（{@link SimRules#garrisonWithTribute}），交出去的兵不会「次日回满」。
     * 附庸一侧被 {@link SimRules#VASSAL_TRIBUTE_TROOPS_CAP_PERCENT} 封顶，最多扣掉基准驻军的一半，
     * 免得几轮之后附庸彻底没兵可守。</p>
     *
     * <p>粮本来就是真扣（粮库不按人口重算），这一半逻辑没动。</p>
     */
    private void payTribute(SandboxSim sim, Polity vassal) {
        Polity overlord = sim.polity(vassal.vassalOf);
        if (overlord == null) {
            vassal.vassalOf = 0;
            lastTributeDay.remove(vassal.id);
            return;
        }
        City capital = capitalOf(sim, overlord);
        if (capital == null) {
            return;
        }
        int foodPaid = 0;
        int troopsPaid = 0;
        for (int cityId : vassal.cityIds) {
            City city = sim.city(cityId);
            if (city == null) {
                continue;
            }
            int food = city.food * SimRules.VASSAL_TRIBUTE_FOOD_PERCENT / 100;
            if (food > 0) {
                city.food -= food;
                foodPaid += food;
            }
            int troops = tributeTroopsOf(city);
            if (troops > 0) {
                city.tributeDelta -= troops;
                city.troops = Math.max(0, city.troops - troops);
                troopsPaid += troops;
            }
        }
        if (foodPaid <= 0 && troopsPaid <= 0) {
            return;
        }
        capital.food += foodPaid;
        if (troopsPaid > 0) {
            // 宗主那边也记成持久项：不然收到的兵第二天同样被人口重算抹掉
            capital.tributeDelta += troopsPaid;
            capital.troops += troopsPaid;
        }
        announce("💰 " + vassal.name + " 向宗主 " + overlord.name + " 上缴粮 " + foodPaid + "、兵 " + troopsPaid);
    }

    /**
     * 这座城这次能缴多少兵：驻军的 {@link SimRules#VASSAL_TRIBUTE_TROOPS_PERCENT}%，
     * 并且不超过「扣减还允许加多少」（累计扣减封顶在基准驻军的一半）。
     */
    private static int tributeTroopsOf(City city) {
        int base = SimRules.garrisonForPopulation(city.population, city.policy);
        int floor = -(base * SimRules.VASSAL_TRIBUTE_TROOPS_CAP_PERCENT / 100);
        int room = Math.max(0, city.tributeDelta - floor);
        return Math.min(city.troops * SimRules.VASSAL_TRIBUTE_TROOPS_PERCENT / 100, room);
    }

    private static City capitalOf(SandboxSim sim, Polity polity) {
        City capital = polity.capitalCityId == 0 ? null : sim.city(polity.capitalCityId);
        if (capital != null) {
            return capital;
        }
        for (int cityId : polity.cityIds) {
            City city = sim.city(cityId);
            if (city != null) {
                return city;
            }
        }
        return null;
    }

    private record Relief(Polity donor, City source, int food, boolean repayingHelp) {}

    void sendEmergencyRelief(SandboxSim sim, DiplomaticMemory.View memory) {
        boolean physical = sim.usesPhysicalFood();
        Set<Integer> sentToday = new HashSet<>();
        for (Polity recipient : sim.state.polities.values()) {
            City target = capitalOf(sim, recipient);
            if (target == null || target.polityId != recipient.id || target.food > 0
                    || physical && (target.population <= 0 || sim.relocating(target.id) || grainShipments.incoming(target))) {
                continue;
            }
            Relief best = null;
            for (Polity donor : sim.state.polities.values()) {
                if (donor.id == recipient.id || sentToday.contains(donor.id)
                        || !physical && sim.isPlayerPolity(donor.id)) {
                    continue;
                }
                Relief option = reliefFrom(sim, donor, recipient, target, memory.between(donor.id, recipient.id));
                if (option != null && (best == null || betterRelief(option, best))) {
                    best = option;
                }
            }
            if (best != null) {
                sentToday.add(best.donor().id);
                sentToday.add(recipient.id);
                if (physical) {
                    grainShipments.dispatch(sim, best.source(), target, best.food(), best.repayingHelp());
                } else {
                    best.source().food -= best.food();
                    target.food += best.food();
                    recordRelief(sim, best.donor(), recipient, target, best.food(), best.repayingHelp());
                }
            }
        }
    }

    boolean canDeliverRelief(SandboxSim sim, GrainShipment shipment) {
        Polity recipient = sim.polity(shipment.targetPolityId());
        return recipient != null && allowsRelief(sim, shipment.sourcePolityId(), recipient,
                memory().between(shipment.sourcePolityId(), recipient.id));
    }

    void recordReliefArrival(SandboxSim sim, GrainShipment shipment, City target, int delivered) {
        recordRelief(sim, sim.polity(shipment.sourcePolityId()), sim.polity(shipment.targetPolityId()),
                target, delivered, shipment.repayingHelp());
    }

    private void recordRelief(SandboxSim sim, Polity donor, Polity recipient, City target, int food, boolean repay) {
        history.remember(DiplomaticMemory.Kind.RELIEF, donor.id, recipient.id, sim.day(), food);
        emitMemory(sim, DiplomaticMemory.KEY_RELIEF, donor, recipient, target.x, target.z,
                donor.name, recipient.name, target.name, food);
        announce("🌾 " + donor.name + " 向 " + recipient.name + " 的 " + target.name
                + " 送来救济粮 " + food + (repay ? "，回报旧恩" : ""));
    }

    private boolean allowsRelief(SandboxSim sim, int donor, Polity recipient, DiplomaticMemory.Between memory) {
        Stance stance = sim.stance(donor, recipient.id);
        return stance != Stance.WAR && stance != Stance.TENSION && !memory.distrusts(sim.day())
                && (memory.remembersHelpFromOther(sim.day()) || recipient.vassalOf == donor || areAllies(donor, recipient.id));
    }

    private Relief reliefFrom(SandboxSim sim, Polity donor, Polity recipient, City target,
                              DiplomaticMemory.Between memory) {
        if (!allowsRelief(sim, donor.id, recipient, memory)) {
            return null;
        }
        long lastAid = memory.aidSent().day();
        if (lastAid >= 0 && sim.day() - lastAid < DiplomaticMemory.RELIEF_INTERVAL_DAYS) {
            return null;
        }
        City source = capitalOf(sim, donor);
        boolean physical = sim.usesPhysicalFood();
        if (source == null || source.polityId != donor.id
                || physical && sim.relocating(source.id)) {
            return null;
        }
        int reserveDays = 2 * SimRules.START_FOOD_DAYS;
        if (physical && sim.isAtWar(donor.id)) reserveDays += SimRules.EXPAND_MIN_FOOD_DAYS;
        long spare = (long) source.food - (long) reserveDays * source.population;
        long amount = Math.min(Math.min(spare, source.population), CityGrowth.seedReserve(target.population));
        if (amount <= 0 || physical && !grainShipments.canDispatch(sim, source, target)) return null;
        return new Relief(donor, source, (int) amount, memory.remembersHelpFromOther(sim.day()));
    }

    private static boolean betterRelief(Relief option, Relief best) {
        if (option.repayingHelp() != best.repayingHelp()) {
            return option.repayingHelp();
        }
        return option.food() > best.food()
                || option.food() == best.food() && option.donor().id < best.donor().id;
    }

    private void tickRenown(SandboxSim sim) {
        for (Polity polity : sim.polities()) {
            if (polity.renown < SimRules.RENOWN_MAX) {
                polity.renown = Math.min(SimRules.RENOWN_MAX, polity.renown + SimRules.RENOWN_PER_DAY);
            }
        }
    }

    // ---------------------------------------------------------------- 公告

    private void announce(String line) {
        announcements.add(line);
    }

    // ---------------------------------------------------------------- 存档

    /** 清空到出厂状态。{@code SandboxSim.resetToEmpty()} 调。 */
    public void clear() {
        mails.clear();
        history.clear();
        grainShipments.clear();
        nextMailId = 1L;
        tickCount = 0L;
        alliances.clear();
        nextAllianceId = 1;
        warStartDay.clear();
        peaceCooldownUntil.clear();
        lastTributeDay.clear();
        announcements.clear();
        announcedCursor = 0;
        warPrepDays = SimRules.WAR_PREP_DAYS_DEFAULT;
        difficulty = SimRules.DIFFICULTY_SOFT;
    }

    // 存档读写：字段包内公开给 SandboxSim（同包），外面只能走上面的查询 / 动作方法。
    long nextMailId() {
        return nextMailId;
    }

    void setNextMailId(long value) {
        this.nextMailId = Math.max(1L, value);
    }

    int nextAllianceId() {
        return nextAllianceId;
    }

    void setNextAllianceId(int value) {
        this.nextAllianceId = Math.max(1, value);
    }

    Map<Long, WarPreparation> warStartDayView() {
        return warStartDay;
    }

    Map<Long, Long> peaceCooldownView() {
        return peaceCooldownUntil;
    }

    Map<Integer, Long> lastTributeDayView() {
        return lastTributeDay;
    }

    /** 存档回灌：把 {@code SimStateRecord} 里的外交切片塞回来（列表由调用方转好）。 */
    void restore(List<DiplomacyMail> restoredMails, long restoredNextMailId,
                 List<Alliance> restoredAlliances, int restoredNextAllianceId,
                 Map<Long, WarPreparation> restoredWarStartDay, Map<Long, Long> restoredCooldown,
                 Map<Integer, Long> restoredTribute, int restoredWarPrepDays) {
        clear();
        for (DiplomacyMail mail : restoredMails) {
            if (!history.restoreReceipt(mail)) {
                mails.add(mail);
            }
        }
        setNextMailId(restoredNextMailId);
        for (Alliance alliance : restoredAlliances) {
            alliances.put(alliance.id, alliance);
        }
        setNextAllianceId(restoredNextAllianceId);
        warStartDay.putAll(restoredWarStartDay);
        peaceCooldownUntil.putAll(restoredCooldown);
        lastTributeDay.putAll(restoredTribute);
        setWarPrepDays(restoredWarPrepDays);
    }

    /** 信件列表（包内给存档用，避免外部改）。 */
    List<DiplomacyMail> mailList() {
        return history.forSave(mails);
    }

    /** 联盟列表（包内给存档用）。 */
    Collection<Alliance> allianceList() {
        return alliances.values();
    }

public int foundPolity(SandboxSim sim, String name, int colorArgb) { int id = sim.state.nextPolityId++; Polity polity = new Polity(id, name, colorArgb, 0); sim.state.polities.put(id, polity); return id; }
    public void setStance(SandboxSim sim, int polityA, int polityB, Stance stance) {
        if (polityA == polityB) {
            if (stance != Stance.ALLIANCE) {
                throw new IllegalArgumentException("自己跟自己只能是 ALLIANCE，收到 " + stance);
            }
            return;
        }
        if (!sim.state.polities.containsKey(polityA) || !sim.state.polities.containsKey(polityB)) {
            throw new IllegalArgumentException("王国 #" + polityA + " 或 #" + polityB + " 不存在");
        }
        long key = SimRules.stanceKey(polityA, polityB);
        Stance before = sim.state.stances.getOrDefault(key, Stance.PEACE);
        if (stance == Stance.PEACE) {
            sim.state.stances.remove(key);
            sim.state.tensionSince.remove(key);
            sim.state.warDelay.remove(key);
        } else {
            sim.state.stances.put(key, stance);
        }
        if (stance == Stance.WAR && before != Stance.WAR) {
            announceWarStart(sim, polityA, polityB, key);
        } else if (before == Stance.WAR && stance != Stance.WAR) {
            sim.emit(SimEventKind.WAR_ENDED, polityA, polityB, SimEvent.NO_POS, SimEvent.NO_POS,
                    SimEvent.KEY_WAR_ENDED, sim.polityName(polityA), sim.polityName(polityB));
        }
        if (stance == Stance.ALLIANCE) {
            sim.state.diplomacy.formAlliance(polityA, polityB, sim.state.day, sim.polityName(polityA),
                    sim.state.polities.get(polityA).colorArgb);
            sim.emit(SimEventKind.ALLIANCE_FORMED, polityA, polityB, SimEvent.NO_POS, SimEvent.NO_POS,
                    SimEvent.KEY_ALLIANCE_FORMED, sim.polityName(polityA), sim.polityName(polityB));
        }
    }
public void setPlayerPolity(SandboxSim sim, int polityId) { if (polityId != 0 && !sim.state.polities.containsKey(polityId)) { throw new IllegalArgumentException("王国 #" + polityId + " 不存在"); } sim.state.playerPolityId = polityId; }
public int playerPolityId(SandboxSim sim, String playerUuid) { if (playerUuid == null || playerUuid.isBlank()) { return 0; } Integer id = sim.state.playerPolities.get(playerUuid); return id == null ? 0 : id; }
public void bindPlayerPolity(SandboxSim sim, String playerUuid, int polityId) { if (playerUuid == null || playerUuid.isBlank()) { return; } Polity polity = sim.state.polities.get(polityId); if (polity == null) { throw new IllegalArgumentException("王国 #" + polityId + " 不存在"); } sim.state.playerPolities.put(playerUuid, polityId); polity.playerUuid = playerUuid; }
public int formAlliance(SandboxSim sim, int polityA, int polityB) { if (!sim.state.polities.containsKey(polityA) || !sim.state.polities.containsKey(polityB)) { throw new IllegalArgumentException("王国 #" + polityA + " 或 #" + polityB + " 不存在"); } if (polityA == polityB) { throw new IllegalArgumentException("自己跟自己不用结盟：" + polityA); } Alliance alliance = sim.state.diplomacy.formAlliance(polityA, polityB, sim.state.day, sim.polityName(polityA), sim.state.polities.get(polityA) == null ? 0 : sim.state.polities.get(polityA).colorArgb); sim.emit(SimEventKind.ALLIANCE_FORMED, polityA, polityB, SimEvent.NO_POS, SimEvent.NO_POS, SimEvent.KEY_ALLIANCE_FORMED, sim.polityName(polityA), sim.polityName(polityB)); return alliance.id; }
boolean raiseAllianceLevel(SandboxSim sim, int polityId) { if (!sim.state.diplomacy.raiseAllianceLevel(polityId)) { return false; } sim.emit(SimEventKind.ALLIANCE_LEVEL_UP, polityId, 0, SimEvent.NO_POS, SimEvent.NO_POS, SimEvent.KEY_ALLIANCE_LEVEL_UP, sim.polityName(polityId), sim.state.diplomacy.allianceLevel(polityId)); return true; }
public boolean canDeclareWar(SandboxSim sim, int polityA, int polityB) { if (polityA == polityB) { return false; } if (!sim.state.polities.containsKey(polityA) || !sim.state.polities.containsKey(polityB)) { return false; } Stance current = sim.stance(polityA, polityB); if (current == Stance.WAR || current == Stance.ALLIANCE || current == Stance.VASSAL) { return false; } return !sim.state.diplomacy.inTruce(polityA, polityB, sim.state.day); }
    void enterWar(SandboxSim sim, int polityA, int polityB) {
        long key = SimRules.stanceKey(polityA, polityB);
        if (sim.state.stances.getOrDefault(key, Stance.PEACE) == Stance.WAR) return;
        sim.state.stances.put(key, Stance.WAR);
        announceWarStart(sim, polityA, polityB, key);
    }

    private void announceWarStart(SandboxSim sim, int polityA, int polityB, long key) {
        sim.emit(SimEventKind.WAR_DECLARED, polityA, polityB, SimEvent.NO_POS, SimEvent.NO_POS,
                SimEvent.KEY_WAR_DECLARED, sim.polityName(polityA), sim.polityName(polityB));
        sim.beginWarLedger(key);
        sim.army.withdrawColoniesAtWar(polityA, polityB);
    }
void startTruceBetween(SandboxSim sim, int polityA, int polityB) { if (polityA == polityB || polityA <= 0 || polityB <= 0) { return; } long key = SimRules.stanceKey(polityA, polityB); Stance before = sim.state.stances.getOrDefault(key, Stance.PEACE); sim.state.diplomacy.startTruce(polityA, polityB, sim.state.day); sim.state.stances.put(key, Stance.TRUCE); sim.state.tensionSince.remove(key); sim.state.warDelay.remove(key); if (before == Stance.WAR) { sim.emit(SimEventKind.WAR_ENDED, polityA, polityB, SimEvent.NO_POS, SimEvent.NO_POS, SimEvent.KEY_WAR_ENDED, sim.polityName(polityA), sim.polityName(polityB)); } }
void updateTruces(SandboxSim sim) { for (long key : sim.state.diplomacy.takeExpiredTruces(sim.state.day)) { if (sim.state.stances.getOrDefault(key, Stance.PEACE) == Stance.TRUCE) { sim.state.stances.remove(key); } sim.state.warStates.remove(key); } }
void addManpowerDebt(SandboxSim sim, int cityId, int amount) { if (amount <= 0 || !sim.state.cities.containsKey(cityId)) { return; } sim.state.manpowerDebt.merge(cityId, amount, Integer::sum); }
void beginWarLedger(SandboxSim sim, long key) { if (sim.state.stances.getOrDefault(key, Stance.PEACE) != Stance.WAR) { return; } WarState existing = sim.state.warStates.get(key); if (existing == null || !existing.ongoing()) { sim.state.warStates.put(key, new WarState(sim.state.day)); } }
void endWar(SandboxSim sim, long key, WarState state, WarState.Outcome outcome, int winner, int loser) { state.outcome = outcome; state.endDay = sim.state.day; state.winnerPolityId = winner; if (winner > 0 && loser > 0) { sim.settleReparations(state, winner, loser); } sim.startTruceBetween(DiplomacyOffice.lowIdOf(key), DiplomacyOffice.highIdOf(key)); }
void settleReparations(SandboxSim sim, WarState state, int winner, int loser) { Polity winnerPolity = sim.state.polities.get(winner); Polity loserPolity = sim.state.polities.get(loser); if (winnerPolity == null || loserPolity == null || winnerPolity.cityIds.isEmpty()) { return; } int totalFood = 0; int totalDebt = 0; for (int cityId : new ArrayList<>(loserPolity.cityIds)) { City city = sim.state.cities.get(cityId); if (city == null) { continue; } int paid = Math.max(0, city.food) * SimRules.WAR_REPARATION_FOOD_PERCENT / 100; city.food -= paid; totalFood += paid; int debt = Math.max(0, city.troops) * SimRules.WAR_REPARATION_TROOP_PERCENT / 100; sim.addManpowerDebt(cityId, debt); totalDebt += debt; city.happiness = SimRules.clampHappiness( city.happiness - SimRules.WAR_REPARATION_HAPPINESS_LOSS); } if (totalFood > 0) { int seatId = winnerPolity.capitalCityId != 0 ? winnerPolity.capitalCityId : winnerPolity.cityIds.iterator().next(); City seat = sim.state.cities.get(seatId); if (seat != null) { seat.food += totalFood; } } for (int cityId : winnerPolity.cityIds) { City city = sim.state.cities.get(cityId); if (city != null) { city.happiness = SimRules.clampHappiness( city.happiness + SimRules.WAR_VICTORY_HAPPINESS_GAIN); } } state.reparationsFood = totalFood; state.reparationsTroops = totalDebt; }
void expireWars(SandboxSim sim) { if (sim.state.warStates.isEmpty()) { return; } List<Long> stale = null; for (Map.Entry<Long, WarState> entry : sim.state.warStates.entrySet()) { WarState state = entry.getValue(); if (!state.ongoing()) { continue; } if (sim.state.stances.getOrDefault(entry.getKey(), Stance.PEACE) != Stance.WAR) { continue; } if (sim.state.day - state.startDay >= SimRules.WAR_MAX_DAYS) { if (stale == null) { stale = new ArrayList<>(); } stale.add(entry.getKey()); } } if (stale == null) { return; } for (long key : stale) { WarState state = sim.state.warStates.get(key); if (state != null) { sim.endWar(key, state, WarState.Outcome.STALEMATE, 0, 0); } } }
    void flushEliminations(SandboxSim sim) {
        if (sim.state.pendingEliminations.isEmpty()) return;
        var doomed = new LinkedHashMap<>(sim.state.pendingEliminations);
        sim.state.pendingEliminations.clear();
        for (var entry : doomed.entrySet()) {
            int id = entry.getKey();
            int[] cause = entry.getValue();
            int killerId = cause[0];
            int x = cause[1];
            int z = cause[2];
            Polity polity = sim.state.polities.get(id);
            if (polity == null || !polity.cityIds.isEmpty()) continue;
            List<String> losses = sim.army.removePolityArmies(id);
            for (long key : new ArrayList<>(sim.state.stances.keySet())) {
                int low = DiplomacyOffice.lowIdOf(key);
                int high = DiplomacyOffice.highIdOf(key);
                if (low != id && high != id) continue;
                int other = low == id ? high : low;
                if (sim.state.stances.get(key) == Stance.WAR) {
                    sim.emit(SimEventKind.WAR_ENDED, other, id, SimEvent.NO_POS, SimEvent.NO_POS,
                            SimEvent.KEY_WAR_ENDED, sim.polityName(other), polity.name);
                }
                sim.state.stances.remove(key);
                sim.state.tensionSince.remove(key);
                sim.state.warDelay.remove(key);
                sim.state.warStates.remove(key);
            }
            sim.state.diplomacy.clearTrucesFor(id);
            sim.state.diplomacy.removePolity(id);
            sim.state.playerPolities.values().removeIf(bound -> bound == id);
            if (sim.state.playerPolityId == id) {
                sim.state.playerPolityId = 0;
            }
            sim.state.lastAttackDay.remove(id);
            sim.state.polities.remove(id);
            String killer = killerId > 0 ? sim.polityName(killerId) : "不明军队";
            if (losses.isEmpty()) {
                sim.emit(SimEventKind.POLITY_DESTROYED, id, killerId, x, z,
                        SimEvent.KEY_POLITY_DESTROYED, polity.name, killer);
            } else {
                sim.emitChronicleEvent(SimEventKind.POLITY_DESTROYED, id, killerId, x, z,
                        SimEvent.KEY_POLITY_DESTROYED, polity.name + "：" + String.join("；", losses), polity.name, killer);
            }
        }
    }
}
