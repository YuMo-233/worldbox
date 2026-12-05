package com.yumo233.worldbox.sim;

/**
 * 两个王国之间的关系。契约 §「Stance」定稿，顺序不能改（存档/网络同步以后按 ordinal 走）。
 *
 * <ul>
 *   <li>{@link #PEACE} —— 和平。开局所有王国之间都是它。</li>
 *   <li>{@link #TRUCE} —— 停战。v0 只占位，模拟核心不会主动进这个状态。</li>
 *   <li>{@link #ALLIANCE} —— 同盟。{@code stance(a,a)} 恒为它。</li>
 *   <li>{@link #TENSION} —— 紧张。疆域接壤 + 兵力差 1.4 倍以上时进入，过几天变 WAR。</li>
 *   <li>{@link #WAR} —— 战争。双方都可以互相下攻击令。</li>
 *   <li>{@link #VASSAL} —— 附庸。v0 只占位。</li>
 * </ul>
 */
public enum Stance {
    PEACE,
    TRUCE,
    ALLIANCE,
    TENSION,
    WAR,
    VASSAL
}
