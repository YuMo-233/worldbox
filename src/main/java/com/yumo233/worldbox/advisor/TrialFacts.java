package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.build.MineWorks;
import com.yumo233.worldbox.entity.CivicWork;
import com.yumo233.worldbox.entity.FoodOrder;
import com.yumo233.worldbox.entity.MineSurvey;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.CivicSites;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import net.minecraft.server.level.ServerLevel;

/** Supplies current server facts for an already authorized city on the server thread. */
public final class TrialFacts {
    static final String SITES = "sites";
    private static final int JOB_LIMIT = 3;
    private static final String SITE_HEADER = "母城 #";
    private static final String SITE_HEADER_END = "，以下原址可分别派遣。";
    private static final String SITE_NO_SECOND = "B 未核实第二处原址。";
    private static final String SITE_NOTE = "矿物丰度是地形指标，并非真实矿点。派遣时须复核。";
    private static final String POSITIVE_INT = "[1-9][0-9]{0,9}";
    private static final String NONNEGATIVE_INT = "(?:0|" + POSITIVE_INT + ")";
    private static final String PERCENT = "(?:0|[1-9][0-9]?|100)%";
    private static final Pattern SITE_CITY = Pattern.compile(SITE_HEADER + "(" + POSITIVE_INT + ")" + SITE_HEADER_END);
    private static final Pattern SITE_ROW = Pattern.compile("([AB])（(" + NONNEGATIVE_INT + ")，(" + NONNEGATIVE_INT
            + ")）迁民(" + POSITIVE_INT + ")、护卫(" + POSITIVE_INT + ")、携粮(" + POSITIVE_INT
            + ")、留守(" + NONNEGATIVE_INT + ")、陆路(" + POSITIVE_INT + ")格；水距(?:未见|[1-6]格)、林地"
            + PERCENT + "、矿物丰度" + PERCENT + "。");

    private TrialFacts() {}

    /** Both coordinates are -1 for an unpinned query. Topic auto prefixes a successful colony preview with x,z and a newline. */
    public static String query(ServerLevel level, SimControl sim, City city, int x, int z, String topic) {
        return switch (topic == null ? "" : topic) {
            case "research" -> research(sim, city);
            case "colony" -> colony(sim, city, x, z, false);
            case "auto" -> colony(sim, city, x, z, true);
            case SITES -> sites(sim, city, x, z);
            case "mine" -> mine(level, sim, city, x, z);
            case "build_mine" -> buildMine(level, sim, city, x, z);
            case "work" -> work(sim, city);
            default -> throw new IllegalArgumentException("请选择科研、主动开拓、开拓勘点、候选原址、矿脉、矿场预览或民生工单查询。");
        };
    }

    private static String research(SimControl sim, City city) {
        int baseInterval = SimRules.techDaysPerPoint(city.happiness);
        int interval = sim.siteResourcesAt(city.x, city.z).techIntervalDays(baseInterval);
        long reserve = (long) Math.max(1, city.population) * SimRules.EXPAND_MIN_FOOD_DAYS;
        String tech = sim instanceof SandboxSim sandbox ? city.tech + "/" + sandbox.techFoodThreshold() : "" + city.tech;
        return city.name + "当前科技 " + tech + " 点，发展方向为「" + city.developmentFocus.displayName()
                + "」。按当前幸福度和城址条件，常规研究每 " + interval + " 天积累 1 点，达到上限后停止积累。"
                + "常规加点不要求有余粮或矿材，下面的条件只影响额外加点。"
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
                + (plan.bySea() ? "陆海路线 " : "陆路 ") + plan.steps()
                + " 格。派遣时需重新核实条件，抵达后须通过落点安全检查才能建城。";
        return prepare ? landing.x() + "," + landing.z() + "\n" + preview : colonyCosts(city) + preview;
    }

    private static ColonySurvey.Candidate exactDispatchCandidate(SimControl sim, City city, ColonySurvey survey) {
        for (var candidate : survey.candidates()) {
            var dispatch = exactDispatch(sim, city, candidate.landing());
            if (dispatch != null) return dispatch;
        }
        throw new IllegalArgumentException("已找到可达地点，但按坐标派遣时无法从「" + city.name
                + "」按这些落点出发。请另选落点或核对母城。");
    }

    private static ColonySurvey.Candidate exactDispatch(SimControl sim, City city, ColonySurvey.Point point) {
        var exact = sim.surveyColonySite(city.polityId, point.x(), point.z());
        if (exact.candidates().isEmpty()) return null;
        var dispatch = exact.candidates().getFirst();
        return dispatch.cityId() == city.id && dispatch.landing().equals(point) ? dispatch : null;
    }

    private static String sites(SimControl sim, City city, int x, int z) {
        if (x != -1 || z != -1) throw new IllegalArgumentException("候选原址勘察由母城选址，请撤掉指定地块。");
        var survey = sim.surveyColonyCandidates(city.polityId, city.id, ColonySurvey.Preference.ANY);
        if (survey.candidates().isEmpty()) return "未核实可派遣的原址。" + survey.reason() + "。";

        List<String> rows = new ArrayList<>(2);
        for (var candidate : survey.candidates()) {
            var dispatch = exactDispatch(sim, city, candidate.landing());
            if (dispatch == null) continue;
            rows.add(siteRow(sim, dispatch, rows.isEmpty() ? "A" : "B"));
            if (rows.size() == 2) break;
        }
        if (rows.isEmpty()) return "未核实能从所选母城按原坐标派遣的候选原址。";
        if (rows.size() == 1) rows.add(SITE_NO_SECOND);
        return SITE_HEADER + city.id + SITE_HEADER_END + "\n" + String.join("\n", rows) + "\n" + SITE_NOTE;
    }

    private static String siteRow(SimControl sim, ColonySurvey.Candidate dispatch, String label) {
        var point = dispatch.landing();
        var resources = sim.siteResourcesAt(point.x(), point.z());
        String water = resources.waterDistance() < 0 ? "未见" : resources.waterDistance() + "格";
        return label + "（" + point.x() + "，" + point.z() + "）迁民" + dispatch.migrants() + "、护卫" + dispatch.escort()
                + "、携粮" + dispatch.food() + "、留守" + dispatch.garrisonLeft() + "、陆路" + dispatch.steps()
                + "格；水距" + water + "、林地" + resources.woodlandPercent() + "%、矿物丰度" + resources.mineralPercent() + "%。";
    }

    /** Returns point selections from a complete sites reply. The server still rechecks any subsequent order. */
    static Map<String, CivicArea> sitePoints(String response) {
        if (response == null || response.length() > AiActionResultPayload.MAX_MESSAGE_CHARS) return Map.of();
        String[] lines = response.split("\n", -1);
        if (lines.length != 4 || !SITE_NOTE.equals(lines[3])) return Map.of();
        var city = SITE_CITY.matcher(lines[0]);
        if (!city.matches()) return Map.of();
        try {
            Integer.parseInt(city.group(1));
            CivicArea first = sitePoint(lines[1], "A");
            if (first == null) return Map.of();
            if (SITE_NO_SECOND.equals(lines[2])) return Map.of("a", first);
            CivicArea second = sitePoint(lines[2], "B");
            return second == null || first.equals(second) ? Map.of() : Map.of("a", first, "b", second);
        } catch (NumberFormatException invalid) {
            return Map.of();
        }
    }

    private static CivicArea sitePoint(String row, String label) {
        var match = SITE_ROW.matcher(row);
        if (!match.matches() || !label.equals(match.group(1))) return null;
        int x = Integer.parseInt(match.group(2));
        int z = Integer.parseInt(match.group(3));
        for (int field = 4; field <= match.groupCount(); field++) Integer.parseInt(match.group(field));
        return new CivicArea("POINT", x, z, x, z);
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
        return "指定点（" + x + "，" + z + "）。" + MineSurvey.surfaceReport(level, x, z) + site.message()
                + "\n" + MineSurvey.nearby(level, sim, city);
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
        List<String> lines = new ArrayList<>();
        lines.add(city.name + "存粮 " + city.food + " 份，日耗 " + CivicFood.dailyNeed(city) + " 份。");
        lines.add(resourceWorkStatus(sim, city));
        lines.add(expansionPermit(sim, city.polityId));
        var waiting = book.sites.waiting(city.id);
        if (waiting != null && waiting.owner == city.polityId) {
            String action = "harvest".equals(waiting.action) ? "收割" : "播种";
            String status = waiting.delivered ? "原猎人已交清猎获，等农务登记。" : "等原猎人交清猎获后再登记。";
            lines.add("待办" + action + "。" + status);
        }
        var town = book.town(city.id);
        boolean ownTown = town != null && town.owner == city.polityId;
        if (ownTown) {
            if (waiting == null && !town.huntFollowUp.isBlank()) lines.add(town.huntFollowUp);
            lines.add("累计实际入库田粮 " + town.grain + "、猎获 " + town.game + "、木材 " + town.wood
                    + "、石料 " + town.stone + "、煤 " + town.coal + "、铁 " + town.iron + "、钻石 " + town.diamond + "。");
        }
        boolean hunting = FoodOrder.hunting(sim, city);
        if (hunting) lines.add(FoodOrder.report(sim, city));

        var jobs = book.jobs().stream().filter(j -> j.cityId == city.id && j.owner == city.polityId).toList();
        var active = jobs.stream().filter(CivicJob::active)
                .sorted(Comparator.comparing((CivicJob j) -> !j.hasCargo())
                        .thenComparing(j -> !j.stopAfterDelivery)
                        .thenComparing(j -> j.kind != CivicJob.Kind.FARM)
                        .thenComparing(j -> j.automatic)
                        .thenComparing(Comparator.comparingInt((CivicJob j) -> j.id).reversed()))
                .toList();
        long carrying = active.stream().filter(CivicJob::hasCargo).count();
        lines.add("进行中的工单 " + active.size() + " 单，其中 " + carrying + " 单携货待交仓。");
        var mines = book.sites.mines().stream().filter(m -> m.cityId == city.id && m.owner == city.polityId).toList();
        if (mines.isEmpty()) lines.add("本城暂无矿场记录。");
        else {
            lines.add("本城矿场 " + mines.size() + " 处，最近一处如下。");
            var mine = mines.getLast();
            var mining = active.stream().filter(j -> j.id == mine.jobId && j.kind == CivicJob.Kind.ORE
                    && j.area.point() && j.area.contains(mine.x, mine.z)).findFirst().orElse(null);
            lines.add(mineStatus(mine, mining));
            String issue = mining == null ? mine.issue : mining.reason;
            if (!issue.isBlank() && !issue.startsWith("#")) lines.add(issue);
        }
        active.stream().limit(JOB_LIMIT).forEach(j -> lines.add(workOrderStatus(j)));
        jobs.stream().filter(j -> !j.active() && (j.stopAfterDelivery
                        || j.stage == CivicJob.Stage.CANCELLED && j.reason.equals("已依令停止。")))
                .max(Comparator.comparingInt(j -> j.id))
                .ifPresent(j -> lines.add("最近停工的工单 " + workOrderStatus(j)));
        if (!hunting) {
            long hunters = sim.residentsOf(city.id).stream().filter(resident ->
                    sim.nearby().residentActivity(city, resident) == ResidentActivity.HUNTING).count();
            lines.add(hunters > 0 ? "当前有 " + hunters + " 名居民在打猎。" : FoodOrder.report(sim, city));
        }
        lines.add("库存木材 " + city.wood + "、石料 " + city.stone + "、煤 " + city.coal
                + "、铁 " + city.iron + "、钻石 " + city.diamond + "。");
        jobs.stream().filter(j -> !j.active() && !j.automatic && !j.stopAfterDelivery
                        && !(j.stage == CivicJob.Stage.CANCELLED && j.reason.equals("已依令停止。")))
                .max(Comparator.comparingInt(j -> j.id))
                .ifPresent(j -> lines.add("最近登记且已结束的手动工单 " + CivicWork.describe(j)));
        if (ownTown) {
            if (town.conserve) lines.add("本城正在保粮。");
            if (town.stopHunt) lines.add("本城正在执行停猎安排。");
        }
        return workReceipt(lines);
    }

    public static String resourceWorkStatus(SimControl sim, City city) {
        return "本城禁令。停伐" + (resourceWorkPaused(sim, city, CivicJob.Kind.WOOD) ? "生效" : "未启用")
                + "，停采" + (resourceWorkPaused(sim, city, CivicJob.Kind.ORE) ? "生效" : "未启用") + "。";
    }

    public static boolean resourceWorkPaused(SimControl sim, City city, CivicJob.Kind kind) {
        var town = sim.civic().town(city.id);
        if (town == null || town.owner != city.polityId) return false;
        return switch (kind) {
            case WOOD -> town.stopWood;
            case ORE -> town.stopOre;
            default -> false;
        };
    }

    public static String expansionStatus(SimControl sim, int owner) {
        return expansionPermit(sim, owner) + (sim.polity(owner).expansionPaused
                ? "在途开拓队继续行进。" : "符合条件才会派出新队。");
    }

    private static String expansionPermit(SimControl sim, int owner) {
        return sim.polity(owner).expansionPaused ? "全国开拓已暂停。" : "全国开拓已放行。";
    }

    public static String workOrderStatus(CivicJob job) {
        String status = CivicWork.describe(job);
        return job.active() && job.stopAfterDelivery ? status + "交仓后结束本单。" : status;
    }

    private static String mineStatus(CivicSites.Mine mine, CivicJob mining) {
        String location = "矿场 #" + mine.id + "，露头（" + mine.x + "，" + mine.z + "）";
        if (mine.stopped) return location + (mine.complete ? "工棚已建成，矿场已停工。" : "已停工。");
        if (!mine.complete) return location + (mine.paid ? "已扣料，已放置 " + mine.progress + " 格方块。" : "工棚已登记，待施工。");
        if (mining == null) return location + "工棚已建成，暂无关联采矿工单。";
        String status = switch (mining.stage) {
            case BLOCKED -> "暂时受阻";
            case OUTBOUND -> "已派工，矿工正在去程";
            case WORKING -> "矿工已到场";
            case RETURNING -> "矿工携货待交仓";
            default -> "已登记，待派工";
        };
        return location + "工棚已建成，采矿工单 #" + mining.id + " " + status + "。";
    }

    private static String workReceipt(List<String> lines) {
        int limit = AiActionResultPayload.MAX_MESSAGE_CHARS;
        String full = String.join("\n", lines);
        if (full.length() <= limit) return full;
        var brief = new StringBuilder();
        for (String line : lines) {
            if (brief.length() + line.length() + 2 > limit) continue;
            brief.append(line).append("\n");
        }
        return brief.append("…").toString();
    }
}
