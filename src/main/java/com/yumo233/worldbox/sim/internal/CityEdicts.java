package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;

/**
 * Item 538 政令级落地：改名三件套（城名 / 国号 / 迁都）与弃城。
 *
 * <p>全部在服务端主线程同步执行，校验失败一律返回 {@link DiplomacyOffice.Result#fail(String)}，
 * 由调用方翻成人话回给玩家 —— 绝不静默失败。写法对齐 {@link DiplomacyOffice#renameAlliance(int, String)}。</p>
 *
 * <p>改名 / 迁都都只改内存里已有的字段（{@code City.name} / {@code Polity.name} /
 * {@code Polity.capitalCityId}），不新增存盘字段，所以旧存档照常能读；名字长度卡在 16 个字以内，
 * 远低于存盘 128 字节的上限。</p>
 */
public final class CityEdicts {

    private CityEdicts() {
    }

    /** 给一座自己的城改名。 */
    public static DiplomacyOffice.Result renameCity(SandboxSim sim, int polityId, int cityId, String rawName) {
        City city = sim.state.cities.get(cityId);
        if (city == null) {
            return DiplomacyOffice.Result.fail("没有这座城（# " + cityId + "），先看看它在不在");
        }
        if (city.polityId != polityId) {
            return DiplomacyOffice.Result.fail("「" + city.name + "」不是你的城，改不了名");
        }
        String name = normalize(rawName);
        String bad = checkName(name, "城名", SimRules.MAX_CITY_NAME_CHARS);
        if (bad != null) {
            return DiplomacyOffice.Result.fail(bad);
        }
        if (name.equals(city.name)) {
            return DiplomacyOffice.Result.fail("城本来就叫「" + name + "」，不用改");
        }
        String before = city.name;
        city.name = name;
        sim.emit(SimEventKind.CITY_RENAMED, city.polityId, 0, city.x, city.z,
                SimEvent.KEY_CITY_RENAMED, before, name);
        sim.diplomacy().announce("🏷 城「" + before + "」改名为「" + name + "」");
        return DiplomacyOffice.Result.ok("城「" + before + "」改名为「" + name + "」（# " + city.id + "）");
    }

    /** 给自己的国家改国号。 */
    public static DiplomacyOffice.Result renamePolity(SandboxSim sim, int polityId, String rawName) {
        Polity polity = sim.state.polities.get(polityId);
        if (polity == null) {
            return DiplomacyOffice.Result.fail("没有这个国家（# " + polityId + "），改不了国号");
        }
        String name = normalize(rawName);
        String bad = checkName(name, "国号", SimRules.MAX_POLITY_NAME_CHARS);
        if (bad != null) {
            return DiplomacyOffice.Result.fail(bad);
        }
        if (name.equals(polity.name)) {
            return DiplomacyOffice.Result.fail("国号本来就叫「" + name + "」，不用改");
        }
        String before = polity.name;
        polity.name = name;
        sim.emit(SimEventKind.POLITY_RENAMED, polity.id, 0, SimEvent.NO_POS, SimEvent.NO_POS,
                SimEvent.KEY_POLITY_RENAMED, before, name);
        sim.diplomacy().announce("🏷 国号「" + before + "」改为「" + name + "」");
        return DiplomacyOffice.Result.ok("国号「" + before + "」改为「" + name + "」（# " + polity.id + "）");
    }

    /** 迁都：把自己的都城改到另一座自己的城。 */
    public static DiplomacyOffice.Result setCapital(SandboxSim sim, int polityId, int cityId) {
        Polity polity = sim.state.polities.get(polityId);
        if (polity == null) {
            return DiplomacyOffice.Result.fail("没有这个国家（# " + polityId + "），迁不了都");
        }
        City city = sim.state.cities.get(cityId);
        if (city == null) {
            return DiplomacyOffice.Result.fail("没有这座城（# " + cityId + "），迁不了都");
        }
        if (city.polityId != polityId) {
            return DiplomacyOffice.Result.fail("「" + city.name + "」不是你的城，帝都搬不过去");
        }
        if (polity.capitalCityId == city.id) {
            return DiplomacyOffice.Result.fail("都城本来就是「" + city.name + "」，不用迁");
        }
        City old = sim.state.cities.get(polity.capitalCityId);
        String oldName = old == null ? "（无）" : old.name;
        polity.capitalCityId = city.id;
        sim.emit(SimEventKind.CAPITAL_MOVED, polity.id, 0, city.x, city.z,
                SimEvent.KEY_CAPITAL_MOVED, oldName, city.name);
        sim.diplomacy().announce("👑 都城从「" + oldName + "」迁到「" + city.name + "」");
        return DiplomacyOffice.Result.ok("都城从「" + oldName + "」迁到「" + city.name + "」（# " + city.id + "）");
    }

    /**
     * 弃城：把自己的一座城整个放弃掉（城从沙盘上消失，不是易主）。
     *
     * <p>清理对齐 {@link ArmyService#captureCity(City, Army)} 的口径：城表、居民表、扩张 / 人力账、
     * 成长队列、王国 cityIds、首都回退、指向这座城的军队与急报全部一起收干净，不留悬空引用。
     * 最后一座城不许弃（那叫灭国，走灭国流程）。</p>
     */
    public static DiplomacyOffice.Result abandonCity(SandboxSim sim, int polityId, int cityId) {
        City city = sim.state.cities.get(cityId);
        if (city == null) {
            return DiplomacyOffice.Result.fail("没有这座城（# " + cityId + "），先看看它在不在");
        }
        if (city.polityId != polityId) {
            return DiplomacyOffice.Result.fail("「" + city.name + "」不是你的城，弃不了");
        }
        Polity polity = sim.state.polities.get(polityId);
        if (polity == null) {
            return DiplomacyOffice.Result.fail("没有这个国家（# " + polityId + "），弃不了城");
        }
        if (polity.cityIds.size() <= 1) {
            return DiplomacyOffice.Result.fail("「" + city.name + "」是你仅剩的城，弃城等于灭国 —— 这一条撤不回，要灭国另说");
        }
        String name = city.name;
        int x = city.x;
        int z = city.z;
        int disbanded = 0;
        // 1) 城表 / 居民 / 各种以城 id 记账的表
        sim.state.cities.remove(cityId);
        sim.state.residentsByCity.remove(cityId);
        sim.state.lastExpandDay.remove(cityId);
        sim.state.expandRequested.remove(cityId);
        sim.state.manpowerDebt.remove(cityId);
        sim.state.growthQueue.removeIf(growth -> growth.cityId() == cityId);
        // 2) 王国侧：cityIds 与首都回退（对齐 captureCity 的换都口径）
        polity.cityIds.remove(cityId);
        if (polity.capitalCityId == cityId) {
            polity.capitalCityId = polity.cityIds.isEmpty() ? 0 : polity.cityIds.iterator().next();
        }
        // 3) 军队：本城派出去的（homeCityId 是 final，改不了）随城解散；别的军队只是不再奔这座城
        java.util.Iterator<Army> it = sim.state.armies.values().iterator();
        while (it.hasNext()) {
            Army army = it.next();
            if (army.homeCityId == cityId) {
                it.remove();
                disbanded++;
                continue;
            }
            if (army.targetCityId == cityId) {
                army.targetCityId = 0;
                army.marching = false;
            }
        }
        // 4) 急报窗口点名的是这座城 → 清掉，别让城防折扣挂空
        if (sim.state.alertCityId == cityId) {
            sim.state.alertCityId = 0;
            sim.state.alertUntilDay = 0;
        }
        sim.emit(SimEventKind.CITY_ABANDONED, polityId, 0, x, z,
                SimEvent.KEY_CITY_ABANDONED, name, polity.name, disbanded);
        sim.diplomacy().announce("🚩 「" + name + "」被放弃了"
                + (disbanded > 0 ? "，从这座城派出去的 " + disbanded + " 支军队一并解散" : ""));
        return DiplomacyOffice.Result.ok("「" + name + "」已放弃（# " + cityId + "）"
                + (disbanded > 0 ? "，解散 " + disbanded + " 支军队" : ""));
    }

    /** 去掉首尾空白；null 当空串。 */
    private static String normalize(String raw) {
        return raw == null ? "" : raw.trim();
    }

    /** 统一的非法名字校验；返回 null 表示合格，否则返回给玩家看的一句话。 */
    private static String checkName(String name, String what, int maxChars) {
        if (name.isEmpty()) {
            return what + "不能为空";
        }
        int chars = name.codePointCount(0, name.length());
        if (chars > maxChars) {
            return what + "太长：最多 " + maxChars + " 个字，现在 " + chars + " 个";
        }
        for (int i = 0; i < name.length(); ) {
            int cp = name.codePointAt(i);
            if (Character.isISOControl(cp)) {
                return what + "里有不能用的控制字符（换行、制表符之类），换个名字";
            }
            i += Character.charCount(cp);
        }
        return null;
    }
}
