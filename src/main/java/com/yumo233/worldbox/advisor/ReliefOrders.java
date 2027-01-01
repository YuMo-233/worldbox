package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.entity.FoodOrder;
import com.yumo233.worldbox.entity.TimberOrder;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.regex.Pattern;

/** 先读完整句再执行。否定只约束同一件事，不能丢掉别处的限制。 */
final class ReliefOrders {
    static final String KIND = "relief_orders";
    private enum Job { HOLD, RESUME, RECALL, HUNT, RELIEF, WOOD, HUNT_REPORT, STATUS }
    private static final Pattern EXPANSION = Pattern.compile("扩张|扩城|扩建新城|分城|建.{0,7}城|开拓|往外(?:跑|迁|搬|发展)|迁居|拓荒|盖新城|新城|移民");
    private static final Pattern STOP = Pattern.compile("别|不要|不许|不准|取消|停(?:止|一停|下|了|掉)?|暂缓|禁止|缓一缓|先不|不再|不必|推迟|搁置|撤销|算了|打住|不想|不去|不用|先缓|缓缓|先放放|放一放|放缓");
    private static final Pattern GO = Pattern.compile("恢复|继续|解除|放开|重启|重新|照常|可以.{0,6}(?:扩张|扩城|开拓|建城)了");
    private static final Pattern QUESTION = Pattern.compile("[?？吗]|如何|怎么|怎么办|为什么|哪[里儿]|会不会|有没有|要不要|该不该|能不能|可不可以|是否|能否|建议|请问|告诉我|查[查一下]|多少|够不够|情况|进展|[了没]没[呀呢啊]?$|何时|什么时候|想知道|还在|还剩|回来没|值得|需要什么|能做什么|刚收|有几|收了|砍了|打了|砍过|出发了|看一下|干得");
    private static final Pattern CONDITIONAL = Pattern.compile("如果|假如|假设|要是|万一|倘若|假想|要不要|打算|考虑|之前|先不下令|只想知道|询问|没有让|不是让|没让|没说|不该|只是假设|举个例|别以为|只有|除非|否则|或者|还是说|等.{0,16}再|明天|天后|过几天|再决定|先不执行|别执行|举例|比如|你说过|刚才说|听说|之前说|昨天|以为|不是真的|不是真|先讨论|等到|等粮|再说吧|到时候|计划模式|只做计划|先给.*方案|能否|[“”‘’「」\"]");
    private static final Pattern GRAIN = Pattern.compile("缺粮|断粮|粮荒|饥荒|饿|没粮|粮食|口粮|吃的|收成|救荒|救急|食物|粮草|找粮|存粮|余粮|吃饭|粮仓|攒粮|补粮|闹饥荒|闹饥饿");
    private static final Pattern AID = Pattern.compile("救|赶紧|赶快|解决|先弄|应急|救济|找点|找些|找粮|想.*办法|多弄|搞点|补点|补充|弄点|想法子|筹粮|别让.*饿|避免.*饿");
    private static final Pattern HUNTERS = Pattern.compile("猎人|出猎|狩猎|打(?:点|些|一趟|个|几次|一回|一下|点儿|一点|一些)?猎|捕猎|野味|猎物|猎获|打.{0,4}(?:野猪|兔|羊|鹿|肉|野兽)|猎队|猎手|打到.{0,3}(?:肉|几|啥|什么)|猎到|带回.*肉");
    private static final Pattern RECALL = Pattern.compile("撤回|回来|召回|叫回|喊回|拉回|撤回来|回城|回家|收队|返回|撤下|撤走");
    private static final Pattern UNCLEAR_TREE = Pattern.compile("果树|果园|保留|留下|留点|留几|只砍|只清|除了|除外|指定|那片|这片|标记|坐标|圈里|林场|门口|城门|[0-9一两二三四五六七八九十]+[棵株根]|松树|橡树|桦树");
    private static final Pattern CLAUSE = Pattern.compile("(?<=[?？])|[，,。；;！!、\n]+|(?:顺便|同时|另外|接着|然后|并且|还有个事)(?=.)");
    private final EnumMap<Job, String> jobs = new EnumMap<>(Job.class);
    private final List<String> doubts = new ArrayList<>();

    static boolean accepts(String words) { return read(words) != null; }

    private static ReliefOrders read(String words) {
        if (words == null || words.isBlank() || words.length() > 256) return null;
        String text = words.replaceAll("[\\s　]", "");
        if (!HUNTERS.matcher(text).find() && !PlayerGoals.mentionsWood(text)
                && !(EXPANSION.matcher(text).find() && (STOP.matcher(text).find() || GO.matcher(text).find() || QUESTION.matcher(text).find() && text.contains("停")))
                && !(GRAIN.matcher(text).find() && (AID.matcher(text).find() || QUESTION.matcher(text).find()))) return null;
        var result = new ReliefOrders();
        boolean conditional = CONDITIONAL.matcher(text).find();
        if (text.matches(".*(?:建城|开拓|扩张|扩城).*") && text.matches(".*(?:留守|留兵|只留|不超过|不少于).*")) {
            result.doubts.add("请先确定留守要求，未派人。");
            return result;
        }
        boolean wholeQuestion = text.matches(".*(?:你觉得|只问|先问|只是问|只看看|只查|打听|是否应该|我想问|要不要|是否|能不能|假设|有必要|可行吗|行不行|好不好|怎么样|可以吗).*");
        for (String part : CLAUSE.split(text)) {
            if (part.isBlank()) continue;
            result.inspectPart(part, conditional || wholeQuestion);
        }
        if (!result.noHunt && !result.protectTrees && result.jobs.isEmpty() && result.doubts.isEmpty()) return null;
        result.conflict(Job.HOLD, Job.RESUME, "要暂停还是恢复建新城？");
        result.conflict(Job.RECALL, Job.HUNT, "要召回还是继续打猎？");
        if (result.jobs.containsKey(Job.HUNT) || result.jobs.containsKey(Job.RECALL) || result.noHunt) {
            result.jobs.remove(Job.RELIEF);
        }
        if (result.jobs.size() > 1 && !wholeQuestion && !text.contains("？") && !text.contains("?")) {
            result.jobs.remove(Job.STATUS);
        }
        if (conditional && !wholeQuestion && !text.contains("？") && !text.contains("?")) result.doubts.add("条件还没核实，未下令。");
        return result;
    }

    private void conflict(Job a, Job b, String question) {
        if (jobs.containsKey(a) && jobs.containsKey(b)) {
            jobs.remove(a);
            jobs.remove(b);
            doubts.add(question);
        }
    }

    private void inspectPart(String part, boolean readOnly) {
        boolean expansion = EXPANSION.matcher(part).find();
        boolean hunter = HUNTERS.matcher(part).find();
        boolean wood = PlayerGoals.mentionsWood(part);
        boolean food = GRAIN.matcher(part).find();
        boolean stop = STOP.matcher(part).find();
        boolean ask = readOnly || QUESTION.matcher(part).find() || part.matches(".*(?:了没|回来[了没]|猎到[了没]|打到[了没]|啥|谁|建议|有无|能撑|有多|干嘛|什么好处|几天|行吗).*");
        if (!hunter && !wood && !expansion && !food) {
            if (part.matches(".*(?:派|去|把|叫|下令|不许|别|禁止|留下|保留|不要|不能|只准|只许|必须|先不|取消).*")) {
                doubts.add("没听清「" + part + "」限制哪件事。");
                if (stop || part.matches(".*(?:留|只|不能|必须).*")) uncertainLimit = true;
            }
            return;
        }
        if (part.matches(".*(?:刚才|刚刚|上次|先前).*") && !(hunter && RECALL.matcher(part).find())) ask = true;
        if (ask) {
            if (hunter) jobs.put(Job.HUNT_REPORT, part);
            if (food || expansion || wood) jobs.put(Job.STATUS, part);
            return;
        }
        if (part.matches(".*(?:不[要用]?[再去]?(?:砍|打|猎|出|伐|派|建)|不动|无需|不准|别动|不让).*")) stop = true;
        if (part.matches(".*(?:不能|不会|没打算|不希望|别再|不要再|先不|禁止|别去|不想|没有叫|没叫|没让|不用|不必|不许|不应|别给).*")) stop = true;
        if (hunter && part.matches(".*(?:别停|不要停|不用停|不必停|不许停).*")) {
            doubts.add("出猎安排不变。");
            return;
        }
        if (expansion && (stop || GO.matcher(part).find())) {
            if (part.matches(".*(?:不恢复|不要恢复|别恢复|别继续|不要继续).*")) {
                jobs.put(Job.HOLD, part);
                return;
            }
            if (part.matches(".*(?:解除|取消).*(?:禁令|限制|暂停).*")) jobs.put(Job.RESUME, part);
            else jobs.put(stop ? Job.HOLD : Job.RESUME, part);
            if (hunter || wood) doubts.add("请单独说明本城要派谁干活。");
            return;
        }
        if (hunter && RECALL.matcher(part).find() && part.matches(".*(?:别|不要|不必|不用|不准).*(?:回来|回城|回家|召回|叫回|撤).*")) {
            doubts.add("未召回猎人。");
            return;
        }
        if (hunter && !RECALL.matcher(part).find() && stop && !part.matches(".*(?:停|取消|撤销|打住).*")) {
            noHunt = true;
            return;
        }
        if (hunter && (stop || RECALL.matcher(part).find())) {
            jobs.put(Job.RECALL, part);
            return;
        }
        if (wood && part.matches(".*(?:照旧|照常|不变|别停|继续原来).*")) {
            doubts.add("未重复伐木。");
            return;
        }
        if (wood && (stop || UNCLEAR_TREE.matcher(part).find() || TimberOrder.unclearDirection(part))) {
            if (stop) protectTrees = true;
            else doubts.add("只支持就近采伐，不能确定指定的树，未砍。");
            return;
        }
        if (stop && !part.matches(".*别让.*饿.*")) return;
        if ((wood && hunter) || part.contains("或者")) {
            doubts.add("这两件事都要办吗？");
            return;
        }
        var ordinary = PlayerGoals.parse(part);
        if (ordinary == PlayerGoals.WOOD || wood && part.matches(".*(?:砍掉|清掉|伐木|清理掉|砍一|清一|砍点|砍些|弄点|弄些).*")) jobs.put(Job.WOOD, part);
        else if (ordinary == PlayerGoals.HUNT || hunter && part.matches(".*(?:派|去|出去|赶快|快|让|叫|安排|出猎|打.{0,4}猎|找点|来点|出发|走一趟).*")) jobs.put(Job.HUNT, part);
        else if (food && AID.matcher(part).find()) jobs.put(Job.RELIEF, part);
        else if (hunter || wood || food) jobs.put(Job.STATUS, part);
    }

    private boolean noHunt;
    private boolean protectTrees;
    private boolean uncertainLimit;

    static String run(ServerLevel level, SimControl sim, int self, int round, List<String> args) {
        if (level == null || sim.ending() != null || args.size() != 4 || !args.get(0).equals(Integer.toString(round))
                || !args.get(1).equals(Integer.toString(self))) throw new IllegalArgumentException("对局已变化，未下令。");
        ReliefOrders plan = read(args.get(3));
        if (plan == null) throw new IllegalArgumentException("没有听清要办的事，未下令。");
        return plan.execute(level, sim, sim.polity(self), Integer.parseInt(args.get(2)));
    }

    private String execute(ServerLevel level, SimControl sim, Polity polity, int selected) {
        List<String> lines = new ArrayList<>();
        if (uncertainLimit) return "有一项限制没听清，未下令。" + doubts.getFirst();
        if (noHunt) {
            jobs.remove(Job.HUNT);
            lines.add("未新派猎人。");
        }
        if (protectTrees) {
            jobs.remove(Job.WOOD);
            lines.add("不动树木。");
        }
        for (var entry : jobs.entrySet()) {
            Job job = entry.getKey();
            String request = entry.getValue();
            try {
                if (job == Job.HOLD || job == Job.RESUME) {
                    polity.expansionPaused = job == Job.HOLD;
                    boolean onRoad = sim.armies().stream().anyMatch(a -> a.polityId == polity.id && a.settling);
                    lines.add(polity.expansionPaused ? "已暂停外出建城，等你恢复。" + (onRoad ? "在途开拓队未召回。" : "")
                            : "已允许继续建城，条件合适才出发。");
                    continue;
                }
                City city = PlayerGoals.home(sim, polity.id, request, selected);
                lines.add(switch (job) {
                    case RECALL -> FoodOrder.recall(sim, city);
                    case HUNT -> FoodOrder.run(level, sim, city, "hunt");
                    case RELIEF -> FoodOrder.run(level, sim, city, "relief");
                    case WOOD -> TimberOrder.run(level, sim, city, request);
                    case HUNT_REPORT -> FoodOrder.report(city);
                    case STATUS -> city.name + "当前存粮 " + AdvisorContext.foodAmount(city.food)
                            + "，木材 " + city.wood + "。" + (polity.expansionPaused ? "已暂停外出建城。" : "允许外出建城。")
                            + (request.matches(".*(?:怎么|主意|建议|攒粮|稳).*")
                            ? "建议先收熟麦，再照料补种。仅供参考，未派人。" : "")
                            + (PlayerGoals.mentionsWood(request) ? "伐木只能增加木材，不能直接补粮。仅供参考。" : "");
                    default -> throw new IllegalStateException("未处理的安排");
                });
            } catch (IllegalArgumentException blocked) {
                lines.add("未办成：" + blocked.getMessage());
            }
        }
        if (!doubts.isEmpty()) lines.add(doubts.getFirst());
        return String.join("\n", lines);
    }
}
