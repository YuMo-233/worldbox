package com.yumo233.worldbox.advisor;

import static com.yumo233.worldbox.entity.CivicWork.Result.accepted;
import static com.yumo233.worldbox.entity.CivicWork.Result.blocked;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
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
    private static final Pattern SEQUENCE_JOIN = Pattern.compile("[，,。；;\\s]*(?:(?:然后|接着|随后)(?:再)?|再)[，,\\s]*");
    private static final String DELIVERY_GAP = "[，,。；;\\s]*";
    private static final String WAIT_FOR = "(?:(?:那就|请|先)" + DELIVERY_GAP + ")?等(?:待|到)?\\s*";
    private static final String HUNTER_CITY = "(?:(?:本城|此城|这座城)的)?";
    private static final String HUNTER = HUNTER_CITY + "(?:(?:已经|已)?(?:出发|在外|出城|在路上)的)?(?:猎人|猎队)";
    private static final String EXISTING_HUNTER = "(?:" + HUNTER + "|" + HUNTER_CITY
            + "(?:已经|已)?派人(?:去)?打猎的(?:猎人|猎队))";
    private static final String GAME_CARGO = "(?:猎获|猎物|肉|粮食?|食物|口粮)";
    private static final String DELIVER_GAME = "(?:(?:回|返)城(?:并)?(?:后)?)?(?:(?:送回|带回|运回|交回|交|上交)"
            + "(?:完|了)?" + GAME_CARGO + "(?:回来|到城里|回城|入库)?|把" + GAME_CARGO
            + "(?:交|送|运|带)(?:(?:回|到|进|入)(?:粮仓|仓库|仓里|城里|库房)|回来入库)|"
            + GAME_CARGO + "(?:进仓|入库|(?:送|运|带|交)(?:回|到|进)(?:粮仓|仓库|仓里|库房)))";
    private static final String COMPLETED_DELIVERY = DELIVER_GAME + "(?:之后|以后|后|了)?";
    private static final String AFTER_DELIVERY = DELIVERY_GAP + "(?:再|才)[，,\\s]*(?<next>.+)";
    private static final Pattern EXISTING_HUNT_DELIVERY = Pattern.compile(
            "\\s*(?<wait>(?:(?:" + WAIT_FOR + ")?" + EXISTING_HUNTER + "|" + WAIT_FOR + ")"
                    + COMPLETED_DELIVERY + ")"
                    + AFTER_DELIVERY, Pattern.DOTALL);
    private static final Pattern ORDER_THEN_DELIVERY = Pattern.compile(
            "\\s*(?<hunt>.+?)" + DELIVERY_GAP + "(?:(?:再|然后|接着)" + DELIVERY_GAP + ")?(?:" + WAIT_FOR + ")?"
                    + "(?:" + HUNTER + "|他们?|这批猎人|这队猎人)?" + COMPLETED_DELIVERY + AFTER_DELIVERY, Pattern.DOTALL);
    private static final Pattern IMPLICIT_HUNT_DELIVERY = Pattern.compile(
            "\\s*" + WAIT_FOR + "(?<hunt>(?:先|去|先去)?(?:打(?:点|些|一趟|一次|一下)?猎|狩猎|出猎))"
                    + COMPLETED_DELIVERY + AFTER_DELIVERY, Pattern.DOTALL);
    private static final Pattern OTHER_SEQUENCE_TRIGGER = Pattern.compile(
            "(?:等|待|完|好|结束|完成|成功|回来|回城|入库|交回|送回|带回|" + COMPLETED_DELIVERY + ")" + DELIVERY_GAP + "$");
    private static final Set<String> SEQUENCE_ACTIONS = Set.of("hunt", "farm", "harvest", "wood", "ore", "relief");
    private static final Pattern MULTI_CITY = Pattern.compile(
            "全国|全境|各城|每(?:一)?座城|(?:所有|全部)(?:本国)?城|[两二三四五六七八九十多2-9]座城");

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
        String source = args.get(offset);
        if (!source.equals("POINT") && !source.equals("PHOTO"))
            throw new IllegalArgumentException("请点一下要作业的地面，或拍一张对准那里的照片。");
        var a = new CivicArea(source, Integer.parseInt(args.get(offset + 1)),
                Integer.parseInt(args.get(offset + 2)), Integer.parseInt(args.get(offset + 3)),
                Integer.parseInt(args.get(offset + 4)));
        if (a.x0() < 0 || a.z0() < 0 || a.x1() >= size || a.z1() >= size)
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
        String words = args.get(3);
        var actions = parts(words);
        if (actions.isEmpty() || actions.size() > 8) return "请分开说明这次要做的事。";
        var lines = new LinkedHashSet<String>();
        var handled = new HashSet<SubAction>();
        for (var part : actions) {
            try {
                var action = part.action();
                if (action == CivicIntent.Action.CLARIFY) {
                    lines.add(part.clause());
                } else if (isExpansionOrder(action)) {
                    checkExpansionScope(sim, selected, words, site);
                    if (handled.add(new SubAction(action, 0, ""))) lines.add(expansion(sim, owner, action));
                } else {
                    var city = PlayerGoals.home(sim, owner, actions.size() == 1 ? words : part.clause(), selected);
                    if (!owned(city, owner)) {
                        lines.add("没有找到可用的本国出发城。");
                        continue;
                    }
                    String detail = switch (action) {
                        case ORE, WOOD, FARM, HARVEST -> part.clause().strip();
                        default -> "";
                    };
                    if (readOnly(action) || handled.add(new SubAction(action, city.id, detail))) {
                        checkExplicitPoint(words, site);
                        lines.add(act(level, sim, city, site, part, words).message());
                    }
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
        return executeStructured(level, sim, owner, args);
    }

    static CivicWork.Result executeStructured(ServerLevel level, SimControl sim, int owner, List<String> args) {
        var action = CivicIntent.Action.valueOf(args.get(2).toUpperCase(Locale.ROOT));
        int cityId = Integer.parseInt(args.get(3));
        var site = area(args, 5, sim.size());
        String words = args.get(4);
        if (action == CivicIntent.Action.CLARIFY || cityId < 0)
            throw new IllegalArgumentException("缺少明确的民生任务或出发城。");
        if (removedSelection(words)) return blocked("圈地功能已取消。请点一下要作业的地面，或拍一张对准那里的照片。");
        String clause = readOnly(action) ? words : authorize(action, words);
        checkExplicitPoint(words, site);
        if (isExpansionOrder(action)) {
            checkExpansionScope(sim, cityId, words, site);
            return accepted(expansion(sim, owner, action));
        }
        var city = PlayerGoals.home(sim, owner, words, cityId);
        if (!owned(city, owner)) throw new IllegalArgumentException("没有找到可用的本国出发城。");
        if (cityId > 0 && city.id != cityId || cityId == 0 && PlayerGoals.mentionsCity(sim, words))
            throw new IllegalArgumentException("这句话没有绑定到所指的城。在地图上点一下那座城，再下令。");
        return act(level, sim, city, site, new CivicIntent.Part(action, clause), words);
    }

    private static final Pattern CITY_STOP_PREFIX = Pattern.compile(
            "^(?:请)?(?:让|叫)?(?:" + PlayerGoals.CITY_REFERENCE.pattern() + ")[，,]?");

    /** 只给完整的停工祈使句放行。问句、引述、双重否定以及其它动作仍须单独校验。 */
    static boolean explicitStop(String words) {
        String text = CITY_STOP_PREFIX.matcher(words.strip()).replaceFirst("");
        return text.strip().matches("(?:请)?(?:先|暂时)?(?:别|不要|停止|暂停)(?:再)?"
                + "(?:砍树|伐木|挖矿|采矿|打猎|狩猎|出猎|(?:全国)?开拓|(?:往外)?建新城|分城|发展工业|工业(?:发展|计划)?)(?:了|吧)?[。！!]*");
    }

    // Original words grant permission for the chosen action. They do not select a different action.
    static String authorize(CivicIntent.Action action, String words) {
        if (words == null || words.isBlank() || words.length() > 256)
            throw new IllegalArgumentException("请把要办的民生任务说清楚。");
        String scopeFree = PlayerGoals.CITY_REFERENCE.matcher(words).replaceAll("");
        boolean stop = explicitStop(words);
        if (AdvisorTurn.mode(scopeFree) != AdvisorTurn.Mode.ACT && !stop)
            throw new IllegalArgumentException("这句话没有立即执行的授权，请明确下令。");
        if (!isExpansionOrder(action) && MULTI_CITY.matcher(scopeFree).find())
            throw new IllegalArgumentException("这项任务只能指定一座出发城，请分城下令。");
        if (removedSelection(scopeFree) || (!stop && RealmDirective.hasTiming(scopeFree))
                || !CivicIntent.supports(action, scopeFree, stop))
            throw new IllegalArgumentException("原话没有明确授权这项民生任务，请重新下令。");
        return words.strip();
    }

    /** 返回复核后的两段原话。仅等待已派猎人时，首段是等待条件，不能用于新派猎人。 */
    static List<String> authorizeSequence(String words, String first, String second, String after) {
        if (words == null || words.length() > 256 || first == null || second == null
                || !SEQUENCE_ACTIONS.contains(first) || !SEQUENCE_ACTIONS.contains(second) || first.equals(second)) {
            throw sequenceProblem();
        }
        String one;
        String two;
        if ("delivered".equals(after) && first.equals("hunt") && (second.equals("farm") || second.equals("harvest"))) {
            var existing = EXISTING_HUNT_DELIVERY.matcher(words);
            if (existing.matches()) {
                return List.of(existing.group("wait"),
                        authorize(CivicIntent.Action.valueOf(second.toUpperCase(Locale.ROOT)), existing.group("next")));
            }
            var delivery = IMPLICIT_HUNT_DELIVERY.matcher(words);
            if (!delivery.matches()) {
                delivery = ORDER_THEN_DELIVERY.matcher(words);
                if (!delivery.matches()) throw sequenceProblem();
            }
            one = delivery.group("hunt");
            two = delivery.group("next");
        } else if ("accepted".equals(after)) {
            var join = SEQUENCE_JOIN.matcher(words);
            if (!join.find()) throw sequenceProblem();
            one = words.substring(0, join.start());
            two = words.substring(join.end());
            if (join.find() || OTHER_SEQUENCE_TRIGGER.matcher(one).find()) throw sequenceProblem();
        } else {
            throw sequenceProblem();
        }
        return List.of(authorize(CivicIntent.Action.valueOf(first.toUpperCase(Locale.ROOT)), one),
                authorize(CivicIntent.Action.valueOf(second.toUpperCase(Locale.ROOT)), two));
    }

    private static IllegalArgumentException sequenceProblem() {
        return new IllegalArgumentException("请明确两项不同的民生任务及顺序。需要等交货时，只支持猎获入库后再耕种或收割。");
    }

    /** 与成功复核的 delivered 序列一起使用，区分既有工单和新派工。 */
    static boolean existingHuntOnly(String words) {
        return words != null && words.length() <= 256 && EXISTING_HUNT_DELIVERY.matcher(words).matches();
    }

    static List<CivicIntent.Part> parts(String words) {
        if (words == null) return List.of();
        // 城市的指代不表示动作发生在过去，也不是分隔两项任务的连接词。
        String forParsing = PlayerGoals.CITY_REFERENCE.matcher(words)
                .replaceAll(ref -> "\uE000".repeat(ref.end() - ref.start()));
        return CivicIntent.parse(forParsing).stream().map(part -> {
            int start = forParsing.indexOf(part.clause());
            return start < 0 ? part : new CivicIntent.Part(part.action(),
                    words.substring(start, start + part.clause().length()));
        }).toList();
    }

    static void checkExplicitPoint(String words, CivicArea site) {
        var match = explicitPoint(words);
        if (!match.find()) return;
        int x = pointCoordinate(match, 0);
        int z = pointCoordinate(match, 1);
        if (match.find() || site == null || !site.source().equals("POINT")
                || site.x0() != x || site.x1() != x || site.z0() != z || site.z1() != z) {
            throw new IllegalArgumentException("已绑定地点与原话坐标不符，请重新标点。");
        }
    }

    static int pointCoordinate(Matcher match, int axis) {
        return Integer.parseInt(match.group((match.group(1) == null ? 3 : 1) + axis));
    }

    static Matcher explicitPoint(String words) {
        return EXPLICIT_POINT.matcher(Normalizer.normalize(words, Normalizer.Form.NFKC).replace('−', '-'));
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

    private static void checkExpansionScope(SimControl sim, int cityId, String words, CivicArea site) {
        if (cityId != 0 || site != null || mentionsPlace(words) || PlayerGoals.mentionsCity(sim, words))
            throw new IllegalArgumentException("这项开拓开关会影响整个王国。若要调整全国，请明确说一声。");
    }

    private static String expansion(SimControl sim, int owner, CivicIntent.Action action) {
        var realm = sim.polity(owner);
        realm.expansionPaused = action == CivicIntent.Action.HOLD;
        boolean onRoad = sim.armies().stream().anyMatch(a -> a.polityId == owner && a.settling);
        return realm.expansionPaused ? "已暂停外出建城。" + (onRoad ? "在途开拓队未召回。" : "")
                : "已允许外出建城，条件合适才出发。";
    }

    static CivicWork.Result act(ServerLevel level, SimControl sim, City city, CivicArea site, CivicIntent.Part part) {
        return act(level, sim, city, site, part, part.clause());
    }

    static CivicWork.Result manual(ServerLevel level, SimControl sim, City city, int x, int z, String topic) {
        if (topic == null) return blocked("缺少可执行的民生任务。");
        var action = switch (topic) {
            case "hunt" -> CivicIntent.Action.HUNT;
            case "farm" -> CivicIntent.Action.FARM;
            case "harvest" -> CivicIntent.Action.HARVEST;
            case "wood" -> CivicIntent.Action.WOOD;
            case "ore" -> CivicIntent.Action.ORE;
            case "relief" -> CivicIntent.Action.RELIEF;
            case "stop_hunt" -> CivicIntent.Action.STOP_HUNT;
            case "stop_wood" -> CivicIntent.Action.STOP_WOOD;
            case "stop_ore" -> CivicIntent.Action.STOP_ORE;
            default -> null;
        };
        if (action == null) return blocked("手动派工不支持这项任务。");
        CivicArea site = null;
        if (x != -1 || z != -1) {
            if (action != CivicIntent.Action.ORE && action != CivicIntent.Action.WOOD)
                return blocked("这项手动任务不能按指定地点执行。");
            if (x < 0 || z < 0 || x >= sim.size() || z >= sim.size())
                return blocked("选点不在当前沙盘内，请在地图上重新标点。");
            site = new CivicArea("POINT", x, z, x, z);
        }
        return act(level, sim, city, site, new CivicIntent.Part(action, ""));
    }

    private static CivicWork.Result act(ServerLevel level, SimControl sim, City city, CivicArea site,
                                        CivicIntent.Part part, String words) {
        String placeProblem = placeProblem(sim, city.polityId, part.action(), words, site);
        if (placeProblem != null) return blocked(placeProblem);
        var book = sim.civic();
        String clause = part.clause();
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
            case EXPAND_FIELD -> blocked("扩建农田需要确认，未下令。");
            case FARM, HARVEST -> CivicWork.requestFarm(level, sim, city, site, part.action() == CivicIntent.Action.HARVEST);
            case ORE, WOOD -> CivicWork.requestResult(level, sim, city,
                    part.action() == CivicIntent.Action.ORE ? Kind.ORE : Kind.WOOD, site, clause);
            default -> throw new IllegalArgumentException("还缺少可执行的安排。");
        };
    }

    private static final Pattern PHOTO = Pattern.compile("照片|图片|截图|(?<!地)图[里中上内]|[这那]张图|取景|拍到|拍的");
    private static final Pattern REMOVED_SELECTION = Pattern.compile(
            "圈地|选区|拉框|拖框|(?:圈|框)(?:选|起|出|里|内|的|了|过|住|一下|[一这那][块片个])");
    private static final Pattern POINT = Pattern.compile("点击|点过|点选|我点的|我点了|我点中|所点|刚点|选中的点"
            + "|单点|单格|标点|标记点|坐标");
    private static final Pattern PLACE = Pattern.compile("[这那](?:里|儿|边|块|片|个(?:地方|位置|区域))|此处|此地|该处"
            + "|[这那](?:个点|一格|格)|选中(?:的)?地块|指定(?:地点|位置|区域)"
            + "|(?:去|在|往|到).{0,6}(?:[东西南北](?:边|面|侧|部)|河边|山脚)");

    static boolean removedSelection(String words) {
        return REMOVED_SELECTION.matcher(words).find();
    }

    static boolean mentionsPlace(String words) {
        String text = PlayerGoals.CITY_REFERENCE.matcher(words).replaceAll("");
        return mentionsPhoto(text) || removedSelection(text) || POINT.matcher(text).find()
                || PLACE.matcher(text).find() || explicitPoint(text).find();
    }

    private static String placeProblem(SimControl sim, int owner, CivicIntent.Action action, String words, CivicArea site) {
        if (readOnly(action) && site == null) return null;
        if ((site != null && !site.point()) || removedSelection(words))
            return "圈地功能已取消。请点一下要作业的地面，或拍一张对准那里的照片。";
        boolean requested = mentionsPlace(words);
        if (!usesArea(action) && (site != null || requested))
            return "这项任务不能按指定地点执行。请重新说明要办的事。";
        if (site == null) return requested ? "还没有确定目标，请在地图上点一下具体位置，或附上照片。" : null;
        if (mentionsPhoto(words) && !site.source().equals("PHOTO"))
            return "请附上对准目标地面的照片。";
        if (POINT.matcher(PlayerGoals.CITY_REFERENCE.matcher(words).replaceAll("")).find() && !site.source().equals("POINT"))
            return "请在地图上点一下要作业的地面。";
        if (sim.foreignProtected(owner, site.x0(), site.z0())) return "该地点在别国保护范围内，未下令。";
        return null;
    }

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
