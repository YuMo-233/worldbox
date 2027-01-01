package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.sim.SimRules;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 给试玩对话提供当轮可用的只读查询说明。 */
final class TrialCapabilities {
    private TrialCapabilities() {}

    static Map<String, String> queries(boolean point, boolean alternatives) {
        var queries = new LinkedHashMap<String, String>();
        queries.put("work", "target=current。需要本国城市，返回粮耗和库存、民生工单、矿场进度和实际入库。");
        queries.put("research", "target=current。需要本国城市，返回科技点、研究速度、加速条件和相关库存。");
        queries.put("mine", "target=" + (point ? "current/point" : "current")
                + "。需要本国出发城，返回附近可达矿脉" + (point ? "或标点露头的矿种和勘察结果" : "及其坐标") + "。");
        if (point) {
            queries.put("build_mine", "target=point。需要本国出发城和露头标点，返回用地核验、工棚位置朝向和材料需求。");
        }
        queries.put("colony", "target=current" + (point ? "/point" : "") + (alternatives ? "/a/b" : "")
                + "。需要本国母城" + (alternatives ? "，a/b 须引用前轮 sites 实际返回的候选地" : "")
                + "，返回出发门槛、预计迁民、粮食、护卫、可用落点及陆路。");
        if (alternatives) {
            queries.put("sites", "target=current。需要本国母城，无需标点，返回最多两处开拓候选地 A/B 的坐标和勘察资料。");
        }
        return Collections.unmodifiableMap(queries);
    }

    static String limits() {
        return "码头是装饰，不能航运。住宅由城市自动选址，不能指定地块。开拓迁民人数由游戏按母城人口的 "
                + SimRules.EXPAND_SHARE_PERCENT + "% 等规则计算，不能指定人数。矿石由矿工带回本城入库，城与城之间没有通用运输。"
                + "新建矿场、开田等施工，以及改科研方向、改城策和派队建城，均需先确认。";
    }
}
