package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.yumo233.worldbox.advisor.AdvisorDispatch.Identity;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sim.CivicArea;

/** 只解析玩家指向的对象。动作及参数仍由工具模型提出，指代本身不能发令。 */
final class TrialFocus {
    private static final long LIFETIME = TimeUnit.MINUTES.toNanos(2);
    private static final String PRIOR = "(?:刚才|刚刚|前面|上次)(?:提到|说|聊|问|看|选|点)?(?:过)?的?";
    static final String CITY = "(?:" + PRIOR + ")?(?:这|那)(?:一?座|个)?(?:城市|城池|城)|此城|本城|(?:咱们|我们)(?:的)?城"
            + "|(?:当前|所选|选中(?:的)?|我点的)(?:城市|城)|另(?:外)?一座城";
    private static final Pattern MENTION = Pattern.compile(CITY);
    private static final Pattern EARLIER = Pattern.compile(PRIOR + "(?:这|那)");
    record Choice(int id, String problem) {}
    private record Reference(Identity identity, int city, int owner, int x, int z, long at) {}
    private Reference recent;

    static boolean pointsToCity(String text) { return MENTION.matcher(text).find(); }

    void expire(Identity now, long time) {
        if (recent != null && (now == null || !now.accepts(recent.identity()) || time - recent.at() >= LIFETIME)) recent = null;
    }

    void remember(Identity identity, CityInfo city, long time) {
        if (city != null) recent = new Reference(identity, city.id(), city.polityId(), city.x(), city.z(), time);
    }

    Choice resolve(Identity identity, SimSnapshot board, int selected, CivicArea area, String words, long time) {
        expire(identity, time);
        int self = identity.scope().polityId();
        CityInfo prior = recent == null ? null : board.city(recent.city());
        if (prior != null && (prior.polityId() != recent.owner() || prior.x() != recent.x() || prior.z() != recent.z())) {
            prior = null;
            recent = null;
        }
        var mention = MENTION.matcher(words);
        if (!mention.find()) return new Choice(selected, "");
        String ref = mention.group();
        var own = board.cities().stream().filter(c -> self > 0 && c.polityId() == self).toList();
        if (mention.find()) return new Choice(0, ask(own));
        boolean previous = EARLIER.matcher(ref).find();
        boolean another = ref.startsWith("另");
        boolean picked = ref.contains("选") || ref.contains("点") || ref.startsWith("当前");
        CityInfo chosen = board.city(selected);
        if (previous) {
            chosen = prior;
        } else if (another) {
            CityInfo from = chosen == null ? prior : chosen;
            chosen = from != null && from.polityId() == self && own.size() == 2
                    ? own.stream().filter(c -> c.id() != from.id()).findFirst().orElse(null) : null;
        } else if (!picked && area != null && area.point()) {
            var location = WhoAt.whoAt(board, area.x0(), area.z0());
            if (!location.isCity() || selected > 0 && location.cityId() != selected) return new Choice(0, ask(own));
            chosen = board.city(location.cityId());
        } else if (!picked && selected == 0) {
            if (prior != null && prior.polityId() == self) chosen = prior;
            else if (own.size() == 1) chosen = own.getFirst();
        }
        if (chosen == null) return new Choice(0, ask(own));
        return new Choice(chosen.id(), "");
    }

    static String ask(List<CityInfo> cities) {
        if (cities.size() < 2) return "我没认出你指的是哪座城。在地图上点一下那座城就行，这次没下令。";
        String choices = cities.stream().limit(3).map(c -> c.name() + "（" + c.population() + "人）")
                .collect(Collectors.joining("、"));
        return "你指的是哪座城？" + choices + (cities.size() > 3 ? "等都在本国。" : "。")
                + "在地图上点一下就行，这次没下令。";
    }
}
