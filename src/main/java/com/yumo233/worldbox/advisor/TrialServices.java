package com.yumo233.worldbox.advisor;

import static com.yumo233.worldbox.advisor.AiActionService.KIND_BUILD_MINE;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_FOLLOW_CIVIC;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_MANUAL_CIVIC;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_OPEN_FIELD;
import static com.yumo233.worldbox.advisor.AiActionService.KIND_WAIT_HUNT;
import static com.yumo233.worldbox.advisor.AiActionService.QUERY_TRIAL;

import java.util.Set;
import java.util.function.BooleanSupplier;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.MineWorks;
import com.yumo233.worldbox.entity.CivicFarms;
import com.yumo233.worldbox.entity.CivicWork;
import com.yumo233.worldbox.entity.FoodOrder;
import com.yumo233.worldbox.entity.HuntFollowUp;
import com.yumo233.worldbox.entity.MineSurvey;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.server.level.ServerLevel;

/** Server-side checks for the trial action parameters selected by chat or the manual controls. */
final class TrialServices {
    static final String SUGGEST_HUNT = "suggest_hunt";
    private static final Set<String> QUERY_TOPICS = Set.of(
            "research", "colony", "auto", "mine", "work", "build_mine", TrialFacts.SITES);

    private TrialServices() {}

    record Request(City city, int x, int z, String topic, boolean existingHuntOnly) {}

    static boolean handles(String kind) {
        return switch (kind) {
            case KIND_BUILD_MINE, KIND_OPEN_FIELD, QUERY_TRIAL, KIND_WAIT_HUNT, KIND_MANUAL_CIVIC, KIND_FOLLOW_CIVIC -> true;
            default -> false;
        };
    }

    static Request validate(SimControl sim, int owner, int round, AiActionPayload payload) {
        var args = payload.args();
        String kind = payload.kind();
        int expectedArgs = switch (kind) {
            case KIND_BUILD_MINE, KIND_WAIT_HUNT -> 7;
            case KIND_FOLLOW_CIVIC -> 8;
            default -> 6;
        };
        if (!sim.usesPhysicalFood() || sim.ending() != null || owner <= 0 || sim.polity(owner) == null
                || args.size() != expectedArgs || !Integer.toString(round).equals(args.get(0))
                || !Integer.toString(owner).equals(args.get(1))) {
            throw new IllegalArgumentException("本局、王国或请求参数有误，请重新下令。");
        }

        int cityId;
        int x;
        int z;
        try {
            cityId = Integer.parseInt(args.get(2));
            x = Integer.parseInt(args.get(3));
            z = Integer.parseInt(args.get(4));
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("城号和坐标需要用整数填写。");
        }
        City city = cityId > 0 ? sim.city(cityId) : null;
        if (city == null || city.polityId != owner || city.population <= 0) {
            throw new IllegalArgumentException("请指定一座有居民的本国城市。");
        }
        String topic = args.get(5);
        if ((!QUERY_TRIAL.equals(kind) || SUGGEST_HUNT.equals(topic)) && sim.relocating(city.id)) {
            throw new IllegalArgumentException("这座城正在迁移，请改选出发城。");
        }
        boolean noPoint = x == -1 && z == -1;
        if (!noPoint && (x < 0 || z < 0 || x >= sim.size() || z >= sim.size())) {
            throw new IllegalArgumentException("选点不在当前沙盘内，请重新标点。");
        }
        boolean existingHuntOnly = false;
        switch (kind) {
            case KIND_BUILD_MINE -> {
                if (!topic.equals("build_mine")) throw new IllegalArgumentException("缺少明确的建矿场动作。");
                if (noPoint) throw new IllegalArgumentException("请先标记要建设矿场的矿脉露头。");
            }
            case KIND_OPEN_FIELD -> {
                if (!topic.equals("expand_field")) throw new IllegalArgumentException("缺少明确的开田动作。");
                if (!noPoint) throw new IllegalArgumentException("开田要由居民在本城附近选址，请撤掉指定地块。");
            }
            case QUERY_TRIAL -> {
                if (SUGGEST_HUNT.equals(topic)) {
                    if (!noPoint) throw new IllegalArgumentException("出猎提议只按本城安排，请撤掉指定地块。");
                } else if (!QUERY_TOPICS.contains(topic)) {
                    throw new IllegalArgumentException("不认识的试玩查询。");
                } else if (TrialFacts.SITES.equals(topic) && !noPoint) {
                    throw new IllegalArgumentException("候选原址勘察由母城选址，请撤掉指定地块。");
                }
            }
            case KIND_WAIT_HUNT -> {
                if (!topic.equals("farm") && !topic.equals("harvest")) {
                    throw new IllegalArgumentException("猎获入库后只能接着安排耕种或收割。");
                }
                if (!noPoint) throw new IllegalArgumentException("等猎后的农务只安排在出发城已有的农田。");
                existingHuntOnly = checkWaitWords(sim, owner, city, topic, args.get(6));
            }
            case KIND_FOLLOW_CIVIC -> {
                if (!"hunt".equals(topic) || !noPoint) {
                    throw new IllegalArgumentException("只可直接照办本城无指定地块的出猎提议。");
                }
                if (args.get(6).isBlank() || args.get(7).isBlank()) {
                    throw new IllegalArgumentException("照办出猎需要上轮提议凭证和本轮原话。");
                }
            }
            case KIND_MANUAL_CIVIC -> {
                if (topic.equals("hunt_sow") && !noPoint) {
                    throw new IllegalArgumentException("出猎和交仓后的播种只能安排在本城。");
                }
            }
            default -> throw new IllegalArgumentException("不认识的试玩行动。");
        }
        return new Request(city, x, z, topic, existingHuntOnly);
    }

    private static boolean checkWaitWords(SimControl sim, int owner, City city, String topic, String words) {
        var clauses = CivicOrders.authorizeSequence(words, "hunt", topic, "delivered");
        for (String clause : clauses) {
            if (PlayerGoals.home(sim, owner, clause, city.id) != city || CivicOrders.mentionsPlace(clause)) {
                throw new IllegalArgumentException("出猎和后续农务须安排在同一座指定的本国城市。");
            }
        }
        return CivicOrders.existingHuntOnly(words);
    }

    static BooleanSupplier constructionWitness(ServerLevel level, SimControl sim, int owner, int round,
            AiActionPayload payload) {
        var request = validate(sim, owner, round, payload);
        City city = request.city();
        int homeX = city.x;
        int homeZ = city.z;
        BooleanSupplier homeUnchanged = () -> sim.city(city.id) == city && city.polityId == owner
                && city.x == homeX && city.z == homeZ;
        if (level == null) throw new IllegalArgumentException("沙盘尚未加载，请稍后再试。");
        if (KIND_OPEN_FIELD.equals(payload.kind())) {
            var server = level.getServer();
            var layout = CityBuilder.planOf(server, city.id);
            if (layout == null) throw new IllegalArgumentException("本城布局尚未就绪，请稍后再申请开田。");
            int approved = sim.civic().extraFields(city.id);
            return () -> homeUnchanged.getAsBoolean() && sim.civic().extraFields(city.id) == approved
                    && CityBuilder.planOf(server, city.id) == layout;
        }
        var planned = MineSurvey.inspect(level, sim, city, request.x(), request.z(), true);
        if (!planned.ok()) throw new IllegalArgumentException(planned.message());
        String preview = payload.args().get(6).lines().findFirst().orElse("");
        if (!TrialFacts.mineConstructionLine(planned).equals(preview)) {
            throw new IllegalArgumentException("矿场预览上的施工位置或朝向已变，请重新勘察。");
        }
        return () -> homeUnchanged.getAsBoolean() && sameMineSite(planned,
                MineSurvey.inspect(level, sim, city, request.x(), request.z(), true));
    }

    private static boolean sameMineSite(MineSurvey.Site planned, MineSurvey.Site current) {
        return current.ok() && planned.x() == current.x() && planned.z() == current.z()
                && planned.baseX() == current.baseX() && planned.baseY() == current.baseY()
                && planned.baseZ() == current.baseZ() && planned.turn() == current.turn();
    }

    static CivicWork.Result run(ServerLevel level, SimControl sim, int owner, int round, AiActionPayload payload) {
        if (level == null) return CivicWork.Result.blocked("沙盘尚未加载，请稍后再试。");
        var request = validate(sim, owner, round, payload);
        var city = request.city();
        int x = request.x();
        int z = request.z();
        String topic = request.topic();
        return switch (payload.kind()) {
            case KIND_BUILD_MINE -> MineWorks.request(level, sim, city, x, z);
            case KIND_OPEN_FIELD -> CivicFarms.expandResult(level, sim, city);
            case QUERY_TRIAL -> SUGGEST_HUNT.equals(topic) ? suggestHunt(sim, city)
                    : CivicWork.Result.accepted(TrialFacts.query(level, sim, city, x, z, topic));
            case KIND_WAIT_HUNT -> HuntFollowUp.start(level, sim, city, topic, request.existingHuntOnly());
            case KIND_MANUAL_CIVIC -> topic.equals("hunt_sow")
                    ? HuntFollowUp.start(level, sim, city, "farm", false)
                    : CivicOrders.manual(level, sim, city, x, z, topic);
            case KIND_FOLLOW_CIVIC -> FoodOrder.hunting(sim, city) ? activeHunt(sim, city)
                    : CivicOrders.manual(level, sim, city, x, z, topic);
            default -> throw new IllegalArgumentException("不认识的试玩行动。");
        };
    }

    private static CivicWork.Result suggestHunt(SimControl sim, City city) {
        return FoodOrder.hunting(sim, city) ? activeHunt(sim, city)
                : CivicWork.Result.accepted(FoodOrder.report(sim, city));
    }

    private static CivicWork.Result activeHunt(SimControl sim, City city) {
        return CivicWork.Result.blocked("本城已有猎人在行动或回城。" + FoodOrder.report(sim, city));
    }
}
