package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.ResidentNames;
/**
 * 居民头顶名牌的纯策略（G335 / G336）。
 *
 * <p>两条规矩：只有国王 / 首领挂名牌；挂着的人显示 {@code ResidentNames.name(...)} 生成的名字，
 * 名字为空时回退原版名。判定全放在这里，实体层与渲染器层共用同一份，避免两层各写一套以后漂移。</p>
 *
 * <p>纯 Java、不碰 Minecraft：{@code src/test} 的类路径不带 Minecraft，判据只能落在纯函数上；
 * 实体真正吐出的 {@code Component} 由 G337 的 GameTest 复核。</p>
 */
public final class ResidentNameplate {

    private ResidentNameplate() {}

    /** 只有 KING / LEADER 挂名牌；CITIZEN / SOLDIER 一个字都不挂。 */
    public static boolean shouldShowName(ResidentDuty duty) {
        return duty != null && duty.isNameplateWorthy();
    }

    /** 居民名非空才用字面名，否则回退到原版名字（类型描述 / 自定义名）。 */
    public static boolean hasName(String residentName) {
        return residentName != null && !residentName.isEmpty();
    }
}
