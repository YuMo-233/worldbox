package com.yumo233.worldbox.advisor;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.order.ArmyOrderMode;
import com.yumo233.worldbox.order.FieldOrders;
import com.yumo233.worldbox.order.OrderOutcome;
import com.yumo233.worldbox.order.PlanGate;
import com.yumo233.worldbox.sim.CityPolicy;

/** 只把原话和本轮冻结数据都能证实的单项意图交给已有确认流程。 */
final class TrialActions {
    private static final String PREFIX = "(?:(?:请|麻烦你?|帮我|替我|现在|马上|立刻|先)\\s*)*";
    private static final String CITY_REF = TrialFocus.CITY;
    private static final String POLITY_REF = "(?:这|那)(?:个)?(?:王国|国家|国)|(?:所选|选中(?:的)?)(?:王国|国家)|对方";
    private static final String POINT_REF = "这里|这儿|此处|此地|那里|那儿|这块地|这片地|这个点|这个标点|标点|地图标记|标记点|我点的(?:地方|地块|位置)|(?:照片|图)(?:里|中)(?:的(?:点|位置))?";
    private static final String PAIR = "-?[0-9]+\\s*[,、]\\s*-?[0-9]+";
    private static final String SITE = "(?:" + POINT_REF + "|\\(\\s*" + PAIR + "\\s*\\)|(?:坐标|标点)\\s*:?\\s*" + PAIR + ")";
    private static final String FOUND = "(?:建(?:立)?(?:一个|一座|个|座)?(?:新城|分城|城市|城)|派(?:出)?开拓队|开拓新城|定居|殖民|立城)";
    private static final Pattern SETTLE = Pattern.compile(PREFIX + "(?:(?:在|到|去)?\\s*" + SITE + "\\s*" + FOUND
            + "|" + FOUND + "\\s*(?:到|去|在|前往)?\\s*" + SITE + "(?:\\s*建城)?)");
    private static final Pattern AUTO_SETTLE = Pattern.compile(PREFIX
            + "(?:(?:去|到|在|换到|另找)(?:个|一个)?(?:别处|(?:别的|其他|另一个|另外的|新的|合适的)(?:地方|位置|地块))"
            + "(?:[,、]\\s*|\\s*))?(?:再|另|另外)?\\s*" + FOUND);
    private static final String MINE_SITE = "(?:" + SITE
            + "|那(?:边|块地|个地方|个位置|个点)?|这(?:边|块地|个地方|个位置)|该处)";
    private static final String BUILD_MINE = "(?:建造|建设|修建|新建|搭建|建|修|造|盖)(?:一个|一座|个|座)?"
            + "(?:采矿场|矿场|矿井|采矿(?:建筑|设施)|(?:建筑|设施)(?:来|去|用来|用于|方便)(?:采矿|挖矿))";
    private static final Pattern MINE = Pattern.compile(PREFIX
            + "(?:(?:就)?(?:在|到|去)?\\s*(?<before>" + MINE_SITE + ")\\s*" + BUILD_MINE
            + "|" + BUILD_MINE + "(?:\\s*(?:在|到|去)(?<after>" + MINE_SITE + "))?)");
    private static final Pattern POLICY = Pattern.compile(PREFIX + "(?:把|将|给|让|命令)?\\s*(?<target>.*?)\\s*"
            + "(?:(?:的)?(?:城策|政策)\\s*)?(?:(?:从|由)(?:征兵|扩张|守城|发展))?"
            + "(?:(?:改|设|调)(?:成|为|到)?|切换(?:到|为))?\\s*(?<policy>征兵|扩张|守城|发展)");
    private static final Pattern DEFEND = Pattern.compile(PREFIX
            + "(?:(?:让(?:大家|居民|所有人))?留在(?:城里|城内|家里)[,、]?)?把城守(?:住|好)");
    private static final String ATTACK = "(?:攻打|进攻|攻击|攻占|收复|打)";
    private static final Pattern REALM_ATTACK = Pattern.compile(PREFIX + ATTACK + "\\s*(.+)");
    private static final Pattern ARMY_CITY = Pattern.compile(PREFIX
            + "(?:(?:命令|让|派|叫|把|将)\\s*)?"
            + "(?<army>第\\s*[0-9零〇一二两三四五六七八九十百千]+\\s*军(?:队|团)?|(?:军队|部队)\\s*#?\\s*[0-9零〇一二两三四五六七八九十百千]+|这支(?:军队|部队)|选中(?:的)?(?:军队|部队))"
            + "\\s*(?:先\\s*)?(?<verb>" + ATTACK + "|增援|支援|回援|改道(?:去|到|前往)?|改去|调往|前往|去)\\s*(?<city>.+)");
    private static final String LETTER = "(?:信件?|国书)\\s*#\\s*[0-9]+|#\\s*[0-9]+\\s*号(?:信件?|国书)";
    private static final Pattern REPLY = Pattern.compile(PREFIX + "(?<verb>接受|同意|拒绝|驳回|反提)\\s*(?<mail>"
            + LETTER + ")(?:[,、]\\s*(?:改为|改提|提出)?\\s*(?<proposal>结盟|求和|要求称臣))?");
    private static final Pattern DIPLOMACY = Pattern.compile(PREFIX
            + "(?<direction>向|跟|和|与|对|给|要求|请|让)\\s*(?<target>.+?)\\s*(?:发(?:送)?(?:一封)?(?:信|国书)?\\s*)?"
            + "(?<verb>结盟(?:请求|邀请|信)?|称臣|臣服|成为(?:我们的)?附庸|求和(?:信)?|威胁(?:信)?|宣战(?:书)?|背叛)");

    private static final Pattern DIRECT_DIPLOMACY = Pattern.compile(PREFIX
            + "(?<verb>背叛|威胁)\\s*(?<target>.+)");

    private TrialActions() {}

    static PlanConfirm.Stashed plan(AdvisorDispatch.Turn turn, String words, FunctionIntentBinding.Bound action) {
        SimSnapshot snapshot = requireKingdom(turn);
        if (action == null || FunctionIntentBinding.bind(action.intent(), words, turn.binding())
                .filter(action::equals).isEmpty()) {
            throw new IllegalArgumentException("无法核对原话里的目标和执行条件。");
        }
        var timing = RealmDirective.timing(words, snapshot.day());
        if (timing.day() != action.whenDay() || timing.troops() != action.whenTroops()) {
            throw new IllegalArgumentException("执行条件和发话时的日期不符。");
        }
        String order = normalize(timing.orderWords());
        if (RealmDirective.isConsultation(order)) throw unclear();
        order = order.replaceFirst("(?:一下|吧)?[。.!\\s]*$", "").strip();
        return switch (action.intent().tool()) {
            case "policy" -> policy(turn, order, action, TrialPolicyWords.parse(words));
            case "army" -> army(turn, order, action);
            case "diplomacy" -> diplomacy(turn, order, action);
            case "settle" -> settle(turn, order, action);
            default -> throw unclear();
        };
    }

    private static PlanConfirm.Stashed policy(AdvisorDispatch.Turn turn, String order, FunctionIntentBinding.Bound action,
                                              TrialPolicyWords.Order spoken) {
        order = stripAddress(order);
        SimSnapshot snapshot = turn.snapshot();
        int self = turn.scope().polityId();
        String choice = action.intent().argument("action");
        String targetType = action.intent().argument("target");
        var development = RealmDevelopment.parseTrial(order);
        if (development != null) {
            String expected = switch (development.focus()) {
                case RESEARCH -> "research";
                case POPULATION -> "population";
                case BALANCED -> "balanced";
            };
            if (timed(action) || !choice.equals(expected)) throw unclear();
            int cityId = 0;
            String targetName = "全国";
            if (development.explicitlyWholeRealm(snapshot.polity(self).name())) {
                if (!targetType.equals("local")) throw unclear();
            } else {
                var city = development.target().isEmpty() && targetType.equals("local")
                        ? localDevelopmentCity(turn) : snapshot.city(action.cityId());
                if (city == null || city.polityId() != self) throw new IllegalArgumentException("请指定一座本国城市。");
                cityId = city.id();
                if (development.target().isEmpty()) {
                    if (!targetType.matches("city|local")) throw unclear();
                } else if (!cityTarget(turn, action, development.target(), cityId)) throw unclear();
                targetName = "「" + city.name() + "」";
            }
            var args = List.of(Integer.toString(turn.scope().round()), Integer.toString(self),
                    development.focus().name(), Integer.toString(cityId));
            String title = "把" + targetName + "的发展方向调整为" + development.focus().displayName();
            return new PlanConfirm.Orders(List.of(new PlanConfirm.Orders.Spec(AiActionService.KIND_DEVELOP_REALM, args)), title);
        }
        var match = POLICY.matcher(order);
        String target;
        String namedPolicy;
        if (spoken != null) {
            target = spoken.target();
            namedPolicy = spoken.policy();
        } else if (DEFEND.matcher(order).matches()) {
            target = "";
            namedPolicy = "守城";
        } else if (match.matches()) {
            target = match.group("target").strip();
            namedPolicy = match.group("policy");
        } else throw unclear();
        String expected = switch (namedPolicy) {
            case "征兵" -> "muster";
            case "守城" -> "defend";
            case "扩张" -> "expand";
            default -> "develop";
        };
        if (!expected.equals(choice) || !cityTarget(turn, action, target, action.cityId())) throw unclear();
        CityPolicy setting = switch (expected) {
            case "muster" -> CityPolicy.MUSTER;
            case "defend" -> CityPolicy.DEFEND;
            default -> CityPolicy.EXPAND;
        };
        var city = snapshot.city(action.cityId());
        if (city == null || city.polityId() != self) throw new IllegalArgumentException("请指定一座本国城市。");
        var immediate = new PlanConfirm.SetCityPolicy(List.of(city.id()), setting, 0, 0);
        if (spoken == null) {
            RealmDirective.validateImmediatePolicy(snapshot, self, order, turn.binding().cityId(), immediate);
        } else {
            if (timed(action)) throw unclear();
            RealmDirective.validateTrialPolicyTarget(snapshot, self, target, turn.binding().cityId(), city.id());
        }
        return new PlanConfirm.SetCityPolicy(immediate.cityIds(), setting, action.whenDay(), action.whenTroops());
    }

    private static boolean cityTarget(AdvisorDispatch.Turn turn, FunctionIntentBinding.Bound action, String target, int id) {
        var city = turn.snapshot().city(id);
        if (city == null || action.cityId() != id) return false;
        boolean policy = action.intent().tool().equals("policy");
        boolean exactName = policy ? sameName(FunctionIntentBinding.cityNameText(target),
                FunctionIntentBinding.cityNameText(city.name())) : sameName(target, city.name());
        return switch (action.intent().argument("target")) {
            case "capital" -> id == turn.binding().capitalId() && target.matches("首都|都城");
            case "named_city" -> exactName;
            case "city" -> target.matches(CITY_REF) && turn.binding().cityId() == id
                    || numbered(target, "城市|城", id)
                    || policy && exactName
                    || target.isEmpty() && turn.binding().cityId() == id && turn.snapshot().cities().stream()
                            .filter(c -> c.polityId() == turn.scope().polityId()).count() == 1;
            default -> false;
        };
    }

    private static SimSnapshot.CityInfo localDevelopmentCity(AdvisorDispatch.Turn turn) {
        int selected = turn.binding().cityId();
        if (selected == 0 && turn.selectedKind() == SimSnapshot.SELECT_CITY) selected = turn.selectedId();
        if (selected != 0) return turn.snapshot().city(selected);
        var own = turn.snapshot().cities().stream().filter(city -> city.polityId() == turn.scope().polityId()).toList();
        return own.size() == 1 ? own.getFirst() : null;
    }

    private static PlanConfirm.Stashed army(AdvisorDispatch.Turn turn, String order, FunctionIntentBinding.Bound action) {
        SimSnapshot snapshot = turn.snapshot();
        int self = turn.scope().polityId();
        String verb = action.intent().argument("action");
        if (action.armyId() == 0) {
            var match = REALM_ATTACK.matcher(order);
            if (!verb.equals("attack") || timed(action) || !match.matches()) throw unclear();
            String target = match.group(1).strip();
            var city = snapshot.city(action.cityId());
            int owner = city == null ? action.polityId() : city.polityId();
            if (city == null ? !polityTarget(turn, action, target) : !cityTarget(turn, action, target, city.id())) throw unclear();
            String verified = city == null ? "攻打王国#" + owner : "攻打城#" + city.id();
            return RealmDirective.prepare(snapshot, self, verified, turn.markedSite(), turn.binding().cityId(),
                    AiActionService.KIND_POLITY_ATTACK, owner, action.cityId());
        }
        ArmyOrderMode mode = switch (verb) {
            case "hold" -> ArmyOrderMode.HOLD;
            case "retreat" -> ArmyOrderMode.RETURN_HOME;
            case "move" -> ArmyOrderMode.REINFORCE;
            case "attack" -> ArmyOrderMode.ATTACK;
            default -> throw unclear();
        };
        if (mode == ArmyOrderMode.ATTACK || mode == ArmyOrderMode.REINFORCE) {
            var match = ARMY_CITY.matcher(order);
            if (!match.matches() || match.group("verb").matches(ATTACK) != (mode == ArmyOrderMode.ATTACK)
                    || !cityTarget(turn, action, match.group("city").strip(), action.cityId())) throw unclear();
            order = match.group("army") + (mode == ArmyOrderMode.ATTACK ? "攻打城 #" : "增援城 #") + action.cityId();
        }
        var immediate = PlanConfirm.OrderArmy.prepare(snapshot, self, action.armyId(), action.cityId(), 0, 0, mode, 0);
        var explicit = FieldOrders.interpret(snapshot, self, order, turn.binding().armyId(), PlanGate.NONE);
        if (explicit == null || explicit.status() != OrderOutcome.Status.NEED_CONFIRM
                || !explicit.commands().equals(List.of(immediate.command()))) throw unclear();
        return PlanConfirm.OrderArmy.prepare(snapshot, self, immediate.armyId(), immediate.targetCityId(),
                action.whenDay(), action.whenTroops(), immediate.mode(), immediate.expectedTargetPolityId());
    }

    private static PlanConfirm.Stashed diplomacy(AdvisorDispatch.Turn turn, String order, FunctionIntentBinding.Bound action) {
        String choice = action.intent().argument("action");
        if (timed(action)) throw unclear();
        if (action.intent().argument("target").equals("mail")) {
            var reply = REPLY.matcher(order);
            if (action.mailId() <= 0 || !reply.matches()) throw unclear();
            String selected = switch (reply.group("verb")) {
                case "接受", "同意" -> "accept";
                case "拒绝", "驳回" -> "reject";
                default -> "counter";
            };
            String proposal = reply.group("proposal");
            if (!choice.equals(selected) || selected.equals("counter") != (proposal != null)
                    || Long.parseLong(reply.group("mail").replaceAll("[^0-9]", "")) != action.mailId()) throw unclear();
            AdvisorMailKind kind = proposal == null ? null : switch (proposal) {
                case "结盟" -> AdvisorMailKind.NEGOTIATE;
                case "求和" -> AdvisorMailKind.PEACE;
                default -> AdvisorMailKind.VASSAL;
            };
            return new PlanConfirm.ReplyMail(action.mailId(), choice, kind, "");
        }
        var match = DIPLOMACY.matcher(order);
        if (!match.matches()) match = DIRECT_DIPLOMACY.matcher(order);
        if (!match.matches() || action.polityId() == turn.scope().polityId()
                || !polityTarget(turn, action, match.group("target").strip())) throw unclear();
        AdvisorMailKind kind = switch (match.group("verb")) {
            case "结盟", "结盟请求", "结盟邀请", "结盟信" -> AdvisorMailKind.NEGOTIATE;
            case "称臣", "臣服", "成为附庸", "成为我们的附庸" -> AdvisorMailKind.VASSAL;
            case "求和", "求和信" -> AdvisorMailKind.PEACE;
            case "威胁", "威胁信" -> AdvisorMailKind.THREAT;
            case "宣战", "宣战书" -> AdvisorMailKind.DECLARE_WAR;
            default -> AdvisorMailKind.BETRAY;
        };
        String expected = kind == AdvisorMailKind.NEGOTIATE ? "ally" : kind.kind();
        if (!choice.equals(expected) || kind == AdvisorMailKind.VASSAL
                && !match.group("direction").matches("要求|请|让")) throw unclear();
        return new PlanConfirm.SendMail(action.polityId(), kind, "");
    }

    private static boolean polityTarget(AdvisorDispatch.Turn turn, FunctionIntentBinding.Bound action, String target) {
        var polity = turn.snapshot().polity(action.polityId());
        if (polity == null) return false;
        return switch (action.intent().argument("target")) {
            case "named_polity" -> sameName(target, polity.name());
            case "polity" -> target.matches(POLITY_REF) || numbered(target, "王国|国家|国", polity.id());
            default -> false;
        };
    }

    private static PlanConfirm.Stashed settle(AdvisorDispatch.Turn turn, String order, FunctionIntentBinding.Bound action) {
        var point = action.point();
        var area = turn.area();
        if (!"point".equals(action.intent().argument("target")) || timed(action) || !SETTLE.matcher(order).matches()
                || point == null || area == null || !area.point() || area.x0() != point.x() || area.z0() != point.z()
                || !turn.targetProblem().isBlank()) throw unclear();
        // 表达已逐项核对，照片锚点和地图标记统一使用确认计划的坐标参数。
        return RealmDirective.prepare(turn.snapshot(), turn.scope().polityId(),
                "在 (" + point.x() + "," + point.z() + ") 建城", turn.markedSite(), turn.binding().cityId(),
                AiActionService.KIND_SETTLE, point.x(), point.z());
    }

    private static boolean timed(FunctionIntentBinding.Bound action) {
        return action.whenDay() > 0 || action.whenTroops() > 0;
    }

    /** 模型已选择自主选址，只核对本轮确实没有指定落点或其他要求。 */
    static void validateAuto(AdvisorDispatch.Turn turn, String words) {
        requireKingdom(turn);
        if (turn.area() != null || turn.binding().point() != null || !turn.photos().isEmpty()
                || !turn.targetProblem().isBlank() || !AUTO_SETTLE.matcher(constructionOrder(words)).matches()) {
            throw unclear();
        }
    }

    /** 模型已选择新建矿场，只核对玩家明确要求建造及冻结的落点。 */
    static void validateMine(AdvisorDispatch.Turn turn, String words) {
        SimSnapshot snapshot = requireKingdom(turn);
        var area = turn.area();
        var point = turn.binding().point();
        var order = MINE.matcher(constructionOrder(words));
        if (!order.matches()) throw unclear();
        if (area == null || !area.point() || point == null || area.x0() != point.x() || area.z0() != point.z()
                || point.x() < 0 || point.z() < 0 || point.x() >= snapshot.size() || point.z() >= snapshot.size()
                || !turn.targetProblem().isBlank()) {
            throw new IllegalArgumentException("请点一下要建矿场的地面，或附上对准该处的照片。这次没下令。");
        }
        String site = order.group("before") == null ? order.group("after") : order.group("before");
        boolean photo = "PHOTO".equals(area.source());
        if (photo && turn.photos().isEmpty() || !photo && (site == null || CivicOrders.mentionsPhoto(site))) throw unclear();
        CivicOrders.checkExplicitPoint(words, area);
    }

    private static String constructionOrder(String words) {
        if (RealmDirective.isConsultation(words) || RealmDirective.hasTiming(words)) throw unclear();
        return stripAddress(normalize(words)).replaceFirst("^(?:我的意思是|我是说|我想|那就)\\s*[,、:]?\\s*", "")
                .replaceFirst("(?:一下|吧)?[。.!\\s]*$", "").strip();
    }

    private static String stripAddress(String order) {
        return order.replaceFirst("^军师\\s*[,、:]\\s*", "");
    }

    private static SimSnapshot requireKingdom(AdvisorDispatch.Turn turn) {
        SimSnapshot snapshot = turn.snapshot();
        if (snapshot == null || snapshot.phase() != SimSnapshot.PHASE_RUNNING || !turn.scope().canIssueOrders()
                || snapshot.polity(turn.scope().polityId()) == null) {
            throw new IllegalArgumentException("请先在这局建立自己的王国。");
        }
        return snapshot;
    }

    private static boolean numbered(String text, String noun, int id) {
        String number = "0*" + id;
        return text.matches("(?:(?:" + noun + ")\\s*#?\\s*|#\\s*)" + number
                + "|" + number + "\\s*号(?:" + noun + ")");
    }

    private static boolean sameName(String text, String name) {
        if (name.isBlank()) return false;
        String normalized = normalize(name);
        return text.equals(normalized) || text.equals("「" + normalized + "」") || text.equals("“" + normalized + "”");
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).replace('−', '-').strip();
    }

    private static IllegalArgumentException unclear() {
        return new IllegalArgumentException("请用一句话说清要做的动作和唯一目标，本轮没有下令。");
    }
}
