package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.build.MineWorks;
import com.yumo233.worldbox.entity.CivicWork;
import com.yumo233.worldbox.entity.FoodOrder;
import com.yumo233.worldbox.entity.MineSurvey;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.Comparator;
import net.minecraft.server.level.ServerLevel;

/** Supplies current server facts for an already authorized city on the server thread. */
public final class TrialFacts {
    private static final int JOB_LIMIT = 3;

    private TrialFacts() {}

    /** Both coordinates are -1 for an unpinned query. Topic auto prefixes a successful colony preview with x,z and a newline. */
    public static String query(ServerLevel level, SimControl sim, City city, int x, int z, String topic) {
        return switch (topic == null ? "" : topic) {
            case "research" -> research(sim, city);
            case "colony" -> colony(sim, city, x, z, false);
            case "auto" -> colony(sim, city, x, z, true);
            case "mine" -> mine(level, sim, city, x, z);
            case "build_mine" -> buildMine(level, sim, city, x, z);
            case "work" -> work(sim, city);
            default -> throw new IllegalArgumentException("请选择科研、主动开拓、开拓勘点、矿脉、矿场预览或民生工单查询。");
        };
    }

    private static String research(SimControl sim, City city) {
        int baseInterval = SimRules.techDaysPerPoint(city.happiness);
        int interval = sim.siteResourcesAt(city.x, city.z).techIntervalDays(baseInterval);
        long reserve = (long) Math.max(1, city.population) * SimRules.EXPAND_MIN_FOOD_DAYS;
        String tech = sim instanceof SandboxSim sandbox ? city.tech + "/" + sandbox.techFoodThreshold() : "" + city.tech;
        return city.name + "当前科技 " + tech + " 点，发展方向为「" + city.developmentFocus.displayName()
                + "」。按当前幸福度和城址条件，常规研究每 " + interval + " 天积累 1 点，达到上限后停止积累。"
                + "选择科技方向后，研究间隔超过 1 天时，城龄走到间隔中点且科技未封顶，"
                + "日结留够 " + reserve + " 份种粮后再有 " + city.population + " 份余粮，就可用掉这笔余粮多积累 1 点。"
                + "目前存粮 " + city.food + " 份。每轮常规研究最多消耗一批已入库矿材。常规加点后还差至少 3 点时，"
                + "优先用 1 份钻石多积累 3 点。否则科技未满时，可用煤、铁各 1 份多积累 1 点。"
                + "目前库存煤 " + city.coal + "、铁 " + city.iron + "、钻石 " + city.diamond + "。"
                + (sim.usesPhysicalFood() ? "试玩口粮来自实收和实猎入库。" : "");
    }

    private static String colony(SimControl sim, City city, int x, int z, boolean prepare) {
        boolean unpinned = x == -1 && z == -1;
        var survey = unpinned ? sim.surveyColonyCandidates(city.polityId, city.id, ColonySurvey.Preference.ANY)
                : sim.surveyColonySite(city.polityId, x, z);
        if (survey.candidates().isEmpty()) {
            String reason = "当前开拓受阻。" + survey.reason() + "。";
            if (prepare) throw new IllegalArgumentException(reason);
            return colonyCosts(city) + reason;
        }
        var plan = survey.candidates().getFirst();
        if (prepare && unpinned) {
            // A confirmed coordinate will use the kingdom-wide dispatcher, including its choice of mother city.
            plan = exactDispatchCandidate(sim, city, survey);
        }
        var landing = plan.landing();
        if (!unpinned && (landing.x() != x || landing.z() != z)) {
            String reason = "指定点（" + x + "，" + z + "）无法按原址开拓。服务端找到的备选是（"
                    + landing.x() + "，" + landing.z() + "），请重新指定落点。";
            if (prepare) throw new IllegalArgumentException(reason);
            return colonyCosts(city) + reason;
        }
        if (plan.cityId() != city.id) {
            String reason = "服务端核实该落点将由「" + plan.cityName() + "」出发。请核对母城或另选落点。";
            if (prepare) throw new IllegalArgumentException(reason);
            return colonyCosts(city) + reason;
        }
        String preview = "开拓预览。由「" + plan.cityName() + "」前往（" + landing.x() + "，" + landing.z()
                + "），预计迁出 " + plan.migrants() + " 名居民、携粮 " + plan.food() + " 份，"
                + "有 " + plan.escort() + " 名护卫随队，母城留守 " + plan.garrisonLeft() + " 人，"
                + "陆路 " + plan.steps() + " 格。派遣时需重新核实条件，抵达后须通过落点安全检查才能建城。";
        return prepare ? landing.x() + "," + landing.z() + "\n" + preview : colonyCosts(city) + preview;
    }

    private static ColonySurvey.Candidate exactDispatchCandidate(SimControl sim, City city, ColonySurvey survey) {
        for (var candidate : survey.candidates()) {
            var point = candidate.landing();
            var exact = sim.surveyColonySite(city.polityId, point.x(), point.z());
            if (exact.candidates().isEmpty()) continue;
            var dispatch = exact.candidates().getFirst();
            if (dispatch.cityId() == city.id && dispatch.landing().equals(point)) return dispatch;
        }
        throw new IllegalArgumentException("已找到可达地点，但按坐标派遣时无法从「" + city.name
                + "」按这些落点出发。请另选落点或核对母城。");
    }

    private static String colonyCosts(City city) {
        long share = (long) city.population * SimRules.EXPAND_SHARE_PERCENT / 100;
        long migrants = Math.max(1, Math.min(share, city.population - 1));
        long travelFood = migrants * SimRules.START_FOOD_DAYS;
        long reserve = (city.population - migrants) * SimRules.EXPAND_MIN_FOOD_DAYS;
        return "「" + city.name + "」当前人口 " + city.population + "、存粮 " + city.food + " 份、驻军 " + city.troops
                + " 人。主动开拓至少需要 " + SimRules.EXPAND_MIN_POPULATION + " 人，按当前人口计算的计划规模为 "
                + migrants + " 名迁民、携粮 " + travelFood + " 份、护卫 " + SimRules.ATTACK_MIN_STRENGTH
                + " 人。粮库出发前至少需 " + (travelFood + reserve) + " 份，包含留在母城的 " + reserve + " 份。";
    }

    private static String mine(ServerLevel level, SimControl sim, City city, int x, int z) {
        if (x == -1 && z == -1) return MineSurvey.nearby(level, sim, city);
        var site = MineSurvey.inspect(level, sim, city, x, z, false);
        if (site.ok()) return site.message();
        return "指定点（" + x + "，" + z + "）勘察结果：" + site.message() + "\n" + MineSurvey.nearby(level, sim, city);
    }

    private static String buildMine(ServerLevel level, SimControl sim, City city, int x, int z) {
        if (x == -1 && z == -1) throw new IllegalArgumentException("请指定要建矿场的矿脉露头坐标。");
        var site = MineSurvey.inspect(level, sim, city, x, z, true);
        if (!site.ok()) throw new IllegalArgumentException(site.message());
        String preview = mineConstructionLine(site) + "\n当前库存木材 " + city.wood + " 份、石料 " + city.stone + " 份。";
        if (city.wood < MineWorks.WOOD_COST || city.stone < MineWorks.STONE_COST) {
            preview += "登记后要等材料入库才能开工。";
        }
        return preview;
    }

    static String mineConstructionLine(MineSurvey.Site site) {
        String entrance = switch (site.turn()) {
            case 0 -> "北";
            case 1 -> "东";
            case 2 -> "南";
            case 3 -> "西";
            default -> throw new IllegalArgumentException("矿场工棚朝向有误，请重新勘察。");
        };
        return "矿场建造预览。绑定露头（" + site.x() + "，" + site.z() + "），工棚基座（"
                + site.baseX() + "，" + site.baseY() + "，" + site.baseZ() + "），开口朝" + entrance + "。需要木材 "
                + MineWorks.WOOD_COST + " 份、石料 " + MineWorks.STONE_COST + " 份。";
    }

    private static String work(SimControl sim, City city) {
        var book = sim.civic();
        var brief = new StringBuilder(city.name).append("存粮 ").append(city.food)
                .append(" 份，日耗 ").append(CivicFood.dailyNeed(city)).append(" 份。")
                .append("库存木材 ").append(city.wood).append("、石料 ").append(city.stone)
                .append("、煤 ").append(city.coal).append("、铁 ").append(city.iron)
                .append("、钻石 ").append(city.diamond).append("。\n");
        var town = book.town(city.id);
        if (town != null && town.owner == city.polityId) {
            brief.append("累计实际入库田粮 ").append(town.grain).append("、猎获 ").append(town.game)
                    .append("、木材 ").append(town.wood).append("、石料 ").append(town.stone)
                    .append("、煤 ").append(town.coal).append("、铁 ").append(town.iron)
                    .append("、钻石 ").append(town.diamond).append("。\n");
        }
        if (FoodOrder.hunting(sim, city)) {
            brief.append(FoodOrder.report(sim, city));
        } else {
            long hunters = sim.residentsOf(city.id).stream().filter(resident ->
                    sim.nearby().residentActivity(city, resident) == ResidentActivity.HUNTING).count();
            if (hunters > 0) brief.append("当前有 ").append(hunters).append(" 名居民在打猎。");
            else brief.append(FoodOrder.report(sim, city));
        }
        brief.append("\n");

        var mines = book.sites.mines().stream().filter(m -> m.cityId == city.id && m.owner == city.polityId).toList();
        if (mines.isEmpty()) {
            brief.append("本城暂无矿场记录。\n");
        } else {
            brief.append("矿场 ").append(mines.size()).append(" 处。\n");
            var mine = mines.getLast();
            brief.append("矿场 #").append(mine.id).append("，露头（").append(mine.x).append("，").append(mine.z).append("）");
            if (mine.stopped) brief.append("已停工。");
            else if (mine.complete) brief.append("工棚已建成。");
            else if (mine.paid) brief.append("已扣料，已放置 ").append(mine.progress).append(" 格方块。");
            else brief.append("工棚已登记，待施工。");
            if (!mine.issue.isBlank()) brief.append(mine.issue);
            brief.append("\n");
        }

        var jobs = book.jobs().stream().filter(j -> j.cityId == city.id && j.owner == city.polityId).toList();
        var active = jobs.stream().filter(CivicJob::active)
                .sorted(Comparator.comparing((CivicJob j) -> !j.hasCargo())
                        .thenComparing(j -> j.automatic)
                        .thenComparing(Comparator.comparingInt((CivicJob j) -> j.id).reversed()))
                .toList();
        brief.append("进行中的工单 ").append(active.size()).append(" 单。\n");
        active.stream().limit(JOB_LIMIT).forEach(j -> brief.append(CivicWork.describe(j)).append("\n"));
        jobs.stream().filter(j -> !j.active() && !j.automatic).max(Comparator.comparingInt(j -> j.id))
                .ifPresent(j -> brief.append("最近登记且已结束的手动工单 ").append(CivicWork.describe(j)).append("\n"));
        if (town != null && town.owner == city.polityId) {
            if (town.conserve) brief.append("本城正在保粮。\n");
            if (town.stopHunt) brief.append("本城正在执行停猎安排。\n");
        }
        return brief.toString().stripTrailing();
    }
}
