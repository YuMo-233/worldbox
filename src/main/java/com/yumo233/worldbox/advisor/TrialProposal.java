package com.yumo233.worldbox.advisor;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

import com.yumo233.worldbox.advisor.AdvisorDispatch.Turn;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;

/** 客户端线程上的单笔提议，由工具模型选出，最多供紧接的一轮使用。 */
final class TrialProposal {
    private static final long LIFETIME = TimeUnit.MINUTES.toNanos(2);
    private static final Set<String> ACTIONS = Set.of("hunt", "farm", "harvest", "relief", "wood", "research", "settle");
    // 整句必须只是催办。带对象、附加条件、疑问或否定的原话走新请求。
    private static final Pattern PROCEED = Pattern.compile(
            "(?:那(?:就|你)?[，,]?)?(?:请|麻烦你)?(?:继续|(?:(?:快点|赶紧|赶快|马上|立刻|快|这就)(?:去)?|继续|去)?"
                    + "(?:组织|行动(?:行动)?|开始|办理|安排|处理|执行|动手|办|干|做))(?:吧|啊|呀|啦)?[。！.!]*");

    private record Proposal(Turn origin, int cityId, int x, int z, String action, long createdAt) {}

    private final LongSupplier clock;
    private Proposal pending;
    private Turn next;

    TrialProposal() {
        this(System::nanoTime);
    }

    TrialProposal(LongSupplier clock) {
        this.clock = clock;
    }

    void clear() {
        pending = null;
        next = null;
    }

    /** 每个进模型的玩家轮调用。相同轮的重复读取只读这一笔提议。 */
    String suggestion(Turn turn) {
        if (pending == null || pending.origin() == turn) return "无";
        if ((next != null && next != turn) || !matches(turn)) {
            clear();
            return "无";
        }
        next = turn;
        return pending.action();
    }

    void propose(Turn turn, int cityId, String action) {
        clear();
        if (action == null || !ACTIONS.contains(action) || !eligible(turn)) return;
        var city = ownCity(turn, cityId);
        if (city == null) return;
        // 接口只交接动作与城市。建城的目标只能沿用已固定的地图标点。
        var mark = turn.markedSite();
        var area = turn.area();
        if (action.equals("settle")) {
            if (mark == null || mark.water() || area != null && (!area.point()
                    || area.x0() != mark.x() || area.z0() != mark.z())) return;
        } else if (area != null) {
            return;
        }
        pending = new Proposal(turn, cityId, city.x(), city.z(), action, clock.getAsLong());
    }

    /** 只在模型已选择 follow.proceed 后调用。即使核对失败，该轮也已用完承接机会。 */
    String take(Turn turn) {
        String action = next == turn && pending != null && matches(turn) ? pending.action() : null;
        clear();
        if (action == null) throw new IllegalArgumentException("没有仍可承接的上轮提议，请重新说明想办的事。");
        if (!PROCEED.matcher(turn.words().strip()).matches()) {
            throw new IllegalArgumentException("这句话没有明确催办上一项提议。请重新说明想办的事。");
        }
        return action;
    }

    /** 在 take 前读取。无待承接的提议时返回 0。 */
    int cityId() {
        return pending == null ? 0 : pending.cityId();
    }

    private boolean matches(Turn turn) {
        Turn origin = pending.origin();
        if (!eligible(turn) || turn.area() != null || clock.getAsLong() - pending.createdAt() >= LIFETIME
                || !turn.identity().accepts(origin.identity())
                || turn.selectedKind() != origin.selectedKind() || turn.selectedId() != origin.selectedId()
                || !Objects.equals(turn.markedSite(), origin.markedSite())) return false;
        int focus = turn.binding().cityId();
        if (focus != 0 && focus != pending.cityId()) return false;
        var city = ownCity(turn, pending.cityId());
        return city != null && city.x() == pending.x() && city.z() == pending.z();
    }

    private static boolean eligible(Turn turn) {
        return turn.snapshot() != null && turn.scope().canIssueOrders() && turn.words() != null
                && !turn.words().isBlank() && turn.photos().isEmpty()
                && turn.cityProblem().isEmpty() && turn.targetProblem().isEmpty();
    }

    private static CityInfo ownCity(Turn turn, int cityId) {
        var city = turn.snapshot().city(cityId);
        return city != null && city.polityId() == turn.scope().polityId() ? city : null;
    }
}
