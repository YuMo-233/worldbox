package com.yumo233.worldbox.client.chat;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.yumoai.ChatTurn;

/**
 * 世界信息里「纯文字」的那一半（Item 191）。
 *
 * <p>为什么从 {@link WorldInfoSource} 里拆出来：来源类要碰 {@code Minecraft}、
 * 屏幕射线、事件总线，单测源集里没有 Minecraft（参见 {@code ToolRegistryTest} 的说明），
 * 一旦把描述逻辑写在来源里，测它就得先加载整个客户端栈。这里只依赖
 * {@link SimSnapshot}（纯 Java）与 yumoai 的值对象，于是「普通轮 / 拍照轮怎么排版」
 * 「城和军队怎么称人话」都能在单测里钉死，来源那边只剩线程与快照的接线。</p>
 *
 * <p>注册 id 也放这里：它是跨仓约定（云端场景按 id 找日志、登出按 id 注销），
 * {@link WorldInfoSource#id()} 直接返回它，改了这里就是改了注册键。</p>
 */
final class WorldInfoText {

    /** 注册 id，{@code YumoAi.registerContextSource} 用的键。 */
    static final String SOURCE_ID = "worldbox.world";

    private WorldInfoText() {}

    /**
     * 本轮的世界信息小节。
     *
     * @return 拿不到快照（不在沙盘 / 还没收到第一帧 sim 数据）时返回 {@code null}，本轮不贡献
     */
    static String textFor(WorldInfo info, ChatTurn turn) {
        return info == null ? null : info.text(turn);
    }

    /** 城 / 军队 / 都没有：统一的人话口径（Item 121 的老说法保持不变）。 */
    static String describe(SimSnapshot snapshot, int kind, int id) {
        if (snapshot == null) {
            return WorldInfo.NONE;
        }
        if (kind == SimSnapshot.SELECT_CITY) {
            CityInfo city = snapshot.city(id);
            if (city == null) {
                return WorldInfo.NONE;
            }
            PolityInfo polity = snapshot.polity(city.polityId());
            return "城「" + city.name() + "」" + (polity == null ? "" : "（" + polity.name() + "）") + " · 城 #" + city.id();
        }
        if (kind == SimSnapshot.SELECT_ARMY) {
            ArmyInfo army = snapshot.army(id);
            if (army == null) {
                return WorldInfo.NONE;
            }
            PolityInfo polity = snapshot.polity(army.polityId());
            return "军队#" + id + (polity == null ? "" : "（" + polity.name() + "）");
        }
        return WorldInfo.NONE;
    }

    /** 我的政体：还没落座（id=0）就写「无」，别写 #0。 */
    static String describeSelf(SimSnapshot snapshot, int polityId) {
        if (polityId == 0) {
            return WorldInfo.NONE;
        }
        PolityInfo polity = snapshot == null ? null : snapshot.polity(polityId);
        return "#" + polityId + "「" + (polity == null ? "?" : polity.name()) + "」";
    }
}
