package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.DiplomacyOffice;
import com.yumo233.worldbox.sim.internal.EventLog;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.SimSnapshot;
import java.util.Collection;
import java.util.List;

/**
 * 模拟核心的只读视图。契约 §「SimView」定稿。
 *
 * <p><b>线程规则</b>：{@link SandboxSim} 的所有写操作只在服务端主线程（
 * {@code ServerTickEvent.Post}）发生。任何别的线程（网络同步、渲染线程、指令以外的地方）
 * 想读模拟状态，必须先 {@link #snapshot()} 拿到深拷贝再慢慢读，别直接遍历
 * {@link #cities()} 这些活着的集合——那会在主线程改集合时炸
 * {@code ConcurrentModificationException}。</p>
 */
public interface SimView {

    /** 世界过了多少天（1 tick = 1 天）。开局是 0。 */
    long day();

    /** 沙盘边长（格）。默认 1024。 */
    int size();

    /**
     * 世界种子（重建地形 / 复现随机序列用）。
     *
     * <p>默认 0：快照对象（{@code SimSnapshot}）不背种子，别的实现（测试桩）不用跟着改；
     * 活的模拟核心走 {@link SandboxSim#seed()} 那份实现。</p>
     */
    default long seed() {
        return 0L;
    }

    /** 当前速度档位：0 / 1 / 2 / 4 / 8。0 表示暂停，不自动推进。 */
    int speed();

    /** 所有城。实时视图，只在主线程用；跨线程先 {@link #snapshot()}。 */
    Collection<City> cities();

    /** 所有在外军队。实时视图，只在主线程用。 */
    Collection<Army> armies();

    /** 所有王国。实时视图，只在主线程用。 */
    Collection<Polity> polities();

    /** 按 id 找城，没有返回 {@code null}。 */
    City city(int cityId);

    /** 按 id 找军队，没有返回 {@code null}。 */
    Army army(int armyId);

    /** 按 id 找王国，没有返回 {@code null}。 */
    Polity polity(int polityId);

    /**
     * 两个王国的关系。保证 {@code stance(a,b) == stance(b,a)}，且
     * {@code stance(a,a) == ALLIANCE}。任一方不存在时返回 {@link Stance#PEACE}。
     */
    Stance stance(int polityA, int polityB);

    /** 城的疆域半径（格），由等级决定；城不存在返回 0。 */
    int territoryRadius(int cityId);

    /**
     * 距离下一次自动推进还有多少毫秒；暂停（速度 0）时返回 {@link Long#MAX_VALUE}。
     * M4 的界面倒计时 / 调试面板用它。
     */
    long nextTickInMillis();

    /**
     * 整份状态的深拷贝，任意线程可安全读。数量级很小（几百座城），不必担心开销；
     * 但也别每帧调，网络同步按秒调就够。
     */
    SimView snapshot();

    // ---------------------------------------------------------------- M6 存档探针
    // 默认返回 0：快照对象不背 id 计数器（读档只读 SandboxSim 本体），这样别处实现 SimView 不用跟着改。

    /** 下一个可用的城 id（存档记它，重进后接着发）。 */
    default int nextCityId() {
        return 0;
    }

    /** 下一个可用的军队 id。 */
    default int nextArmyId() {
        return 0;
    }

    /** 下一个可用的王国 id。 */
    default int nextPolityId() {
        return 0;
    }

    /** 事件日志环形缓冲的容量上限（{@link EventLog#MAX_EVENTS} 的公开副本）。 */
    int MAX_EVENTS = EventLog.MAX_EVENTS;

    /**
     * 最近 {@code n} 条事件（item 97），按时间正序。默认实现返回空表；
     * 快照只拷最近一段（{@link EventLog#MAX_EVENTS}），别的实现不用跟着改。
     */
    default List<SimEvent> recentEvents(int n) {
        return List.of();
    }

    /** 从开局到现在一共产生过多少条事件（含已被环形缓冲挤掉的）。 */
    default long eventCount() {
        return 0L;
    }

    /** 这个王国所属同盟的等级，没入盟返回 0（界面显示「无」）。 */
    default int allianceLevel(int polityId) {
        return 0;
    }

    /**
     * 这个王国所属的联盟 id，没入盟返回 0。
     *
     * <p>v10 快照带的就是它 —— 客户端据此查「这个联盟的真色」，不再按「第几个联盟」猜。
     * 未实现的测试桩默认 0 就行。</p>
     */
    default int allianceId(int polityId) {
        return 0;
    }

    /**
     * 停战期还剩几天（含当天）；不在停战期返回 0。
     *
     * <p>v6 快照要带「战争 / 停战中(剩N天)」，只有 {@link SandboxSim} 有这张表，
     * 别的实现（测试桩）默认 0 就行。</p>
     */
    default int truceDaysLeft(int polityA, int polityB) {
        return 0;
    }

    /** 军队每天走几格（信息面板显示「每步行进格数」用）。 */
    default int marchSpeed() {
        return SimRules.MARCH_SPEED_DEFAULT;
    }

    /**
     * 新城之间的最小间距（格）。算建城合法性栅格（{@code SetupService.gridOf}）要读它。
     *
     * <p>默认 {@link SandboxSim#DEFAULT_SETTLE_MIN_DISTANCE}：快照对象不背这条规则值，
     * 别的实现（测试桩）不用跟着改；活的模拟核心走 {@link SandboxSim#settleMinDistance()}。</p>
     */
    default int settleMinDistance() {
        return SandboxSim.DEFAULT_SETTLE_MIN_DISTANCE;
    }

    /**
     * 一对交战王国（item 104）。{@code polityA < polityB}，列表按 (a,b) 升序、无重复。
     * 默认空表：快照对象不背外交表时，别处实现 SimView 不用跟着改。
     */
    record War(int polityA, int polityB) {
        public War {
            if (polityA > polityB) {
                int swap = polityA;
                polityA = polityB;
                polityB = swap;
            }
        }
    }

    /** 当前所有处于 {@link Stance#WAR} 的王国对（item 104 战线用）。 */
    default List<War> wars() {
        return List.of();
    }

    /**
     * 一条联盟的名册：编号 + 真名 + 服务端结盟时定下的颜色（{@code Alliance.colorArgb} 原值）。
     *
     * <p>{@code name} 是服务端 {@code Alliance.name} 的原文，<b>不是</b>拿成员或发起国的政体名拼出来的：
     * 联盟名可以单独改（{@code DiplomacyOffice.renameAlliance}），政体名跟它是两回事。
     * 地图图例上要显示的就是它。</p>
     */
    record AllianceColor(int id, String name, int colorArgb) {
    }

    /**
     * 当前所有联盟（v11 快照里那张取色表 + 图例名册就是它导出的）。
     *
     * <p>默认空表：快照对象不背外交台账时，别处实现 SimView 不用跟着改。</p>
     */
    default List<AllianceColor> alliances() {
        return List.of();
    }

    /**
     * 这一局的终局（item 302）：还没打完返回 {@code null}。
     *
     * <p>默认 {@code null}：终局只属于 {@link SandboxSim}，别的实现（测试桩、快照）不背它。</p>
     */
    default SimEnding ending() {
        return null;
    }

    /**
     * 5 条成就的解锁状态（item 302），顺序固定见 {@link SimAchievement#IDS}。
     *
     * <p>默认空表：只有 {@link SandboxSim} 记解锁日；快照会把结果固化下来。</p>
     */
    default List<SimAchievement> achievements() {
        return List.of();
    }
}
