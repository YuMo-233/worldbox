package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.yumo233.worldbox.advisor.TrialFacts;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.MineWorks;
import com.yumo233.worldbox.entity.CivicFarms;
import com.yumo233.worldbox.entity.CivicHarvest;
import com.yumo233.worldbox.entity.CivicWork;
import com.yumo233.worldbox.entity.FoodOrder;
import com.yumo233.worldbox.entity.HuntFollowUp;
import com.yumo233.worldbox.entity.MineSurvey;
import com.yumo233.worldbox.net.PlayerToolsNetwork.WorkItem;
import com.yumo233.worldbox.net.PreviewInfo.Cost;
import com.yumo233.worldbox.sim.AttackOrderResult;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.internal.WarCounsel;

import net.minecraft.server.level.ServerLevel;

/** 地图工具使用既有民生工单、开拓和外交服务。 */
final class PlayerToolService {
    private static final long PREVIEW_LIFETIME = 120_000_000_000L;
    private static final int CITY_HIT_RADIUS = 12;

    private PlayerToolService() {}

    enum Tool { FOOD, GATHER, EXPAND, HUNT, WAR, WORK, RESEARCH, MINE }
    record Command(Tool tool, int cityId, int id, CivicArea area, String option) {
        boolean readOnly() {
            return option.equals("status") || option.equals("preview") || option.startsWith("preview:");
        }

        boolean fieldConstruction() { return tool == Tool.FOOD && option.endsWith(":field"); }
    }

    record Reply(boolean ok, String message, String token, List<WorkItem> jobs, PreviewInfo preview) {
        Reply(boolean ok, String message, String token) { this(ok, message, token, List.of(), null); }
        Reply(boolean ok, String message, String token, List<WorkItem> jobs) { this(ok, message, token, jobs, null); }
        static Reply approved(String text, String token, PreviewInfo preview) {
            return new Reply(true, text, token, List.of(), preview);
        }
        static Reply success(String text) { return new Reply(true, text, ""); }
        static Reply refused(String text) { return new Reply(false, text, ""); }
        static Reply from(CivicWork.Result result) { return new Reply(result.accepted(), result.message(), ""); }
    }

    private record PreviewKey(Tool tool, int cityId, int targetId, CivicArea area, String action) {}
    private record MinePlacement(int cityId, int homeX, int homeZ, int x, int z, int baseX, int baseY, int baseZ, int turn) {
        static MinePlacement of(City city, MineSurvey.Site site) {
            return new MinePlacement(city.id, city.x, city.z, site.x(), site.z(),
                    site.baseX(), site.baseY(), site.baseZ(), site.turn());
        }
    }
    private record FieldPlacement(int x, int z, int approvedFields, CityLayout.Plan layout) {}
    private record AttackPlacement(int sourceCityId, int sourceX, int sourceZ, int targetCityId, int strength, int distance) {
        static AttackPlacement of(SimControl sim, AttackOrderResult result) {
            City source = sim.city(result.sourceCityId());
            return new AttackPlacement(source.id, source.x, source.z, result.targetCityId(), result.strength(), result.distance());
        }
    }
    private record Preview(PreviewKey key, String token, long expires, Object plan) {}

    static final class Previews {
        private final Map<Tool, Preview> latest = new EnumMap<>(Tool.class);

        String remember(Command command, Object plan) {
            String token = UUID.randomUUID().toString();
            latest.put(command.tool(), new Preview(key(command), token, System.nanoTime() + PREVIEW_LIFETIME,
                    Objects.requireNonNull(plan)));
            return token;
        }

        <T> T consume(Command command, String token, Class<T> planType) {
            Preview preview = latest.get(command.tool());
            if (preview == null || !preview.key().equals(key(command)) || !preview.token().equals(token)
                    || System.nanoTime() - preview.expires() >= 0 || !planType.isInstance(preview.plan())) {
                throw new IllegalArgumentException("没有可确认的勘察结果，请重新勘察和确认。");
            }
            latest.remove(command.tool());
            return planType.cast(preview.plan());
        }

        private static PreviewKey key(Command command) {
            String action = switch (command.option()) {
                case "preview" -> "start";
                case "preview:attack" -> "launch";
                default -> command.option().startsWith("preview:")
                        ? "start:" + command.option().substring("preview:".length()) : command.option();
            };
            return new PreviewKey(command.tool(), command.cityId(), command.id(), command.area(), action);
        }
    }

    static Command parse(int size, String kind, String mode, int cityId, int id, int x0, int z0, int x1, int z1, String option) {
        Tool tool;
        try {
            tool = Tool.valueOf(kind.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException("未知的地图工具。");
        }
        if (cityId < 0 || id < 0 || id != 0 && tool != Tool.WAR && tool != Tool.WORK) {
            throw new IllegalArgumentException("城市、王国或工单编号有误。");
        }
        CivicArea area = switch (mode) {
            case "auto" -> null;
            case "point" -> {
                inside(size, x0, z0);
                yield new CivicArea("POINT", x0, z0, x0, z0);
            }
            case "area" -> {
                inside(size, x0, z0);
                inside(size, x1, z1);
                yield new CivicArea("AREA", Math.min(x0, x1), Math.min(z0, z1), Math.max(x0, x1), Math.max(z0, z1));
            }
            default -> throw new IllegalArgumentException("请在地图上重新选择地点或范围。");
        };
        if (option.isEmpty()) option = switch (tool) {
            case WORK -> "status";
            case GATHER, EXPAND, MINE -> "preview";
            default -> "start";
        };
        if (tool == Tool.GATHER && area != null && (option.equals("preview") || option.equals("start"))) {
            option += ":auto";
        }
        boolean valid = switch (tool) {
            case FOOD -> option.equals("start") || option.equals("status") || option.equals("cancel")
                    || option.equals("sow") || option.equals("harvest")
                    || (cityId > 0 && area == null || cityId == 0 && area != null)
                            && (option.equals("preview:field") || option.equals("start:field"))
                    || option.startsWith("policy:") && CityPolicy.fromId(option.substring(7)) != null;
            case GATHER -> area == null ? option.matches("(?:preview|start)(?::(?:wood|ore|stone|food|fish))?")
                    : cityId == 0 && option.matches("(?:preview|start):(?:auto|wood|ore|stone|food|fish)");
            case EXPAND -> option.equals("preview") || option.equals("start")
                    || area == null && (option.equals("status") || option.equals("hold") || option.equals("resume"));
            case MINE -> option.equals("preview") || option.equals("start") || option.equals("status");
            case HUNT -> option.equals("start") || option.equals("fish") || option.equals("status") || option.equals("recall")
                    || cityId > 0 && area == null && (option.equals("sow_after") || option.equals("resume"));
            case WAR -> switch (option) {
                case "start", "declare" -> cityId == 0 && (id > 0 || area != null);
                case "betray" -> cityId == 0 && id > 0;
                case "preview:attack", "launch" -> id > 0 && area != null && area.point();
                case "defend" -> cityId > 0 && id == 0 && area == null;
                default -> false;
            };
            case WORK -> option.equals("status") || id > 0 && (option.equals("stop") || option.equals("recall"))
                    || id == 0 && (cityId > 0 || area != null) && switch (option) {
                        case "stop_wood", "stop_ore", "resume_wood", "resume_ore" -> true;
                        default -> false;
                    };
            case RESEARCH -> option.equals("start") || option.equals("status");
        };
        if (!valid) throw new IllegalArgumentException("这个工具不支持该操作。");
        if (tool == Tool.MINE && (area == null ? !option.equals("status") : !area.point())) {
            throw new IllegalArgumentException("请在地图上点一处矿脉露头。");
        }
        return new Command(tool, cityId, id, area, option);
    }

    private static void inside(int size, int x, int z) {
        if (x < 0 || x >= size || z < 0 || z >= size) throw new IllegalArgumentException("选点超出沙盘范围。");
    }

    static Reply execute(ServerLevel level, SimControl sim, int owner, Command command, Previews previews, String token) {
        City explicit = command.cityId() == 0 ? null : requireCity(sim, owner, command.cityId());
        return switch (command.tool()) {
            case FOOD -> command.fieldConstruction() ? field(level, sim, owner, explicit, command, previews, token)
                    : cityOrders(level, sim, owner, explicit, command);
            case RESEARCH -> cityOrders(level, sim, owner, explicit, command);
            case GATHER -> command.area() == null ? gather(level, sim, cityFor(sim, owner, explicit, null), command)
                    : gatherAutomatically(level, sim, owner, command, previews, token);
            case HUNT -> hunt(level, sim, cityFor(sim, owner, explicit, command.area()), command);
            case WORK -> work(level, sim, owner, explicit, command);
            case EXPAND -> expand(sim, owner, explicit, command, previews, token);
            case MINE -> mine(level, sim, owner, explicit, command, previews, token);
            case WAR -> war(sim, owner, explicit, command, previews, token);
        };
    }

    private static City requireCity(SimControl sim, int owner, int id) {
        City city = sim.city(id);
        if (!owned(city, owner)) throw new IllegalArgumentException("目标城市已无居民或已不属于本国。");
        return city;
    }

    private static boolean owned(City city, int owner) {
        return city != null && city.polityId == owner && city.population > 0;
    }

    private static Comparator<City> closestTo(CivicArea area) {
        return Comparator.comparingLong((City city) -> {
            long dx = (long) city.x * 2 - area.x0() - area.x1();
            long dz = (long) city.z * 2 - area.z0() - area.z1();
            return dx * dx + dz * dz;
        }).thenComparingInt(city -> city.id);
    }

    private static City cityFor(SimControl sim, int owner, City explicit, CivicArea area) {
        if (explicit != null) return explicit;
        if (area == null) {
            City capital = sim.city(sim.polity(owner).capitalCityId);
            if (owned(capital, owner)) return capital;
        }
        Comparator<City> order = area == null ? Comparator.comparingInt(city -> city.id) : closestTo(area);
        return sim.cities().stream().filter(city -> owned(city, owner)).min(order)
                .orElseThrow(() -> new IllegalArgumentException("本国没有可以出工的城市。"));
    }

    private static List<City> siteSources(SimControl sim, int owner, City explicit, CivicArea area) {
        if (explicit != null) return List.of(explicit);
        int capital = sim.polity(owner).capitalCityId;
        Comparator<City> order = area == null
                ? Comparator.comparing((City city) -> city.id != capital).thenComparingInt(city -> city.id)
                : closestTo(area);
        return sim.cities().stream().filter(city -> owned(city, owner)).sorted(order).toList();
    }

    private static List<City> selectedCities(SimControl sim, int owner, City explicit, CivicArea area) {
        if (explicit != null || area == null) return List.of(cityFor(sim, owner, explicit, area));
        if (area.point()) {
            City hit = cityAt(sim, area);
            return owned(hit, owner) ? List.of(hit) : List.of();
        }
        return sim.cities().stream().filter(city -> owned(city, owner) && area.contains(city.x, city.z))
                .sorted(Comparator.comparingInt(city -> city.id)).toList();
    }

    private static City cityAt(SimControl sim, CivicArea point) {
        return sim.cities().stream().filter(city -> city.population > 0
                && Math.max(Math.abs((long) city.x - point.x0()), Math.abs((long) city.z - point.z0())) <= CITY_HIT_RADIUS)
                .min(closestTo(point)).orElse(null);
    }

    private static Reply cityOrders(ServerLevel level, SimControl sim, int owner, City explicit, Command command) {
        var cities = selectedCities(sim, owner, explicit, command.area());
        if (cities.isEmpty()) return Reply.refused("所选范围内没有本国城市。");
        var lines = new ArrayList<String>();
        boolean accepted = false;
        for (City city : cities) {
            Reply result;
            try {
                result = command.tool() == Tool.FOOD ? food(level, sim, city, command.option())
                        : research(level, sim, city, command.option());
            } catch (IllegalArgumentException rejected) {
                result = Reply.refused(rejected.getMessage());
            }
            lines.add(city.name + "：" + result.message());
            accepted |= result.ok();
        }
        return new Reply(accepted, String.join("\n", lines), "");
    }

    private static Reply food(ServerLevel level, SimControl sim, City city, String option) {
        return switch (option) {
            case "start" -> Reply.from(CivicWork.requestFoodResult(level, sim, city, true));
            case "status" -> Reply.success("存粮 " + city.food + " 份。" + CivicWork.reliefStatus(sim, city));
            case "cancel" -> Reply.success(CivicWork.cancelRelief(sim, city));
            case "sow", "harvest" -> Reply.from(CivicWork.requestFarm(level, sim, city, null, option.equals("harvest")));
            default -> {
                CityPolicy policy = CityPolicy.fromId(option.substring(7));
                sim.setCityPolicy(city.id, policy);
                yield Reply.success("城策已设为" + policy.displayName() + "。");
            }
        };
    }

    private static Reply field(ServerLevel level, SimControl sim, int owner, City city, Command command, Previews previews, String token) {
        if (!sim.usesPhysicalFood()) return Reply.refused("当前对局未启用实物施工工单。");
        if (command.area() != null) return mapField(level, sim, owner, command, previews, token);
        if (sim.relocating(city.id)) return Reply.refused("这座城正在迁移，请改选出发城。");
        var layout = CityBuilder.planOf(level.getServer(), city.id);
        int approvedFields = sim.civic().extraFields(city.id);
        if (command.readOnly()) {
            if (layout == null) return Reply.refused("本城布局尚未就绪，请稍后再申请开田。");
            if (approvedFields >= 3) return Reply.refused("本城已批准三块扩建农田。");
            var cost = CityBuilder.Stage.FARM;
            String text = "在「" + city.name + "」附近登记开新田，由居民选择有水的空地。施工需要木材 "
                    + cost.woodCost + " 份、石料 " + cost.stoneCost + " 份。";
            var placement = new FieldPlacement(city.x, city.z, approvedFields, layout);
            var info = new PreviewInfo("在「" + city.name + "」附近开田",
                    List.of(new Cost("wood", cost.woodCost), new Cost("stone", cost.stoneCost)));
            return Reply.approved(text, previews.remember(command, placement), info);
        }
        var approved = previews.consume(command, token, FieldPlacement.class);
        if (layout != approved.layout() || approvedFields != approved.approvedFields()
                || city.x != approved.x() || city.z != approved.z()) {
            return Reply.refused("农田布局或批准数量已变，请重新确认开田。");
        }
        return Reply.from(CivicFarms.expandResult(level, sim, city));
    }

    private static Reply mapField(ServerLevel level, SimControl sim, int owner, Command command, Previews previews, String token) {
        if (command.readOnly()) {
            var survey = CityBuilder.previewFarm(level, sim, owner, command.area());
            var approved = survey.approval();
            if (approved == null) return Reply.refused(survey.message());
            var field = approved.field();
            String summary = "开田 " + field.minX() + "," + field.minZ() + "–" + field.maxX() + "," + field.maxZ()
                    + " · " + sim.city(approved.cityId()).name;
            var info = new PreviewInfo(summary, List.of(new Cost("wood", approved.woodCost()), new Cost("stone", approved.stoneCost())));
            return Reply.approved(survey.message(), previews.remember(command, approved), info);
        }
        var approved = previews.consume(command, token, CityBuilder.FarmApproval.class);
        var result = CityBuilder.startFarm(level, sim, owner, approved);
        return new Reply(result.approval() != null, result.message(), "");
    }

    private static Reply research(ServerLevel level, SimControl sim, City city, String option) {
        if (option.equals("status")) return Reply.success(TrialFacts.query(level, sim, city, -1, -1, "research"));
        sim.setDevelopmentFocus(city.id, DevelopmentFocus.RESEARCH);
        return Reply.success("已将余粮优先用于科研。" + TrialFacts.query(level, sim, city, -1, -1, "research"));
    }

    private static Reply gatherAutomatically(ServerLevel level, SimControl sim, int owner, Command command,
                                             Previews previews, String token) {
        if (command.readOnly()) {
            GatherResource preferred = switch (command.option()) {
                case "preview:wood" -> GatherResource.WOOD;
                case "preview:ore" -> GatherResource.ORE;
                case "preview:stone" -> GatherResource.STONE;
                case "preview:food" -> GatherResource.FOOD;
                case "preview:fish" -> GatherResource.FISH;
                default -> null;
            };
            var result = MapGather.preview(level, sim, owner, command.area(), preferred);
            if (result.plan() == null) return new Reply(false, result.message(), "", result.jobs());
            var info = new PreviewInfo(String.join("、", result.jobs().stream().map(WorkItem::label).toList()), List.of());
            return new Reply(true, result.message(), previews.remember(command, result.plan()), result.jobs(), info);
        }
        var approved = previews.consume(command, token, MapGather.Plan.class);
        var result = MapGather.start(level, sim, owner, approved);
        return new Reply(result.ok(), result.message(), "");
    }

    private static Reply gather(ServerLevel level, SimControl sim, City city, Command command) {
        if (!sim.usesPhysicalFood()) return Reply.refused("当前对局未启用实物采集工单。");
        if (command.option().equals(GatherResource.FISH.startOption())) return fish(level, sim, city, command.area());
        boolean fishOnly = command.option().equals(GatherResource.FISH.previewOption());
        boolean all = command.option().equals("preview") || command.option().equals("start");
        var lines = new ArrayList<String>();
        var resources = new ArrayList<WorkItem>();
        boolean accepted = false;
        for (CivicJob.Kind kind : CivicJob.Kind.values()) {
            GatherResource resource = switch (kind) {
                case WOOD -> GatherResource.WOOD;
                case ORE -> GatherResource.ORE;
                case STONE -> GatherResource.STONE;
                case FARM -> GatherResource.FOOD;
            };
            if (!all && !command.option().equals(command.readOnly() ? resource.previewOption() : resource.startOption())) continue;
            var target = CivicHarvest.inspect(level, sim, city, kind, command.area());
            if (target == null) continue;
            if (command.readOnly()) {
                String label = resourceName(target.item()) + "（" + target.x() + "，" + target.z() + "）";
                lines.add(label);
                resources.add(new WorkItem(resource.id(), label));
                accepted = true;
                continue;
            }
            Reply result;
            try {
                result = kind == CivicJob.Kind.FARM
                        ? Reply.from(CivicWork.requestFarm(level, sim, city, command.area(), true))
                        : Reply.from(CivicWork.requestResult(level, sim, city, kind, command.area(), ""));
            } catch (IllegalArgumentException rejected) {
                result = Reply.refused(rejected.getMessage());
            }
            lines.add(resourceName(target.item()) + "：" + result.message());
            accepted |= result.ok();
        }
        if (command.readOnly() && (fishOnly || all) && FoodOrder.fishAvailable(level, sim, city, command.area())) {
            lines.add("活鱼");
            resources.add(new WorkItem(GatherResource.FISH.id(), "活鱼"));
            accepted = true;
        }
        if (lines.isEmpty()) return Reply.refused(city.name + (fishOnly
                ? "在所选水域没有找到可捕的活鱼。" : "在所选范围内没有找到可采集的资源。"));
        return new Reply(accepted, city.name + (command.readOnly()
                ? "找到以下采集目标。派工时还会核对道路和人手。" : "已核对采集安排。")
                + "\n" + String.join("\n", lines), "", resources);
    }

    private static String resourceName(String item) {
        return switch (item) {
            case "WOOD" -> "林木";
            case "STONE" -> "石料";
            case "COAL" -> "煤";
            case "IRON" -> "铁";
            case "DIAMOND" -> "钻石";
            default -> "熟麦";
        };
    }

    private static Reply hunt(ServerLevel level, SimControl sim, City city, Command command) {
        return switch (command.option()) {
            case "status" -> Reply.success(FoodOrder.report(sim, city));
            case "fish" -> fish(level, sim, city, command.area());
            case "sow_after" -> Reply.from(HuntFollowUp.start(level, sim, city, "farm", false));
            case "recall" -> Reply.success(FoodOrder.stopHunting(sim, city));
            case "resume" -> Reply.success(FoodOrder.resumeHunting(sim, city));
            default -> {
                CivicArea site = command.area();
                if (site != null && site.point() && site.x0() == city.x && site.z0() == city.z) site = null;
                yield Reply.success(FoodOrder.huntAt(level, sim, city, site));
            }
        };
    }

    private static Reply fish(ServerLevel level, SimControl sim, City city, CivicArea area) {
        return Reply.success(FoodOrder.fishAt(level, sim, city, area));
    }

    private static Reply work(ServerLevel level, SimControl sim, int owner, City explicit, Command command) {
        boolean scoped = explicit != null || command.area() != null;
        List<City> selected = scoped ? selectedCities(sim, owner, explicit, command.area())
                : sim.cities().stream().filter(city -> owned(city, owner)).sorted(Comparator.comparingInt(city -> city.id)).toList();
        if (scoped && selected.isEmpty()) return Reply.refused("所选范围内没有本国城市。");
        switch (command.option()) {
            case "stop_wood" -> { return setResourceWorkPaused(level, sim, selected, CivicJob.Kind.WOOD, true); }
            case "stop_ore" -> { return setResourceWorkPaused(level, sim, selected, CivicJob.Kind.ORE, true); }
            case "resume_wood" -> { return setResourceWorkPaused(level, sim, selected, CivicJob.Kind.WOOD, false); }
            case "resume_ore" -> { return setResourceWorkPaused(level, sim, selected, CivicJob.Kind.ORE, false); }
            default -> { }
        }
        boolean cityStatus = explicit != null && command.id() == 0 && command.readOnly();
        var jobs = sim.civic().jobs().stream().filter(job -> job.owner == owner && owned(sim.city(job.cityId), owner))
                .filter(job -> !scoped || selected.stream().anyMatch(city -> city.id == job.cityId))
                .filter(job -> command.id() == 0 || command.id() == job.id)
                .sorted(Comparator.comparing((CivicJob job) -> !job.active()).thenComparingInt(job -> -job.id))
                .limit(PlayerToolsNetwork.JOB_LIMIT - (cityStatus ? 1 : 0)).toList();
        if (command.id() != 0 && jobs.isEmpty()) return Reply.refused("所选本国城市没有这张工单。");
        if (!command.readOnly()) {
            CivicJob job = jobs.getFirst();
            City city = sim.city(job.cityId);
            var result = CivicWork.stopJob(level, sim, city, job.id);
            if (!result.accepted()) return Reply.refused(result.message());
            return Reply.success("「" + city.name + "」单张工单停工。" + TrialFacts.workOrderStatus(job)
                    + "本城规则允许时，居民可以另派同类工单。" + TrialFacts.resourceWorkStatus(sim, city));
        }
        var lines = new ArrayList<String>();
        var active = new ArrayList<WorkItem>();
        if (cityStatus) active.add(cityWorkStatus(sim, explicit));
        if (command.id() == 0) {
            lines.add(TrialFacts.expansionStatus(sim, owner));
            lines.add((scoped ? "所选范围内" : "全国") + "有 " + selected.size() + " 座本国城市。");
            for (City city : selected) lines.add("「" + city.name + "」" + TrialFacts.resourceWorkStatus(sim, city));
        }
        if (jobs.isEmpty()) lines.add("没有已登记的工单。");
        for (CivicJob job : jobs) {
            String label = "「" + sim.city(job.cityId).name + "」" + TrialFacts.workOrderStatus(job);
            lines.add(label);
            if (job.active() && !job.stopAfterDelivery) active.add(new WorkItem(job.id, label));
        }
        String summary = cityStatus ? TrialFacts.query(level, sim, explicit, -1, -1, "work")
                : String.join("\n", lines);
        return new Reply(true, summary, "", active);
    }

    private static WorkItem cityWorkStatus(SimControl sim, City city) {
        var flags = new ArrayList<String>();
        var town = sim.civic().town(city.id);
        if (town != null && town.owner == city.polityId && town.relief) flags.add("relief");
        if (FoodOrder.hunting(sim, city)) flags.add("hunt");
        if (sim.polity(city.polityId).expansionPaused) flags.add("expansion_paused");
        if (TrialFacts.resourceWorkPaused(sim, city, CivicJob.Kind.WOOD)) flags.add("wood_paused");
        if (TrialFacts.resourceWorkPaused(sim, city, CivicJob.Kind.ORE)) flags.add("ore_paused");
        if (FoodOrder.huntingPaused(sim, city)) flags.add("hunt_paused");
        return new WorkItem(0, "city:" + String.join(",", flags));
    }

    private static Reply setResourceWorkPaused(ServerLevel level, SimControl sim, List<City> selected, CivicJob.Kind kind, boolean paused) {
        if (!sim.usesPhysicalFood()) return Reply.refused("当前对局未启用实物采集工单。");
        boolean ore = kind == CivicJob.Kind.ORE;
        String restriction = ore ? "停采" : "停伐";
        var lines = new ArrayList<String>();
        lines.add("已在所选 " + selected.size() + " 座城市" + (paused ? "执行" : "解除") + restriction + "禁令。"
                + (paused ? "暂停自行派发该类工单，仍可手动派单。" : "符合条件时，居民可自行派出新工单。"));
        for (City city : selected) {
            if (paused || TrialFacts.resourceWorkPaused(sim, city, kind)) {
                var town = sim.civic().manage(city);
                if (ore) town.stopOre = paused;
                else town.stopWood = paused;
            }
            lines.add("「" + city.name + "」" + (paused ? CivicWork.stop(level, sim, city, kind, false) : TrialFacts.resourceWorkStatus(sim, city)));
            var town = sim.civic().town(city.id);
            if (!paused && ore && town != null && !town.industry) lines.add("「" + city.name + "」工业发展仍暂停。");
        }
        return Reply.success(String.join("\n", lines));
    }

    private static Reply expand(SimControl sim, int owner, City explicit, Command command, Previews previews, String token) {
        if (command.option().equals("status")) return Reply.success(TrialFacts.expansionStatus(sim, owner));
        if (command.option().equals("hold") || command.option().equals("resume")) {
            sim.polity(owner).expansionPaused = command.option().equals("hold");
            return Reply.success(TrialFacts.expansionStatus(sim, owner));
        }
        if (command.readOnly()) {
            var area = command.area();
            ColonySurvey survey = null;
            for (City city : siteSources(sim, owner, explicit, area)) {
                var current = area == null ? sim.surveyColonyCandidates(owner, city.id, ColonySurvey.Preference.ANY)
                        : sim.surveyColonyArea(owner, city.id, area.x0(), area.z0(), area.x1(), area.z1());
                if (survey == null || !current.candidates().isEmpty()) survey = current;
                if (!current.candidates().isEmpty()) break;
            }
            if (survey == null) return Reply.refused("本国没有可以派出开拓队的城市。");
            if (survey.candidates().isEmpty()) return Reply.refused(survey.reason());
            var candidate = survey.candidates().getFirst();
            String text = "确认后从「" + candidate.cityName() + "」派往第一处候选：\n"
                    + String.join("\n", survey.candidates().stream().map(PlayerToolService::describeColony).toList());
            var landing = candidate.landing();
            var info = new PreviewInfo("建城 " + landing.x() + "," + landing.z() + " · " + candidate.cityName(),
                    List.of(new Cost("population", candidate.migrants()), new Cost("food", candidate.food()),
                            new Cost("escort", candidate.escort())));
            return Reply.approved(text, previews.remember(command, candidate), info);
        }
        var approved = previews.consume(command, token, ColonySurvey.Candidate.class);
        int x = approved.landing().x(), z = approved.landing().z();
        var current = sim.surveyColonyArea(owner, approved.cityId(), x, z, x, z);
        if (current.candidates().isEmpty()) return Reply.refused(current.reason());
        if (!approved.equals(current.candidates().getFirst())) {
            return Reply.refused("落点、陆路或派遣条件已变，请重新勘察和确认。");
        }
        var result = sim.orderExactColony(owner, approved.cityId(), x, z);
        if (!result.success()) return Reply.refused(result.reason());
        return Reply.success("「" + result.sourceCityName() + "」已派开拓队 #" + result.armyId() + " 前往（"
                + result.x() + "，" + result.z() + "），迁民 " + result.population() + " 人，携粮 " + result.food() + " 份。");
    }

    private static String describeColony(ColonySurvey.Candidate candidate) {
        return "（" + candidate.landing().x() + "，" + candidate.landing().z() + "）陆路 " + candidate.steps()
                + " 格，迁民 " + candidate.migrants() + "，携粮 " + candidate.food() + "，护卫 " + candidate.escort() + "。";
    }

    private static Reply mine(ServerLevel level, SimControl sim, int owner, City explicit, Command command, Previews previews,
                              String token) {
        if (command.option().equals("status")) {
            var area = command.area();
            City city = cityFor(sim, owner, explicit, area);
            return Reply.success(TrialFacts.query(level, sim, city, area == null ? -1 : area.x0(),
                    area == null ? -1 : area.z0(), "mine"));
        }
        if (!sim.usesPhysicalFood()) return Reply.refused("当前对局未启用实物施工工单。");
        int x = command.area().x0(), z = command.area().z0();
        if (command.readOnly()) {
            String reason = null;
            for (City city : siteSources(sim, owner, explicit, command.area())) {
                var site = MineSurvey.inspect(level, sim, city, x, z, true);
                if (!site.ok()) {
                    if (reason == null) reason = site.message();
                    continue;
                }
                String text = TrialFacts.query(level, sim, city, x, z, "build_mine");
                var info = new PreviewInfo("建矿 " + x + "," + z + " · " + city.name,
                        List.of(new Cost("wood", MineWorks.WOOD_COST), new Cost("stone", MineWorks.STONE_COST)));
                return Reply.approved(text, previews.remember(command, MinePlacement.of(city, site)), info);
            }
            return Reply.refused(reason == null ? "本国没有可以施工的城市。" : reason);
        }
        var approved = previews.consume(command, token, MinePlacement.class);
        City city = requireCity(sim, owner, approved.cityId());
        var site = MineSurvey.inspect(level, sim, city, x, z, true);
        if (!site.ok()) return Reply.refused(site.message());
        if (!approved.equals(MinePlacement.of(city, site))) return Reply.refused("矿场位置或工棚朝向已变，请重新勘察。");
        return Reply.from(MineWorks.request(level, sim, city, x, z));
    }

    private static Reply war(SimControl sim, int owner, City explicit, Command command, Previews previews, String token) {
        if (command.readOnly() || command.option().equals("launch")) return attack(sim, owner, command, previews, token);
        if (command.option().equals("defend")) {
            if (sim.wars().stream().noneMatch(war -> war.polityA() == owner || war.polityB() == owner)) {
                return Reply.refused("本国当前未正式交战。");
            }
            sim.setCityPolicy(explicit.id, CityPolicy.DEFEND);
            return Reply.success("「" + explicit.name + "」已设为守城。自动调兵会跳过本城，自卫照常。");
        }
        int target = command.id();
        if (target == 0 && command.area().point()) {
            City city = cityAt(sim, command.area());
            target = city == null ? 0 : city.polityId;
        } else if (target == 0) {
            var targets = sim.cities().stream().filter(city -> city.population > 0 && city.polityId != owner
                    && command.area().contains(city.x, city.z)).map(city -> city.polityId).distinct().limit(2).toList();
            if (targets.size() == 1) target = targets.getFirst();
        }
        if (target <= 0 || target == owner || sim.polity(target) == null || sim.polity(target).cityIds.isEmpty()) {
            return Reply.refused("请在地图上选中一个仍有城市的对方王国。");
        }
        if (command.option().equals("declare")) {
            var result = WarCounsel.declareFromMap(sim, owner, target);
            return new Reply(result.ok(), result.message(), "");
        }
        MailType type = command.option().equals("betray") ? MailType.BETRAY : MailType.DECLARE_WAR;
        var result = sim.sendMail(owner, target, type, "");
        return new Reply(result.ok(), result.message(), "");
    }

    private static Reply attack(SimControl sim, int owner, Command command, Previews previews, String token) {
        var approved = command.readOnly() ? null : previews.consume(command, token, AttackPlacement.class);
        int enemy = command.id();
        var point = command.area();
        var targets = sim.cities().stream().filter(city -> owned(city, enemy) && city.x == point.x0() && city.z == point.z0())
                .limit(2).toList();
        if (targets.size() != 1) return Reply.refused("请重新选中对方王国的一座明确城市。");
        City target = targets.getFirst();
        var planned = sim.previewPolityAttack(owner, enemy, target.id, command.cityId());
        if (!planned.success()) return Reply.refused(planned.reason());
        var current = AttackPlacement.of(sim, planned);
        if (command.readOnly()) {
            String summary = "从「" + planned.sourceCityName() + "」出兵前往「" + planned.targetCityName() + "」";
            String text = summary + "，派出 " + planned.strength() + " 人，路程 " + planned.distance() + " 格。";
            return Reply.approved(text, previews.remember(command, current),
                    new PreviewInfo(summary, List.of(new Cost("troops", planned.strength()))));
        }
        if (!current.equals(approved)) return Reply.refused("目标城、出发城或可派兵力已变，请重新预览出兵。");
        var result = sim.orderPolityAttack(owner, enemy, target.id, command.cityId());
        if (!result.success()) return Reply.refused(result.reason());
        return Reply.success("「" + result.sourceCityName() + "」已派出 " + result.strength() + " 人前往「"
                + result.targetCityName() + "」。");
    }
}
