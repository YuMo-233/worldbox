package com.yumo233.worldbox.sim;

import java.util.Collection;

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
}
