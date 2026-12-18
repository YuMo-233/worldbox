package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.DiplomacyOffice;
/**
 * 两个王国之间的关系。契约 §「Stance」定稿，顺序不能改（存档/网络同步以后按 ordinal 走）。
 *
 * <ul>
 *   <li>{@link #PEACE} —— 和平。开局所有王国之间都是它。</li>
 *   <li>{@link #TRUCE} —— 停战。一场攻城结束后自动进入，持续
 *       {@link DiplomacyOffice#PEACE_COOLDOWN_DAYS} 天：期间不能互相宣战、不能互相出兵，
 *       到期自动回 {@link #PEACE}（item 99）。</li>
 *   <li>{@link #ALLIANCE} —— 同盟。{@code stance(a,a)} 恒为它。</li>
 *   <li>{@link #TENSION} —— 紧张。疆域接壤 + 兵力差 1.4 倍以上时进入，过几天变 WAR。</li>
 *   <li>{@link #WAR} —— 战争。双方都可以互相下攻击令。</li>
 *   <li>{@link #VASSAL} —— 附庸。已实现（自创机制，原版没有附庸）：目标兵力不超过我方的
 *       {@link SimRules#VASSAL_STRENGTH_RATIO} 时可提出要求附庸，对方同意后成立；附庸每
 *       {@link SimRules#VASSAL_TRIBUTE_DAYS} 天上缴粮与兵；附庸不能宣战；宗主开战时附庸跟进；
 *       附庸可造反脱离（目前唯一退出路径）。</li>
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
