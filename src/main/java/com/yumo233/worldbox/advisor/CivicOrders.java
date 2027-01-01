package com.yumo233.worldbox.advisor;

import static com.yumo233.worldbox.entity.CivicWork.Result.accepted;
import static com.yumo233.worldbox.entity.CivicWork.Result.blocked;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import com.yumo233.worldbox.entity.CivicFarms;
import com.yumo233.worldbox.entity.CivicWork;
import com.yumo233.worldbox.entity.FoodOrder;
import com.yumo233.worldbox.sim.*;
import com.yumo233.worldbox.sim.CivicJob.Kind;
import net.minecraft.server.level.ServerLevel;

/** 点位取自玩家发送时的选择，动作和权限只由服务器裁定。 */
final class CivicOrders {
    static final String KIND = "civic_orders_v1";
    static final String STRUCTURED_KIND = "civic_structured_v1";
    private static final String POINT_PAIR = "(-?[0-9]+)\\s*[,、]\\s*(-?[0-9]+)";
    private static final Pattern EXPLICIT_POINT = Pattern.compile(
            "\\(\\s*" + POINT_PAIR + "\\s*\\)|(?:坐标|标点)\\s*:?\\s*" + POINT_PAIR + "(?![0-9])");

    private CivicOrders() {}

    static List<String> pack(int round, int owner, int city, String words, CivicArea site) {
        var args = new ArrayList<>(List.of(Integer.toString(round), Integer.toString(owner),
                Integer.toString(city), words));
        appendArea(args, site);
        return args;
    }

    static List<String> packStructured(int round, int owner, int city, String action, String words, CivicArea site) {
        var args = new ArrayList<>(List.of(Integer.toString(round), Integer.toString(owner),
                action, Integer.toString(city), words));
        appendArea(args, site);
        return args;
    }

    private static void appendArea(List<String> args, CivicArea site) {
        if (site != null) args.addAll(List.of(site.source(), Integer.toString(site.x0()),
                Integer.toString(site.z0()), Integer.toString(site.x1()), Integer.toString(site.z1())));
    }

    private static CivicArea area(List<String> args, int offset, int size) {
        if (args.size() == offset) return null;
        var a = new CivicArea(args.get(offset), Integer.parseInt(args.get(offset + 1)),
                Integer.parseInt(args.get(offset + 2)), Integer.parseInt(args.get(offset + 3)),
                Integer.parseInt(args.get(offset + 4)));
        if (a.source().equals("NEAR") || a.x0() < 0 || a.z0() < 0 || a.x1() >= size || a.z1() >= size)
            throw new IllegalArgumentException("选点不在当前沙盘内，请在地图上重新标点。");
        return a;
    }

    private static void checkScope(ServerLevel level, SimControl sim, int owner, int round, List<String> args, int size) {
        if (!sim.usesPhysicalFood() || level == null || sim.ending() != null || sim.polity(owner) == null
                || args.size() != size && args.size() != size + 5 || !args.get(0).equals(Integer.toString(round))
                || !args.get(1).equals(Integer.toString(owner))) {
            throw new IllegalArgumentException("对局已变化，未下令。");
        }
    }

    private record SubAction(CivicIntent.Action action, int city, String clause) {}

    static String run(ServerLevel level, SimControl sim, int owner, int round, List<String> args) {
        checkScope(level, sim, owner, round, args, 4);
        int selected = Integer.parseInt(args.get(2));
        var site = area(args, 4, sim.size());
        var actions = CivicIntent.parse(args.get(3));
        if (actions.isEmpty() || actions.size() > 8) return "请分开说明这次要做的事。";
        var lines = new LinkedHashSet<String>();
        var handled = new HashSet<SubAction>();
        for (var part : actions) {
            try {
                var action = part.action();
                if (action == CivicIntent.Action.CLARIFY) {
                    lines.add(part.clause());
                } else if (isExpansionOrder(action)) {
                    if (handled.add(new SubAction(action, 0, ""))) lines.add(expansion(sim, owner, action));
                } else {
                    var city = PlayerGoals.home(sim, owner, part.clause(), selected);
                    if (!owned(city, owner)) {
                        lines.add("没有找到可用的本国出发城。");
                        continue;
                    }
                    String detail = switch (action) {
                        case ORE, WOOD, FARM, HARVEST -> part.clause().strip();
                        default -> "";
                    };
                    if (readOnly(action) || handled.add(new SubAction(action, city.id, detail)))
                        lines.add(act(level, sim, city, site, part).message());
                }
            } catch (IllegalArgumentException e) {
                lines.add(e.getMessage());
            }
        }
        return String.join("\n", lines);
    }

    /** Executes only the bound action, city and area carried by the structured request. */
    static CivicWork.Result runStructured(ServerLevel level, SimControl sim, int owner, int round, List<String> args) {
        checkScope(level, sim, owner, round, args, 5);
        var action = CivicIntent.Action.valueOf(args.get(2).toUpperCase(Locale.ROOT));
        int cityId = Integer.parseInt(args.get(3));
        var site = area(args, 5, sim.size());
        String words = args.get(4);
        if (action == CivicIntent.Action.CLARIFY || cityId < 0)
            throw new IllegalArgumentException("缺少明确的民生任务或出发城。");
        String clause = readOnly(action) ? words : authorize(action, words);
        checkExplicitPoint(clause, site);
        if (isExpansionOrder(action)) {
            if (site != null || cityId > 0 && !owned(sim.city(cityId), owner))
                throw new IllegalArgumentException("外出建城的安排适用于本国，请核对目标。");
            return accepted(expansion(sim, owner, action));
        }
        if (site != null && !usesArea(action))
            throw new IllegalArgumentException("这项任务不能使用指定地块，请重新下令。");
        var realm = sim.polity(owner);
        if (cityId == 0 && realm.cityIds.size() == 1) cityId = realm.cityIds.iterator().next();
        City city = sim.city(cityId);
        if (!owned(city, owner)) throw new IllegalArgumentException("没有找到可用的本国出发城。");
        if (PlayerGoals.home(sim, owner, clause, cityId).id != cityId)
            throw new IllegalArgumentException("原话所指的城市和已绑定的出发城不符。");
        return act(level, sim, city, site, new CivicIntent.Part(action, clause));
    }

    /** 只给完整的停工祈使句放行。问句、引述、双重否定以及其它动作仍须单独校验。 */
    static boolean explicitStop(String words) {
        return words.strip().matches("(?:请)?(?:先|暂时)?(?:别|不要|停止|暂停)(?:再)?"
                + "(?:砍树|伐木|挖矿|采矿|打猎|狩猎|出猎|开拓|建新城|分城|发展工业)(?:了|吧)?[。！!]*");
    }

    // Original words grant permission for the chosen action. They do not select a different action.
    static String authorize(CivicIntent.Action action, String words) {
        if (AdvisorTurn.mode(words) != AdvisorTurn.Mode.ACT && !explicitStop(words))
            throw new IllegalArgumentException("这句话没有立即执行的授权，请明确下令。");
        var matches = CivicIntent.parse(words).stream().filter(part -> part.action() == action).toList();
        if (matches.size() != 1) throw new IllegalArgumentException("原话没有明确授权这项民生任务，请重新下令。");
        return matches.getFirst().clause();
    }

    static void checkExplicitPoint(String words, CivicArea site) {
        String text = Normalizer.normalize(words, Normalizer.Form.NFKC).replace('−', '-');
        var match = EXPLICIT_POINT.matcher(text);
        if (!match.find()) return;
        int offset = match.group(1) == null ? 3 : 1;
        int x = Integer.parseInt(match.group(offset));
        int z = Integer.parseInt(match.group(offset + 1));
        if (match.find() || site == null || !site.source().equals("POINT")
                || site.x0() != x || site.x1() != x || site.z0() != z || site.z1() != z) {
            throw new IllegalArgumentException("已绑定地点与原话坐标不符，请重新标点。");
        }
    }

    private static boolean owned(City city, int owner) {
        return city != null && city.polityId == owner && city.population > 0;
    }

    private static boolean readOnly(CivicIntent.Action action) {
        return switch (action) {
            case STATUS, ADVICE, HUNT_REPORT -> true;
            default -> false;
        };
    }

    private static boolean usesArea(CivicIntent.Action action) {
        return switch (action) {
            case ORE, WOOD, FARM, HARVEST, EXPAND_FIELD -> true;
            default -> false;
        };
    }

    private static boolean isExpansionOrder(CivicIntent.Action action) {
        return action == CivicIntent.Action.HOLD || action == CivicIntent.Action.RESUME;
    }

    private static String expansion(SimControl sim, int owner, CivicIntent.Action action) {
        var realm = sim.polity(owner);
        realm.expansionPaused = action == CivicIntent.Action.HOLD;
        boolean onRoad = sim.armies().stream().anyMatch(a -> a.polityId == owner && a.settling);
        return realm.expansionPaused ? "已暂停外出建城。" + (onRoad ? "在途开拓队未召回。" : "")
                : "已允许外出建城，条件合适才出发。";
    }

    static CivicWork.Result act(ServerLevel level, SimControl sim, City city, CivicArea site, CivicIntent.Part part) {
        var book = sim.civic();
        String clause = part.clause();
        if (usesArea(part.action()) && site == null && (mentionsPhoto(clause)
                || clause.matches(".*(?:那片|这片|这里|那儿|那个地方|这个地方|我点的|点选|点击|圈选|标点|选中地块|坐标).*")))
            return blocked("还没有确定目标，请点选具体位置或附上照片。");
        return switch (part.action()) {
            case STATUS, ADVICE -> accepted(report(level, sim, city, clause, part.action() == CivicIntent.Action.ADVICE));
            case HUNT_REPORT -> accepted(FoodOrder.report(sim, city));
            case INDUSTRY, RESUME_INDUSTRY -> {
                var town = book.manage(city);
                town.industry = true;
                town.stopOre = false;
                yield accepted(city.name + "会持续安排煤铁开采，粮食紧张时先保口粮。");
            }
            case STOP_INDUSTRY -> {
                book.manage(city).industry = false;
                yield accepted("已暂停工业发展。" + CivicWork.stop(level, sim, city, Kind.ORE, true));
            }
            case STOP_ORE, STOP_WOOD -> {
                boolean ore = part.action() == CivicIntent.Action.STOP_ORE;
                var town = book.manage(city);
                if (ore) town.stopOre = true; else town.stopWood = true;
                yield accepted(CivicWork.stop(level, sim, city, ore ? Kind.ORE : Kind.WOOD, false));
            }
            case STOP_HUNT -> {
                book.manage(city).stopHunt = true;
                yield accepted(FoodOrder.recall(sim, city));
            }
            case HUNT -> {
                book.manage(city).stopHunt = false;
                yield accepted(FoodOrder.run(level, sim, city, "hunt"));
            }
            case RELIEF -> CivicWork.requestFoodResult(level, sim, city, true);
            case EXPAND_FIELD -> {
                if (site != null) yield blocked("指定地块不能自动改作农田，请说明是否允许在城边另选水源。");
                book.manage(city);
                yield CivicFarms.expandResult(level, sim, city);
            }
            case FARM, HARVEST -> CivicWork.requestResult(level, sim, city, Kind.FARM, site, clause);
            case ORE, WOOD -> CivicWork.requestResult(level, sim, city,
                    part.action() == CivicIntent.Action.ORE ? Kind.ORE : Kind.WOOD, site, clause);
            default -> throw new IllegalArgumentException("还缺少可执行的安排。");
        };
    }

    private static final Pattern PHOTO = Pattern.compile("照片|图片|截图|(?<!地)图[里中上内]|[这那]张图|取景|拍到|拍的");

    static boolean mentionsPhoto(String text) {
        return PHOTO.matcher(text).find();
    }

    private static String report(ServerLevel level, SimControl sim, City city, String question, boolean advice) {
        var t = sim.civic().town(city.id);
        var result = new StringBuilder(city.name).append("存粮 ").append(AdvisorContext.foodAmount(city.food))
                .append("，木材 ").append(city.wood).append("，煤 ").append(city.coal).append("，铁 ").append(city.iron)
                .append("。 ").append(sim.polity(city.polityId).expansionPaused ? "已暂停外出建城。" : "允许外出建城。");
        if (t != null && t.owner == city.polityId) {
            if (t.industry) result.append(t.stopOre ? "工业采矿已叫停。" : t.conserve ? "暂缓工业采矿，优先保粮。" : "工业发展中。");
            result.append("累计交回煤 ").append(t.coal).append("、铁 ").append(t.iron).append("、钻石 ").append(t.diamond)
                    .append("、木材 ").append(t.wood).append("、粮食 ").append((long) t.grain + t.game).append("。");
            if (!t.issue.isBlank()) result.append(t.issue);
            var recent = sim.civic().jobs().stream().filter(j -> j.owner == city.polityId && j.cityId == city.id)
                    .sorted(java.util.Comparator.comparing((CivicJob j) -> !j.active()).thenComparing(j -> j.automatic)
                            .thenComparingInt(j -> -j.id)).limit(3).toList();
            for (var job : recent) result.append("\n").append(CivicWork.describe(job));
        }
        if (question.matches(".*(?:猎人|打猎|出猎|猎获).*")) result.append(FoodOrder.report(sim, city));
        if (advice || question.matches(".*(?:攒粮|救荒|种田|收麦|怎么|农田).*")) {
            result.append("\n").append(CivicFarms.status(level, city));
            if (PlayerGoals.mentionsWood(question)) result.append("伐木只能补充木材，不能直接补粮。");
            if (FoodOrder.hunting(sim, city)) result.append(FoodOrder.report(sim, city));
            result.append("本次只查情况，未派人。");
        }
        return result.toString();
    }
}
