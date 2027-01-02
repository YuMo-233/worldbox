package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.regex.Pattern;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.entity.CivicWork;
import com.yumo233.worldbox.entity.FoodOrder;
import com.yumo233.worldbox.entity.TimberOrder;
import com.yumo233.worldbox.entity.MineOrder;
import net.minecraft.server.level.ServerLevel;

/** 玩家说出目标，双方独立核对原话。就地生产与开拓、城策没有前置关系。 */
enum PlayerGoals {
    MINE_REPORT("核对驻矿"), HUNT_REPORT("核对猎获"), WOOD("就近伐木"), HUNT("出门打猎"), FARM("增加收成"), RELIEF("先救饥荒"), MINE("占领矿点"),
    EXPAND("派人安家"), DIPLOMACY("国事"), DIPLOMACY_REPORT("查外交进展"), HELP("眼下能做什么"), ADVICE("询问办法"), CLARIFY("核对意图");

    static final String ACTION = "player_goal";
    static final java.util.List<String> jobs = List.of("伐木", "打猎", "种田", "救荒", "占矿", "建城", "结盟", "要求附庸",
            "宣战", "攻城", "接受结盟", "查猎获", "查驻矿", "查外交", "查选址", "问计");

    /** 只识别处理范围。模型看到同一份完整选择，原话单独用于校验授权。 */
    static boolean usesModel(String words) {
        if (words == null || words.isBlank() || words.length() > 256) return false;
        return parse(words) != null || PlayerExpansion.founding(words) && !RealmDirective.hasTiming(words)
                && !words.matches(".*(?:持续|委托|长期|自动开拓|往东|向东|林地|选中的点|标记点).*");
    }

    String allowedJob(String words) {
        return switch (this) {
            case WOOD -> "伐木";
            case HUNT -> "打猎";
            case FARM -> "种田";
            case RELIEF -> "救荒";
            case MINE -> "占矿";
            case EXPAND -> "建城";
            case DIPLOMACY -> PlayerDiplomacy.job(words);
            case MINE_REPORT -> "查驻矿";
            case HUNT_REPORT -> "查猎获";
            case DIPLOMACY_REPORT -> "查外交";
            case ADVICE -> siteQuestion(words) ? "查选址" : "问计";
            case HELP, CLARIFY -> "问计";
        };
    }

    private static boolean siteQuestion(String words) {
        return words.matches(".*(?:选址|适合建|建.{0,6}(?:城|村)|开拓队|扩张|扩城|肥沃的地|哪.{0,6}新城).*");
    }
    final String label;
    PlayerGoals(String label) { this.label = label; }

    private static final Pattern HELP_ME = Pattern.compile("救(?:救|一下|下)?(?:我们|咱们|大家|百姓|居民|人|命|城)|赈灾|救荒|救急|解决(?:一下)?(?:饥荒|断粮|缺粮)|赶紧.{0,5}(?:吃的|口粮|粮食)|快.{0,5}救");
    private static final Pattern WOODCUT = Pattern.compile("伐木|砍伐|(?:林子|树林).{0,6}(?:弄些|取材|采木)|(?:清|砍|锯|采集|收集|收拾|弄|搞|攒|剁|移除|铲|拔).{0,16}(?:树|木头|木材|林子|树林)|(?:树|林子|这片林).{0,8}(?:砍|伐|清掉|清理|锯|移除|清空|清除)");
    private static final Pattern GAME = Pattern.compile("狩猎|打猎|捕猎|猎杀|猎取|打点野味|(?:打|猎|抓|捉|杀|宰|捕|逮).{0,7}(?:羊|野猪|兔|猎物|动物|野味|野兽|鹿|鼠)|(?:羊|野猪|猎物).{0,8}(?:打几只|宰|抓|猎杀)");
    private static final Pattern CROPS = Pattern.compile("(?:庄稼|粮食|田里|农田|地里|小麦|麦子).{0,8}(?:多收|多产|丰收|增产|收得多|产得多)|农业强国|开垦|开荒|垦荒|开田|扩种|增产|增收|种地|种田|多种|种粮|种麦|种小麦|收麦|收割|(?:扩|造|开|修|建|加|多|搞|弄|增加).{0,8}(?:农田|田地|耕地|粮田|麦田|块田|粮食产量|粮食生产)|(?:提高|提升|发展|增加|多产|多收|多打|多生产|多弄).{0,4}(?:粮|农业|收成)|(?:粮食|粮产|产粮|收成).{0,6}(?:提高|多点|提升|多些|增加|翻倍)");
    private static final Pattern MINERAL = Pattern.compile("(?:占|夺|拿|抢|守住|控制|驻扎|驻守|派兵|进驻).{0,15}矿|矿(?:脉|山|点|区|场)?.{0,10}(?:拿下|占|抢|守住|驻军|驻扎|控制)");
    private static final Pattern HOLD = Pattern.compile("别|不要|不想|不准|不用|不许|不能再|不必|禁止|停止|取消|撤销|暂不|先不|不去|打住|不能.{0,3}砍|不砍|不打|无需|不需要|还没|没让|不要动|别动|不希望|不允许|不再|放弃");
    private static final Pattern LATER = Pattern.compile("假如|如果|要是|等到|等有|等.{0,10}再|假设|等会|明天|以后|过几天|之前|过些天|到时候|下次|一旦|等粮|打算|计划|方案|再考虑|考虑一下|提醒我|先看看|只查|模拟一下|暂缓|要不要|能否|是否|不如|先问|比如");
    private static final Pattern REQUEST = Pattern.compile("请|帮|给我|替我|麻烦|让|叫|派|组织|现在|立刻|赶紧|快点|马上|去|我要|我想|多|把|安排|下令|先|来点|来些|来一|一下|一点|试试|吧|开工|准备点");
    private static final Pattern DISCUSS = Pattern.compile("如何|能做什么|有啥用|怎么办|怎么|哪里|哪儿|谁|为何|为什么|好不好|值不值|有多少|还有多少|有没有|啥时候|什么时候|行不行|怎么样|会不会|能不能|可以吗|会怎样|[?？吗]|建议|可行|好处|后果|原因|想知道|能做啥|成功了|砍了多少|能干什么|能干啥|干嘛");

    static boolean mentionsWood(String words) { return WOODCUT.matcher(words).find(); }

    static PlayerGoals parse(String words) {
        if (words == null || words.isBlank() || words.length() > 256) return null;
        String s = compact(words);
        if (s.matches("(?:军师[，,]?)?(?:那|现在|眼下|所以|你说|我说|到底|我们|咱们|你|还|接下来|先|这会儿|能|可以|该)*(?:干什么|干啥|做什么|做啥|干嘛|怎么办|咋办)(?:好|呀|呢|啊|了|吧|吗|[。！？?!，,])*")
                || s.matches(".*城(?:市)?策略?.*(?:有啥用|有什么用|干嘛|干什么|有必要|啥意思|什么意思).*")) return HELP;
        if (s.matches(".*(?:结盟|结个盟|盟友|称臣|附庸|归顺|臣服).*")
                && s.matches(".*(?:答应|答复|回应|回信了|接受了|成为了|同意了|怎么样了|成功了|[了]没|[了]吗|是.{0,5}盟友吗|是.{0,5}附庸吗).*")
                && s.matches(".*(?:[？?吗没]|没有|如何|怎样|进展|怎么样).*")) return DIPLOMACY_REPORT;
        boolean wood = WOODCUT.matcher(s).find(), hunt = GAME.matcher(s).find();
        boolean farm = CROPS.matcher(s).find(), mine = MINERAL.matcher(s).find();
        if (s.matches(".*(?:猎人|派去打猎|上次出猎).*(?:这趟|上趟|带回了|打到啥|打着了|打到没|猎获多少).*")) return HUNT_REPORT;
        if (s.matches(".*(?:打猎|猎人|出猎|狩猎|上次派|猎物|猎到|带回肉|打到肉|猎获|打到羊).*(?:回来|入库|带回|结果|收获|进展|怎样|怎么样|多少|到没|了吗|了没|成功|有没有打到|了么).*")
                && !s.matches(".*(?:派人|派几个|打几只|叫|劳烦|帮我|请你|帮咱|去一趟).*")) return HUNT_REPORT;
        if (s.matches(".*矿.*(?:归咱们|归我们|占住没|占下没|占到了|到了吗|守住了|到了没|驻守了吗|归谁|了吗|占好没).*")) return MINE_REPORT;
        if (mine && !HOLD.matcher(s).find() && !LATER.matcher(s).find() && !RealmDirective.hasTiming(words)
                && s.matches(".*(?:有没有|找找).{0,12}矿(?:点|脉)?[，,]?(?:有的话|找到就|有就)(?:就)?(?:占下来|拿下|占领|派人去占)[。！!]*")) return MINE;
        boolean rescue = HELP_ME.matcher(s).find() && s.matches(".*(?:粮|饿|饥|口饭|吃的|赈灾|救荒).*");
        boolean holds = HOLD.matcher(s).find() || LATER.matcher(s).find();
        if (!holds && PlayerExpansion.matches(words)) return EXPAND;
        if (siteQuestion(s) && !s.contains("城策")
                && s.matches(".*(?:有没有|怎么|能不能|适合|该不该|能让|[?？吗]).*")) return ADVICE;
        if (!(wood || hunt || farm || mine || rescue)) {
            var mode = AdvisorTurn.mode(words);
            if (holds || mode == AdvisorTurn.Mode.PLAN || RealmDirective.hasTiming(words)) return null;
            if (PlayerDiplomacy.makesEnvoyRequest(words)) return DIPLOMACY;
            return mode == AdvisorTurn.Mode.ACT && PlayerDiplomacy.matches(words) ? DIPLOMACY : null;
        }
        if (holds || RealmDirective.hasTiming(words) || s.matches(".*(?:想问|只想了解|[第]?[零一二三四五六七八九十0-9]+天后|要等|等到|确认前|先别|等下|再说).*")) return null;
        if (rescue && !s.matches(".*(?:怎么救|如何救|能救|能不能救|可以救|救得了|有没有办法救).*")) return RELIEF;
        boolean polite = s.matches(".*(?:能不能|可以|能|可不可以)(?:先)?(?:想办法让|想个办法让|帮我|替我|给我|请人|派人|多造|多种|多建|多开).*");
        if (s.matches(".*(?:讲讲|说说|解释|介绍|为什么|为何|代价|需要什么|能干什么|合适吗|有用吗|代我问|想知道|考虑|怎样|后果|好处|有没有|靠不靠谱|问问|教我|[做干]过|可不可以不|值得|刚才|刚刚|上次|昨天|刚给|打算|听说|据说).*")) return ADVICE;
        if (hunt && s.matches(".*(?:叫|让|派).{0,14}(?:打猎|猎人|狩猎).{0,8}(?:去|出城|出发|走一趟)[^，,]*[，,]看看能不能.{0,8}(?:肉|猎物|野味).*")) return HUNT;
        if (DISCUSS.matcher(s).find() && !polite) return ADVICE;
        if (s.matches(".*(?:扩城|开拓|移民|建新城|宣战|攻打|结盟|附庸|进攻|占领土地|占地|占了|然后|或者|二选一).*")) return CLARIFY;
        if ((wood?1:0)+(hunt?1:0)+(farm?1:0)+(mine?1:0) > 1) return CLARIFY;
        if (!polite && !REQUEST.matcher(s).find() && !s.matches("(?:砍树|伐木|打猎|狩猎|开垦|种田|种地|增产|粮食增产|开荒|清除|占领|拿下|清理|砍掉|打几只|开采|抢占|猎杀|捕猎|收割|清空|清掉|提高|增加|提升|扩大|多种|开发|清一清|砍|占|打点|抓几只).*")) return ADVICE;
        return wood ? WOOD : hunt ? HUNT : mine ? MINE : FARM;
    }

    private static String compact(String text) { return text.replaceAll("[\\s　]", ""); }

    static final Pattern CITY_REFERENCE = Pattern.compile("(?:我(?:刚)?(?:点击|点选|点)(?:过)?的)?(?:" + TrialFocus.CITY + ")");
    private static final Pattern UNKNOWN_CITY = Pattern.compile("[A-Za-z0-9]+城|[零一二三四五六七八九十0-9]+号城|城[#＃0-9]"
            + "|[在到去让从给][^，。]{1,6}城(?=的|里|外|附近|周围|旁边|先|暂时|暂停|停止|恢复|继续|别|不要)"
            + "|(?:^|[，,。])[^，,。]{1,8}城(?:池|市)?(?:先|暂时)?(?:暂停|停止|恢复|继续|别再|不要再)(?:开拓|分城|建新城)");
    private static final String PICK_CITY = "没认出你指的是哪座城。在地图上点一下那座城就行。";

    static boolean mentionsCity(SimControl sim, String words) {
        String s = compact(words);
        return CITY_REFERENCE.matcher(s).find() || s.contains("首都") || UNKNOWN_CITY.matcher(s).find()
                || RealmDirective.explicitCityId(s) != 0 || sim.cities().stream().anyMatch(c -> namedIn(c, s));
    }

    private static boolean namedIn(City city, String compactWords) {
        return city.name != null && !city.name.isBlank() && compactWords.contains(compact(city.name));
    }

    static City home(SimControl sim, int self, String words, int selected) {
        String s = compact(words);
        var references = CITY_REFERENCE.matcher(s);
        boolean pointsToCity = references.find();
        if (pointsToCity && (selected <= 0 || references.find())) throw new IllegalArgumentException(PICK_CITY);
        int namedId = RealmDirective.explicitCityId(s);
        if (s.contains("首都")) {
            int capital = sim.polity(self).capitalCityId;
            if (capital <= 0 || namedId != 0 && namedId != capital) throw new IllegalArgumentException(PICK_CITY);
            namedId = capital;
        }
        City named = null;
        for (City c : sim.cities()) {
            if (!namedIn(c, s) && c.id != namedId) continue;
            if (named != null || namedId != 0 && c.id != namedId || pointsToCity && c.id != selected)
                throw new IllegalArgumentException(PICK_CITY);
            named = c;
        }
        if (named != null && named.polityId != self) throw new IllegalArgumentException("那里属于别国，不能派本城居民去干活。");
        if (named != null) return named;
        if (namedId != 0 || UNKNOWN_CITY.matcher(references.replaceAll("")).find())
            throw new IllegalArgumentException(PICK_CITY);
        if (selected > 0) {
            City city = sim.city(selected);
            if (city == null || city.polityId != self) throw new IllegalArgumentException("选中的城不归我们管。请点选本国城市。");
            return city;
        }
        if (s.contains("选中") || s.contains("所选") || sim.polity(self).cityIds.size() != 1)
            throw new IllegalArgumentException(PICK_CITY);
        return sim.city(sim.polity(self).cityIds.iterator().next());
    }

    static String run(ServerLevel level, SimControl sim, int self, int round, List<String> args) {
        if (args.size() != 5 || !args.getLast().equals(AiActionService.CONFIRMED)
                || !Integer.toString(round).equals(args.get(0)) || !Integer.toString(self).equals(args.get(1))
                || sim.polity(self) == null || sim.ending() != null) throw new IllegalArgumentException("对局或王国已变，未执行。请重新下令。");
        int selected = Integer.parseInt(args.get(2));
        String words = args.get(3);
        PlayerGoals goal = parse(words);
        if (goal == null) throw new IllegalArgumentException("这句话没有明确要办的事。");
        if (goal == DIPLOMACY_REPORT) return PlayerDiplomacy.report(sim, self, words);
        if (goal == DIPLOMACY) return PlayerDiplomacy.run(sim, self, words, selected);
        if (goal == EXPAND) return PlayerExpansion.run(sim, self, words, selected);
        if (goal == CLARIFY) return "这涉及几件不同的事。请先指定一件，比如就地种田、采木，或派人到外地安家。还没有派人。";
        if (goal == HELP || goal == ADVICE) return advice(sim, self, words, selected);
        if (goal == MINE_REPORT) return MineOrder.report(sim, self);
        City city = home(sim, self, words, selected);
        if (level == null) throw new IllegalArgumentException("沙盘尚未加载，请稍后再试。");
        return switch (goal) {
            case HUNT_REPORT -> FoodOrder.report(city);
            case WOOD -> sim.usesPhysicalFood() ? TimberOrder.run(level, sim, city, words) : TimberOrder.run(level, sim, city);
            case HUNT -> FoodOrder.run(level, sim, city, "hunt");
            case FARM -> sim.usesPhysicalFood() ? CivicWork.request(level, sim, city, CivicJob.Kind.FARM, null, words)
                    : FoodOrder.run(level, sim, city, "farm");
            case RELIEF -> FoodOrder.run(level, sim, city, "relief");
            case MINE -> MineOrder.run(level, sim, city);
            default -> throw new IllegalArgumentException("请说明要办的事。");
        };
    }

    private static String advice(SimControl sim, int self, String words, int selected) {
        if (words.contains("城策") || words.contains("城市策略")) return "城策管平日安排。守城减少粮耗、停止自动出击和分城。征兵能增加驻军，也更耗粮。扩张允许居民自行迁居。临时想伐木、打猎、增产、开新城或点名出兵，直接说就行，不用切换。";
        var c = sim.city(selected);
        if (c == null || c.polityId != self) c = sim.city(sim.polity(self).capitalCityId);
        if (c == null) return "还没有本国城市。";
        String stock = c.name + "有 " + c.population + " 人，存粮 " + AdvisorContext.foodAmount(c.food) + "，驻军 " + c.troops + " 人。";
        if (siteQuestion(words)) {
            var survey = sim.surveyColonyCandidates(self, c.id, com.yumo233.worldbox.sim.ColonySurvey.Preference.ANY);
            if (survey.candidates().isEmpty()) return stock + "还没查到合适的地方。" + survey.reason();
            var site = survey.candidates().getFirst();
            return stock + (site.bySea() ? "走陆海路线 " : "沿陆路走 ") + site.steps()
                    + " 格可到（" + site.landing().x() + "，" + site.landing().z()
                    + "），建城要带走 " + site.migrants() + " 人、" + site.food() + " 粮和 " + site.escort() + " 名护卫。尚未派人。";
        }
        if (WOODCUT.matcher(words).find()) return stock + "就近伐木不用带开拓口粮，只采天然树，仓库要有空位。"
                + (sim.usesPhysicalFood() ? "居民把木材带回后才入库。" : "");
        if (MINERAL.matcher(words).find()) return stock + "占矿要有可达的露天矿和可抽调的驻军，部队赶到后才算守住。";
        if (GAME.matcher(words).find()) return stock + "能抽调的人手会去追附近的猎物，猎获后才能补粮。";
        if (CROPS.matcher(words).find()) return stock + (sim.usesPhysicalFood()
                ? "可以派居民照料有水的麦田、补种和收熟麦，带回城后才入库。想在外地开垦，得先找到能住人的肥地。"
                : "这里按每日收成供粮，试玩模式可以直接打理麦田。");
        if (c.food < (long)c.population * SimRules.EXPAND_MIN_FOOD_DAYS)
            return stock + "先找吃的。可以让我打猎救急、在城边增种粮食。有猎物或成熟庄稼才能马上补粮。";
        return stock + "可以就地增种粮食、采木或打猎。想往外走，可以占领矿点或另建新城，派队前会核对留守和口粮。";
    }
}
