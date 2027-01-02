package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.CityGrowth;
import com.yumo233.worldbox.sim.internal.CreatureLedger;
import com.yumo233.worldbox.sim.internal.DiplomacyOffice;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.WarState;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

/**
 * 对模拟核心下指令，并读取只有活的模拟核心才有的运行时状态。契约 §「SimControl」定稿。
 *
 * <p>所有方法都必须在服务端主线程调用（指令、{@code ServerTickEvent.Post}）。
 * 参数不合法时抛 {@link IllegalArgumentException}，调用方（指令层）负责翻成人话。</p>
 *
 * <p>本接口 {@code extends SimView}：拿到 {@code SimControl} 就同时能读天/城/军/王国/事件。
 * 这里额外补的读方法（居民名册、地形产量、殖民落点、外交院与生物账本门面等）都是
 * <b>活体模拟核心专有</b>的状态，快照对象（{@code SimSnapshot}）不背、也不该背——
 * 客户端要这些数据时走的是活的模拟核心（{@code SimSyncService}），不是快照。</p>
 */
public interface SimControl extends SimView {
    int TRIAL_HOUR_TICKS = 20;
    int TRIAL_DAY_TICKS = 24 * TRIAL_HOUR_TICKS;
    default int trialTime() { return -1; }
    default boolean usesPhysicalFood() { return false; }
    /** 非竞技托管局允许王国在玩家没有禁令时自行决策。 */
    default boolean autonomousRealm() { return false; }
    /** 已完成的收割或狩猎。入库一次，日结仅统计。 */
    default boolean deliverFood(int cityId, int amount, boolean hunt) { return false; }

    /** 本局的民生工单，由服务端主线程读写。 */
    CivicBook civic();
    TrialLifeState life();
    default boolean relocating(int cityId) {
        return usesPhysicalFood() && life().refuge(cityId) != null;
    }
    boolean foreignProtected(int polityId, int x, int z);
    boolean entersForeignProtection(int owner, int fromX, int fromZ, int x, int z);

    /** cityId 大于零时，(-1, -1) 由母城选址，(size(), 0) 只选母城以东，盘内坐标是固定落点。 */
    Mission createMission(int polityId, Mission.Type type, int cityId, int x, int z, int threshold);

    /** 幂等地跟踪一支已由本国发出的开拓队。 */
    Mission trackExpansion(int polityId, ColonyOrderResult expedition);
    Mission dispatchMission(int polityId, int id);
    Mission pauseMission(int polityId, int id);
    Mission resumeMission(int polityId, int id);
    Mission cancelMission(int polityId, int id);
    Mission adjustMission(int polityId, int id, int threshold);

    NearbyActors nearby();

    /**
     * 建一个王国。
     *
     * @param name     王国名
     * @param colorArgb 主色（打包好的颜色值）
     * @return 新王国 id
     */
    int foundPolity(String name, int colorArgb);

    /**
     * 在 (x,z) 建一座城，归属 {@code polityId}。位置必须是合法陆地（不在水里、棋盘内）。
     *
     * @param population 初始人口，至少 1
     * @param name       城名
     * @return 新城 id
     * @throws IllegalArgumentException 位置非法（水 / 出界 / 离别的城太近 / 王国不存在）
     */
    int foundCity(int polityId, int x, int z, int population, String name);

    /** 让这座城下次满足条件时分出一座新城（v0 主要走自动分城，这个是给玩家指令用的开关）。 */
    void orderExpand(int cityId);

    /** 由本国合格母城派开拓队前往指定点或附近。调用方传入已确认归属的王国号。 */
    ColonyOrderResult orderColony(int selfPolityId, int x, int z);

    WoodlandSite nearestWoodland(int polityId);

    ColonySurvey surveyColonyCandidates(int polityId, int cityId, ColonySurvey.Preference preference);

    ColonySurvey surveyColonySite(int polityId, int x, int z);

    ColonySurvey surveyColonyArea(int polityId, int cityId, int x1, int z1, int x2, int z2);

    ColonyOrderResult orderExactColony(int polityId, int cityId, int x, int z);

    /** 由指定母城按正常资源与陆路门槛派开拓队。调用方负责验证操作权限。 */
    ColonyOrderResult orderCityExpansion(int cityId);

    /** 本国玩家主动派出开拓队，按需寻找可耕作的城址。 */
    ColonyOrderResult orderPlayerExpansion(int polityId, int cityId, boolean farmland);

    /**
     * 改这座城的城策（征兵 / 扩张 / 守城）。只换一个枚举，系数全在 {@link SimRules}；
     * 驻军会立刻按新系数重算一次，其余状态不动。
     *
     * @throws IllegalArgumentException 城不存在
     */
    void setCityPolicy(int cityId, CityPolicy policy);

    /** 调整日结的余粮投入方向。 */
    void setDevelopmentFocus(int cityId, DevelopmentFocus focus);

    /** 这座城的驻军全体变成一支军队，向目标城行军，到了就打。 */
    void orderAttack(int cityId, int targetCityId);

    /**
     * 用本国可调兵力攻打目标国。{@code targetCityId == 0} 时自动选城。
     * 调用方传入已确认归属的王国号。拒绝原因由结果返回。
     */
    default AttackOrderResult orderPolityAttack(int selfPolityId, int targetPolityId, int targetCityId) {
        return orderPolityAttack(selfPolityId, targetPolityId, targetCityId, 0);
    }

    /** {@code sourceCityId == 0} 时自动选出兵城，指定出兵城的军令须在正式开战后提交。 */
    AttackOrderResult orderPolityAttack(int selfPolityId, int targetPolityId, int targetCityId, int sourceCityId);

    /** 只读预演正式交战双方的出兵军令。{@code targetCityId == 0} 时自动选城，成功结果中的军队编号为 0。 */
    default AttackOrderResult previewPolityAttack(int selfPolityId, int targetPolityId, int targetCityId) {
        return previewPolityAttack(selfPolityId, targetPolityId, targetCityId, 0);
    }

    /** 只读预演出兵。{@code sourceCityId == 0} 时自动选出兵城，否则只核算指定城。 */
    AttackOrderResult previewPolityAttack(int selfPolityId, int targetPolityId, int targetCityId, int sourceCityId);

    default AttackOrderResult orderDetachment(int self, int city, int target, int troops) {
        return AttackOrderResult.refused("当前对局不能指定出兵人数。");
    }

    /**
     * 从城里抽兵单独成军（不带目标，原地待命）。v0 调试用，M3 的「派兵」也走它。
     *
     * @return 新军队 id
     */
    int spawnArmy(int cityId, int strength);

    FieldOrder.Report dispatchField(int polityId, int cityId, FieldOrder.Mode mode, int x, int z, int troops);

    FieldOrder.Report recallField(int polityId, int armyId);

    String fieldReport(int polityId, int armyId);

    /**
     * 设速度档位，只接受 0 / 1 / 2 / 4 / 8（0 = 暂停）。
     *
     * @throws IllegalArgumentException 其它值
     */
    void setSpeed(int speed);

    /** 速度档位折算成「多少毫秒过一天」；非法档返回 -1。实现原样在 {@link SandboxSim#speedPeriodMillis(int)}。 */
    static long speedPeriodMillis(int speed) {
        return SandboxSim.speedPeriodMillis(speed);
    }

    /** 1× 速度下走一天要多少 tick（{@link SandboxSim#TICKS_PER_DAY_AT_1X} 的公开副本）。 */
    int TICKS_PER_DAY_AT_1X = SandboxSim.TICKS_PER_DAY_AT_1X;

    /**
     * 改新城之间的最小间距（格）。契约默认 100，允许范围 20~500。
     *
     * @throws IllegalArgumentException 超出范围
     */
    void setSettleMinDistance(int blocks);

    /**
     * 改军队每天走几格（规则卡热项；读回来走 {@link SimView#marchSpeed()}）。
     *
     * @throws IllegalArgumentException 超出 {@link SimRules} 允许范围
     */
    void setMarchSpeed(int blocksPerDay);

    /** 允许 / 禁止野生 AI 王国主动向玩家宣战（规则卡热项）。 */
    void setAiCanDeclareWarOnPlayer(boolean allowed);

    /** 取走积累的城市生长事件，取完即清。连调两次第二次必空。 */
    List<CityGrowth> drainGrowth();

    /** 取走积累的战斗结果，取完即清。连调两次第二次必空。 */
    List<Battle> drainBattles();

    // ---------------------------------------------------------------- M6 加的三个口子
    // 契约 §四.1 明确只允许加这三个方法，不改 sim 既有的数学。

    /**
     * 把一份存档快照整体灌回模拟核心：清掉当前所有王国/城/军队/关系，再按快照原样建回来。
     * 灌完后 {@code nextCityId} / {@code nextArmyId} / {@code nextPolityId} 用快照里的值，
     * 这样恢复后再 {@link #foundCity} 得到的新 id 不会撞车。
     *
     * <p>{@code state} 里的 {@code dataVersion} 必须是模拟核心认得的版本（模拟核心只认
     * {@link SimStateRecord#DATA_VERSION}），不认就整份丢弃（调用方负责）。
     * 必须在服务端主线程调用。{@code null} 当空局处理。
     */
    void restoreState(SimStateRecord state);

    /**
     * 把当前模拟核心清成「空局」：一个王国都没有、一座城都没有，day 归零，速度归零，
     * 但地形和种子保留（地形是高度图算出来的，重算必然一样，不必丢）。
     * 供 {@code /worldbox setup start} 清掉自动开局，和存档读档失败后的兜底。
     */
    void resetToEmpty();

    /**
     * 撤回一个王国（Item 325，选点阶段用）：把它名下的城、居民名册、军队、外交关系、
     * 玩家绑定一起清掉，<b>不记灭国事件、不回退 id 计数器</b>。
     * 和 {@link #resetToEmpty()} 不同，只动这一个王国，别的玩家不受影响。
     *
     * @return 是否真的删掉了一个存在的王国
     */
    boolean removePolity(int polityId);

    /**
     * 把当前模拟核心导出成一份可落盘的快照。
     * 导出的对象是<b>当前值</b>（不是构造时的参数）：day/speed/人口/城墙都会跟着跑到现在。
     * 必须在服务端主线程调用。
     */
    SimStateRecord currentState();

    // ================================================================
    // 公开面收口（阶段 3）：把 GameTest / 指令层原先直接打 {@link SandboxSim} 的方法
    // 提到接口上。这些方法在 {@link SandboxSim} 里早就有、行为不变，这里只是让它们
    // 能通过公开面走到。分两类：活体运行时读数、写/事件口子（含老测试后门）。
    // ================================================================

    // ---------------------------------------------------------------- 活体运行时读数

    /** (x,z) 处每回合的地形食物产量。地形在，随时可算。 */
    double foodYieldAt(int x, int z);

    /** 查询城市和候选地块共享的灌溉、林地、岩矿条件。 */
    SiteResources siteResourcesAt(int x, int z);

    /** 新城之间的最小间距（格）。 */
    int settleMinDistance();

    /** 世界种子（重建地形 / 复现随机序列用）。 */
    long seed();

    /** 玩家所属王国 id；玩家还没建国返回 0。 */
    int playerPolityId();

    /** 指定玩家 UUID 所属王国 id；没有返回 0。 */
    int playerPolityId(String playerUuid);

    /** 离 (x,z) 最近、且在 {@code radius} 内的城，没有返回 {@code null}。 */
    City nearestCity(double x, double z, double radius);

    /** 距离下一次「跳天后自动结算」还剩几天；不在跳天中返回 0。 */
    int pendingJumpDays();

    /** 取走至多 maxDays 天的排队进度。正式对局结束时清掉全部余量。 */
    int takeJumpDays(int maxDays);

    /** 全局累计战斗场数（诊断读数）。 */
    int battleTotal();

    /** 当前规则下最多能有多少座城（人口/间距推导）。 */
    int maxCities();

    /** (x,z) 是否可合法落城（陆地、棋盘内、不与已有城过近）。 */
    boolean isSettleable(int x, int z);

    /** 已发出过的最大居民 id；一个都没有返回 0。 */
    int maxResidentId();

    /** 全场活着的居民总数。 */
    int residentCount();

    /** 玩家给某王国指定的殖民落点；没指定返回 {@code null}。 */
    SandboxSim.ColonyTarget colonyTarget();

    /** 只读取指定王国的旧式分城落点。 */
    SandboxSim.ColonyTarget colonyTarget(int polityId);

    /** 上一次分城用的是哪种落点（诊断读数）。 */
    SandboxSim.ColonyChoice lastExpansionChoice();

    /** 上一次分城被拒的原因；没被拒返回空串。 */
    String lastColonyReject();

    /** 上一次分城被拒发生在第几天。 */
    long lastColonyRejectDay();

    /** 让 {@code cityId} 里的一名居民挨 {@code damage} 点伤害，返回受伤的居民（名册空了返回 null）。 */
    Resident biteResident(int cityId, float damage);

    /** 从 {@code cityId} 抽一名士兵（驻军）杀死，返回被杀者（没兵返回 null）。 */
    Resident killSoldier(int cityId);

    /** 按 id 找居民，没有返回 {@code null}。 */
    Resident resident(int residentId);

    /** 从名册里摘掉一名居民（死亡 / 灾害用），返回被摘掉的那位；没有这个人返回 {@code null}。 */
    Resident removeResident(int residentId);

    /** 某城当前活着的居民，按出生顺序，返回只读副本。 */
    List<Resident> residentsOf(int cityId);

    /** 给 {@code cityId} 刷 {@code count} 个新居民，返回实际加了几个人（调试指令用）。 */
    int spawnResidents(int cityId, int count);

    /** 离 (x,z) 最近、在 {@code radius} 内的活居民连同坐标，没有返回 {@code null}。 */
    SandboxSim.ResidentSpot nearestResident(double x, double z, double radius);

    /** 围绕若干中心点挑出限量的活跃居民（连带坐标），按距离由近到远。 */
    List<SandboxSim.ResidentSpot> activeResidentSpots(Collection<SandboxSim.Spot> centers, double radius, int limit);

    /** 全盘居民抽样：每座城最多 {@code perCity} 个，总数不超过 {@code limit}。 */
    List<SandboxSim.ResidentSpot> boardResidentSpots(int perCity, int limit);

    /** 活跃居民判定半径（格）：网络快照只发玩家周围这一圈的居民。 */
    double ACTIVE_RADIUS = SandboxSim.ACTIVE_RADIUS;

    /** 棋盘坐标点（门面投影入参，不泄漏内部 {@code Spot}）。 */
    record Point(double x, double z) {
    }

    /** 居民抽样的只读投影，包含远景所需的职业、个体外观和行动。 */
    record ResidentPin(int residentId, int cityId, ResidentDuty duty, double x, double z, ResidentJob job,
                       ResidentAppearance appearance, ResidentActivity activity) {
        public ResidentPin(int residentId, int cityId, ResidentDuty duty, double x, double z, ResidentJob job,
                           ResidentAppearance appearance) {
            this(residentId, cityId, duty, x, z, job, appearance, ResidentActivity.UNKNOWN);
        }

        public ResidentPin(int residentId, int cityId, ResidentDuty duty, double x, double z, ResidentJob job) {
            this(residentId, cityId, duty, x, z, job, ResidentAppearance.founder(residentId));
        }
    }

    /**
     * 活跃居民的位置投影：围绕 {@code centers}、半径 {@code radius} 格内，按距离由近到远，最多 {@code limit} 个。
     * 内部走 {@link #activeResidentSpots}，只把快照需要的字段包成只读记录。
     */
    default List<ResidentPin> activeResidentPins(Collection<Point> centers, double radius, int limit) {
        if (centers == null || centers.isEmpty()) {
            return List.of();
        }
        List<SandboxSim.Spot> raw = new ArrayList<>(centers.size());
        for (Point p : centers) {
            raw.add(new SandboxSim.Spot(p.x(), p.z()));
        }
        return residentPins(activeResidentSpots(raw, radius, limit));
    }

    /**
     * 同 {@link #activeResidentPins}，但圆心集合兼容旧内部点（{@link SandboxSim.Spot}）与门面点。
     * 供尚未迁完的测试调用点过渡，实体层一律走 {@link #activeResidentPins}。
     */
    default List<ResidentPin> activeResidentPinsAny(Collection<?> centers, double radius, int limit) {
        if (centers == null || centers.isEmpty()) {
            return List.of();
        }
        List<Point> pts = new ArrayList<>(centers.size());
        for (Object center : centers) {
            if (center instanceof Point p) {
                pts.add(p);
            } else if (center instanceof SandboxSim.Spot spot) {
                pts.add(new Point(spot.x(), spot.z()));
            }
        }
        return activeResidentPins(pts, radius, limit);
    }

    /** 全盘居民抽样的位置投影。内部走 {@link #boardResidentSpots}。 */
    default List<ResidentPin> boardResidentPins(int perCity, int limit) {
        return residentPins(boardResidentSpots(perCity, limit));
    }

    private List<ResidentPin> residentPins(List<SandboxSim.ResidentSpot> spots) {
        if (spots == null || spots.isEmpty()) {
            return List.of();
        }
        List<ResidentPin> out = new ArrayList<>(spots.size());
        for (SandboxSim.ResidentSpot spot : spots) {
            Resident resident = spot.resident();
            out.add(new ResidentPin(resident.id, resident.cityId, resident.duty, spot.x(), spot.z(), resident.job,
                    resident.appearance, nearby().residentActivity(city(resident.cityId), resident)));
        }
        return List.copyOf(out);
    }

    /** 两王国此刻能否宣战（不在停战、不是同盟、关系不为同盟）。 */
    boolean canDeclareWar(int polityA, int polityB);

   /** 两王国是否在停战期。 */
   boolean isInTruce(int polityA, int polityB);

    /**
     * 某场战争的进程账（Item 310）：仗数、累计战损、结局、赔款。
     *
     * <p>没打过 / 停战到期之后返回 {@code null}。有默认实现（返回 {@code null}），
     * 免得别的实现类为了一个只读查询被迫补方法。</p>
     */
    default WarState warState(int polityA, int polityB) {
        return null;
    }

    /** 某座城还没补回的兵力欠账（Item 310）；0 表示满编。默认实现返回 0。 */
    default int manpowerDebtOf(int cityId) {
        return 0;
    }

    /** 外交院门面（邮件/同盟/附庸台账）。活的模拟核心专有。 */
    DiplomacyOffice diplomacy();

    /** 外交信件的回执：成没成 + 给玩家看的一句人话。 */
    record MailResult(boolean ok, String message) {
    }

    /**
     * 发一封外交信（威胁 / 谈判 / 求和 / 宣战 / 背叛）。行为与
     * {@link DiplomacyOffice#send} 一致：通牒类立刻生效，其余落进对方信箱等答复。
     */
    default MailResult sendMail(int fromPolityId, int toPolityId, MailType type, String note) {
        DiplomacyOffice.Result result = diplomacy().send(this, fromPolityId, toPolityId, type, note);
        return new MailResult(result.ok(), result.message());
    }

    /** 答复一封信（接受 / 拒绝 / 反提）。行为与 {@link DiplomacyOffice#respond} 一致。 */
    default MailResult respondMail(long mailId, int responderPolityId, MailStatus decision, MailType counterType) {
        return respondMail(mailId, responderPolityId, decision, counterType, "");
    }

    /** 同上，{@code note} 是这条答复的附言（反提时随新信带给对方）。行为与 {@link DiplomacyOffice#respond} 一致。 */
    default MailResult respondMail(long mailId, int responderPolityId, MailStatus decision, MailType counterType,
                                   String note) {
        DiplomacyOffice.Result result =
                diplomacy().respond(this, mailId, responderPolityId, decision, counterType, note);
        return new MailResult(result.ok(), result.message());
    }

    /** 全部外交信件（插入序 = id 升序），只读副本。行为与 {@link DiplomacyOffice#mails()} 一致。 */
    default List<DiplomacyMail> mails() {
        return diplomacy().mails();
    }

    /** 寄给 {@code polityId} 的信（新的在前）。行为与 {@link DiplomacyOffice#inbox(int)} 一致。 */
    default List<DiplomacyMail> inbox(int polityId) {
        return diplomacy().inbox(polityId);
    }

    /** {@code polityId} 寄出的信（新的在前）。行为与 {@link DiplomacyOffice#outbox(int)} 一致。 */
    default List<DiplomacyMail> outbox(int polityId) {
        return diplomacy().outbox(polityId);
    }

    /** {@code polityId} 所在的联盟，没有返回 {@code null}。行为与 {@link DiplomacyOffice#allianceOf(int)} 一致。 */
    default Alliance allianceOf(int polityId) {
        return diplomacy().allianceOf(polityId);
    }

    /**
     * 全服联盟台账（{@link Alliance} 本体，含等级与成员表）。行为与 {@link DiplomacyOffice#alliances()} 一致。
     *
     * <p>与 {@link SimView#alliances()} 的区别：那张是快照用的取色名册（{@link SimView.AllianceColor}），
     * 这张是活体模拟核心里的整份联盟实体。</p>
     */
    default Collection<Alliance> diplomacyAlliances() {
        return diplomacy().alliances();
    }

    /** {@code overlordPolityId} 的附庸（按 id 升序）。行为与 {@link DiplomacyOffice#vassalsOf} 一致。 */
    default List<Polity> vassalsOf(int overlordPolityId) {
        return diplomacy().vassalsOf(this, overlordPolityId);
    }

    /** 距下一次上缴还有几天；不是附庸返回 -1。行为与 {@link DiplomacyOffice#daysUntilTribute} 一致。 */
    default long daysUntilTribute(int vassalPolityId) {
        return diplomacy().daysUntilTribute((SandboxSim) this, vassalPolityId);
    }

    /** 这个王国名下各城累计被上缴扣掉的兵。行为与 {@link DiplomacyOffice#tributeDeltaOf} 一致。 */
    default int tributeDeltaOf(int polityId) {
        return diplomacy().tributeDeltaOf(this, polityId);
    }

    /** 给自己的联盟改名。行为与 {@link DiplomacyOffice#renameAlliance(int, String)} 一致。 */
    default MailResult renameAlliance(int polityId, String rawName) {
        DiplomacyOffice.Result result = diplomacy().renameAlliance(polityId, rawName);
        return new MailResult(result.ok(), result.message());
    }

    /** {@code polityId} 的宗主；不是附庸（或宗主已经没了）返回 {@code null}。行为与 {@link DiplomacyOffice#overlordOf} 一致。 */
    default Polity overlordOf(int polityId) {
        return diplomacy().overlordOf((SandboxSim) this, polityId);
    }

    /** 两王国停战结束日（含当天），没停战返回 -1。行为与 {@link DiplomacyOffice#truceUntilDay} 一致。 */
    default long truceUntilDay(int polityA, int polityB) {
        return diplomacy().truceUntilDay(polityA, polityB);
    }

    /** 生物账本门面（野兽 / 突袭）。活的模拟核心专有。 */
    CreatureLedger creatures();

    /** 野兽台账当前的野兽数。行为与 {@link CreatureLedger#count()} 一致。 */
    default int creatureCount() {
        return creatures().count();
    }

    /** 野兽台账的容量上限。行为与 {@link CreatureLedger#rosterCap()} 一致。 */
    default int creatureRosterCap() {
        return creatures().rosterCap();
    }

    /** 下一头野兽会用的编号。行为与 {@link CreatureLedger#nextId()} 一致。 */
    default int creatureNextId() {
        return creatures().nextId();
    }

    /** 正在打的袭城，没有返回 {@code null}。行为与 {@link CreatureLedger#activeRaid()} 一致。 */
    default CreatureRaid activeCreatureRaid() {
        return creatures().activeRaid();
    }

    /** 全部袭城记录（含已结束的）。行为与 {@link CreatureLedger#raids()} 一致。 */
    default List<CreatureRaid> creatureRaids() {
        return creatures().raids();
    }

    /** 按 id 找一头野兽，没有返回 {@code null}。行为与 {@link CreatureLedger#byId(int)} 一致。 */
    default Creature creatureById(int id) {
        return creatures().byId(id);
    }

    /** 就地放一头野兽（记今天为 {@link #day()}）。行为与 {@link CreatureLedger#add(CreatureSpecies, double, double, long)} 一致。 */
    default Creature addCreature(CreatureSpecies species, double x, double z) {
        return creatures().add(species, x, z, day());
    }

    /** 从台账里摘掉一头野兽。行为与 {@link CreatureLedger#remove(int, String)} 一致。 */
    default boolean removeCreature(int id, String reason) {
        return creatures().remove(id, reason);
    }

    /** 对某城发起一次袭城。行为与 {@link CreatureLedger#startRaid} 一致。 */
    default CreatureRaid startCreatureRaid(int cityId, int size) {
        return creatures().startRaid(this, cityId, size);
    }

    /** 动物状态和位置的只读投影。 */
    record CreaturePin(int id, CreatureSpecies species, CreatureState state, float health, double x, double z) {
    }

    /**
     * 按物种筛出的野兽位置投影：以 ({@code centerX},{@code centerZ}) 为圆心、半径 {@code radius}、最多 {@code limit} 个。
     * 筛选发生在名额截断之前；内部走 {@link CreatureLedger#activeSpots}，只把快照需要的字段包成只读记录。
     */
    default List<CreaturePin> creaturePins(Predicate<CreatureSpecies> speciesFilter,
                                            double centerX, double centerZ, double radius, int limit) {
        List<CreatureLedger.CreatureSpot> spots = creatures().activeSpots(
                List.of(new SandboxSim.Spot(centerX, centerZ)), radius, limit,
                creature -> speciesFilter.test(creature.species));
        if (spots.isEmpty()) {
            return List.of();
        }
        List<CreaturePin> out = new ArrayList<>(spots.size());
        for (CreatureLedger.CreatureSpot spot : spots) {
            Creature creature = spot.creature();
            out.add(new CreaturePin(creature.id, creature.species, creature.state, creature.health, spot.x(), spot.z()));
        }
        return List.copyOf(out);
    }

    /** 野兽位置的只读投影：活体对象 + 坐标（实体层真身对账需要完整活体字段）。 */
    record CreatureSpotView(Creature creature, double x, double z) {
    }

    /**
     * 围绕若干中心点挑出限量活跃野兽，带完整活体与坐标。内部走 {@link CreatureLedger#activeSpots}。
     */
    default List<CreatureSpotView> activeCreatureSpots(Collection<Point> centers, double radius, int limit) {
        if (centers == null || centers.isEmpty()) {
            return List.of();
        }
        List<SandboxSim.Spot> raw = new ArrayList<>(centers.size());
        for (Point p : centers) {
            raw.add(new SandboxSim.Spot(p.x(), p.z()));
        }
        List<CreatureLedger.CreatureSpot> spots = creatures().activeSpots(raw, radius, limit);
        if (spots.isEmpty()) {
            return List.of();
        }
        List<CreatureSpotView> out = new ArrayList<>(spots.size());
        for (CreatureLedger.CreatureSpot spot : spots) {
            out.add(new CreatureSpotView(spot.creature(), spot.x(), spot.z()));
        }
        return List.copyOf(out);
    }

    /** 物种计数的只读视图（{@link CreatureLedger} 实现它；实体层读数不再直接依赖内部账本）。 */
    interface SpeciesCount {
        int countOf(String speciesKey);
    }

    // ---------------------------------------------------------------- 居民行为门面
    // 实体层 ResidentBehaviourGoal 原先直接依赖 sim.behaviour.* 内部类型；
    // 这里收成 sim 根包契约下的嵌套投影 + 默认委托，行为实现算法保持原样。

    /** 居民行为种类（{@link com.yumo233.worldbox.sim.internal.behaviour.ResidentBehaviour} 的门面投影）。 */
    enum Behaviour {
        WANDER, GO_HOME, SEEK_WORK, EAT, FLEE;

        static Behaviour of(com.yumo233.worldbox.sim.internal.behaviour.ResidentBehaviour behaviour) {
            return behaviour == null ? null : Behaviour.valueOf(behaviour.name());
        }

        com.yumo233.worldbox.sim.internal.behaviour.ResidentBehaviour internal() {
            return com.yumo233.worldbox.sim.internal.behaviour.ResidentBehaviour.valueOf(this.name());
        }
    }

    /** 一次决策的状态快照（{@code ResidentBehaviourState} 的门面投影）。 */
    record BehaviourState(boolean hasHome, boolean homeFar, boolean hasJob, boolean jobAvailable,
                          boolean hungry, boolean threatNear, boolean inCombat,
                          boolean hasUncancellableTask, boolean sleeping, boolean shocked) {

        com.yumo233.worldbox.sim.internal.behaviour.ResidentBehaviourState internal() {
            return new com.yumo233.worldbox.sim.internal.behaviour.ResidentBehaviourState(hasHome, homeFar, hasJob,
                    jobAvailable, hungry, threatNear, inCombat, hasUncancellableTask, sleeping, shocked);
        }
    }

    /** 一条行为计划（{@code BehaviourPlan} 的门面投影；路径点用根包 {@link Point}）。 */
    record BehaviourPlan(Behaviour behaviour, double x, double z, List<Point> path, Float facingYaw) {

        public BehaviourPlan {
            path = List.copyOf(path);
        }

        /** 无解计划：调用方据此放弃本拍。 */
        public static BehaviourPlan unroutable(Behaviour behaviour, double x, double z) {
            return new BehaviourPlan(behaviour, x, z, List.of(), null);
        }

        /** 有没有算出一条可走的路径。 */
        public boolean routable() {
            return !this.path.isEmpty();
        }
    }

    /** 行为确定性随机源（{@code BehaviourRandom} 的门面投影）。 */
    final class BehaviourRandom {
        private final com.yumo233.worldbox.sim.internal.behaviour.BehaviourRandom delegate;

        public BehaviourRandom(long worldSeed, int residentId, int decisionSeq) {
            this.delegate = new com.yumo233.worldbox.sim.internal.behaviour.BehaviourRandom(worldSeed, residentId, decisionSeq);
        }

        public BehaviourRandom(long rawSeed) {
            this.delegate = new com.yumo233.worldbox.sim.internal.behaviour.BehaviourRandom(rawSeed);
        }

        public double nextDouble() {
            return delegate.nextDouble();
        }

        public int nextInt(int bound) {
            return delegate.nextInt(bound);
        }

        com.yumo233.worldbox.sim.internal.behaviour.BehaviourRandom internal() {
            return delegate;
        }
    }

    /** 居民行为的冷却 / 寻路网格 / IDLE 状态容器（实体侧目标执行器共用一份）。 */
    final class ResidentBrain {
        private final com.yumo233.worldbox.sim.internal.behaviour.BehaviourCooldowns cooldowns =
                new com.yumo233.worldbox.sim.internal.behaviour.BehaviourCooldowns();
        /** 寻路网格：棋盘 [0, size) 之外是世界域的海洋（水体）→ 不可通行（{@code SimPathGrid.boardDomain}）。 */
        private final com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid pathGrid;
        private final int boardSize;
        private final com.yumo233.worldbox.sim.internal.behaviour.IdleMotion idle;

        public ResidentBrain(int moveIntervalMin, int moveIntervalMax, int moveMaxDistance,
                             int turnIntervalMin, int turnIntervalMax, int boardSize) {
            this.boardSize = boardSize;
            this.pathGrid = com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid.boardDomain(boardSize);
            this.idle = com.yumo233.worldbox.sim.internal.behaviour.IdleMotion.fromConfig(
                    moveIntervalMin, moveIntervalMax, moveMaxDistance, turnIntervalMin, turnIntervalMax);
        }

        public Behaviour select(BehaviourState state, long nowTick, BehaviourRandom random) {
            return Behaviour.of(com.yumo233.worldbox.sim.internal.behaviour.ResidentBehaviourSelector.select(
                    state.internal(), cooldowns, nowTick, random.internal()));
        }

        public void markUsed(Behaviour behaviour, long nowTick) {
            cooldowns.markUsed(behaviour.internal(), nowTick);
        }

        public void configureIdle(long nowTick, int moveIntervalMin, int moveIntervalMax, int moveMaxDistance,
                                  int turnIntervalMin, int turnIntervalMax) {
            idle.configure(nowTick, moveIntervalMin, moveIntervalMax, moveMaxDistance, turnIntervalMin, turnIntervalMax);
        }

        public boolean shouldTurn(long nowTick, BehaviourRandom random) {
            return idle.shouldTurn(nowTick, random.internal());
        }

        public boolean shouldStep(long nowTick, BehaviourRandom random) {
            return idle.shouldStep(nowTick, random.internal());
        }

        public double pendingDx() {
            return idle.pendingDx();
        }

        public double pendingDz() {
            return idle.pendingDz();
        }

        public void consumeMove() {
            idle.consumeMove();
        }

        public List<Point> findPath(double fromX, double fromZ, double toX, double toZ) {
            // Item 435：有服务端世界探针时绕开岩浆/火/深水/悬崖；没世界时保持旧的棋盘域行为。
            com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid grid = pathGrid;
            if (com.yumo233.worldbox.sim.SimWorldProbes.hasActive()) {
                grid = com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid.boardDomain(
                        boardSize, com.yumo233.worldbox.sim.SimWorldProbes.active());
            }
            List<com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid.Point> raw =
                    grid.find(fromX, fromZ, toX, toZ);
            if (raw.isEmpty()) {
                return List.of();
            }
            List<Point> out = new ArrayList<>(raw.size());
            for (com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid.Point p : raw) {
                out.add(new Point(p.x(), p.z()));
            }
            return List.copyOf(out);
        }
    }

    /** 居民家锚点的只读投影（算法同 {@code ResidentAnchors.home}）。 */
    default Point residentHomeAnchor(City city, int residentId) {
        com.yumo233.worldbox.sim.internal.behaviour.ResidentAnchors.Point p =
                com.yumo233.worldbox.sim.internal.behaviour.ResidentAnchors.home(
                        seed(), city.id, residentId, city.x, city.z, city.territoryRadius());
        return new Point(p.x(), p.z());
    }

    /** 工作点锚点的只读投影（算法同 {@code ResidentAnchors.work}）。 */
    default Point workAnchor(City city) {
        com.yumo233.worldbox.sim.internal.behaviour.ResidentAnchors.Point p =
                com.yumo233.worldbox.sim.internal.behaviour.ResidentAnchors.work(
                        seed(), city.id, city.x, city.z, city.territoryRadius());
        return new Point(p.x(), p.z());
    }

    /** 食物点锚点的只读投影（算法同 {@code ResidentAnchors.food}）。 */
    default Point foodAnchor(City city) {
        com.yumo233.worldbox.sim.internal.behaviour.ResidentAnchors.Point p =
                com.yumo233.worldbox.sim.internal.behaviour.ResidentAnchors.food(
                        seed(), city.id, city.x, city.z, city.territoryRadius());
        return new Point(p.x(), p.z());
    }

    // ---------------------------------------------------------------- 写 / 事件口子

    /** 手动推进 1 天（等价于一次自动结算）。测试用后门，生产走 {@code advance}。 */
    void tick();

    /**
     * 按 {@code speed} 累加推进并把日数交出去（服务端 tick 与测试推演都用它）。
     *
     * <p>它会改内部累加器，所以属于写面、不进 {@link SimView}。</p>
     */
    boolean pollAdvance();

    /** 直接设两王国关系（不校验合法性，调用方负责）。 */
    void setStance(int polityA, int polityB, Stance stance);

    /** 把玩家绑定到某王国（{@code /worldbox} 指令用）。 */
    void setPlayerPolity(int polityId);

    /** 把指定 UUID 的玩家绑定到某王国。 */
    void bindPlayerPolity(String playerUuid, int polityId);

    /** 给某王国指定殖民落点（玩家手动点选）。 */
    void setColonyTarget(int polityId, int x, int z);

    /** 取消旧诊断接口所显示的最近一个殖民落点。 */
    void clearColonyTarget();

    /** 只取消指定王国的旧式分城落点。 */
    void clearColonyTarget(int polityId);

    /** 直接宣战（不校验停战期），返回是否真的改变。 */
    boolean declareWar(int polityA, int polityB);

    /** 直接结盟，返回联盟 id（失败 0）。 */
    int formAlliance(int polityA, int polityB);

    /** 让一支军队转向去攻打目标城。 */
    void orderArmy(int armyId, int targetCityId);

    /** 不校验地形/间距，强行在 (x,z) 建城（{@code /worldbox setup} 开第一座城用）。返回新城 id。 */
    int foundCityForce(int polityId, int x, int z, int population, String name);

    /** 记一笔「同盟成立」台账（外交院内部用，公开供 {@link DiplomacyOffice} 调）。 */
    void recordAllianceFormed(String a, String b, String via);

    /** 记一笔「刷出野兽」事件。 */
    void emitCreatureSpawned(CreatureSpecies species, int count);

    /** 记一笔「野兽被杀」事件。 */
    void emitCreatureKilled(Creature creature, String cause, double x, double z);

    /** 记一笔「居民被野兽杀」事件。 */
    void emitCreatureKilledResident(Creature creature, Resident victim);

    /** Item 431：记一笔「居民被原版威胁（凋零 / 末影龙 / 敌对怪）杀死」事件。 */
    void emitVanillaThreatKilledResident(String threatKey, Resident victim);

    /** 记一笔「突袭开始」事件。 */
    void emitRaidStarted(CreatureRaid raid, City city);

    /** 记一笔「突袭预警」事件（队伍还在路上，没到城下）。 */
    void emitRaidWarned(CreatureRaid raid, City city);

    /** 记一笔「突袭结束」事件。 */
    void emitRaidEnded(CreatureRaid raid, City city);

    /** 记一笔「突袭中居民被杀」事件。 */
    void emitRaidResidentKilled(CreatureRaid raid, Resident victim, City city);

    /** 天灾伤亡（Item 317）：从城里按名册摘走 {@code count} 个人，同步人口与驻军，返回真的死掉的那几个。 */
    List<Resident> disasterDeaths(int cityId, int count);

    /** 火灾记账（Item 317）：半径 {@code radius}、死 {@code deaths} 人、烧掉 {@code burnt} 格可燃方块。 */
    void emitDisasterFire(int polityId, int x, int z, int radius, int deaths, int burnt);

    /** 地震记账（Item 317）：半径 / 强度 / 死亡人数 / 震毁的建筑格数。 */
    void emitDisasterQuake(int polityId, int x, int z, int radius, int strength,
            int deaths, int buildings);

    /** 瘟疫记账（Item 317）：这一天死 {@code deaths} 人、还有 {@code sick} 人在病中（跨城合计，不给坐标）。 */
    void emitDisasterPlague(int deaths, int sick);

    /** 旱灾记账（Item 493）：半径 / 死亡 / 粮库损失。 */
    void emitDisasterDrought(int polityId, int x, int z, int radius, int deaths, int foodLost);

    /** 涝灾记账（Item 493）：半径 / 死亡 / 冲毁城墙段数。 */
    void emitDisasterFlood(int polityId, int x, int z, int radius, int deaths, int wallsLost);

    /** 虫灾记账（Item 493）：半径 / 死亡 / 落地蝗群只数。 */
    void emitDisasterSwarm(int polityId, int x, int z, int radius, int deaths, int locusts);

    /** 天灾自动调度（Item 493）：取出模拟层排好的待执行天灾并清空队列。 */
    default List<AutoDisaster> drainAutoDisasters() {
        return List.of();
    }

    /** 天灾自动调度：队列里还排着几条没落地。 */
    default int autoDisasterPending() {
        return 0;
    }

    /** 天灾自动调度：开关。不接的实现对调用无感。 */
    default void setAutoDisasterEnabled(boolean enabled) {
    }

    /** 排行榜一行的分数 = 总人口 + 城数 × 这个系数。 */
    int SCORE_PER_CITY = SandboxSim.SCORE_PER_CITY;

    /** 终局快照；还没打完时返回 {@code null}。 */
    SimEnding ending();

    /** 天数上限；{@code 0} 表示不限时。 */
    int maxGameDays();

    /** 灌天数上限；{@code 0} 表示不限时。 */
    void setMaxGameDays(int days);

    /** Item 403 Phase 5：长线计划开始 → 史官事件。 */
    default void recordPlanStarted(int polityId, String title, int steps) {}

    /** Item 403 Phase 5：长线计划全部办完，写入史官事件。 */
    default void recordPlanCompleted(int polityId, String title, int steps) {}
}
