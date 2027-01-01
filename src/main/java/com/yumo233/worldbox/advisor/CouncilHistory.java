package com.yumo233.worldbox.advisor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 只投影旧聊天，不改当前发言、实况、委托或保存的原文。 */
final class CouncilHistory {
    private CouncilHistory() {}

    private static final String METRIC = "(?:总人口|人口|居民|库存粮食|存粮|粮食(?:约可用)?|粮库|粮仓|粮草|产粮|耗粮|粮耗|兵力|驻军|守军|总兵|幸福度?|科技等级|城墙(?:等级)?|在外部队|来军共)";
    private static final String DIGIT = "[0-9０-９]";
    private static final String NUMBER = "[+＋−－-]?" + DIGIT + "+(?:[,，]" + DIGIT + "{3}(?!" + DIGIT + "))*+(?:[.．]" + DIGIT + "+)?";
    private static final String AMOUNT = NUMBER + "(?:\\h*(?:[-－—~～至到→]\\h*" + NUMBER + "))?";
    private static final String UNIT = "(?:人|名|单位|份|级|天|兵|支|格|%|％)";
    private static final String LABEL_GAP = "[\\h*`：:=]*";
    private static final String READING_QUALIFIER = "(?:当前|现在|目前|现有|已有|只有|仅有|为|是|只剩|剩下|剩|达到了|已达|还差|约为|约|共|有)";
    private static final Pattern READING = Pattern.compile(
            "(" + METRIC + "|(?:当前|现在|目前|现有)(?:存|剩)?|还差|仅剩|账面余|最多留|最多剩|尚余|剩余|预计母城留下|预演陆路|距城"
            + "|附近林地占|按当前行军速度约|预计迁出)"
            + "(?:" + LABEL_GAP + READING_QUALIFIER + ")*" + LABEL_GAP + AMOUNT + "(?:\\h*" + UNIT + ")?");
    private static final Pattern PREFIX = Pattern.compile(
            "(?:目前|当前|现在|现有|只有|已有|仅剩|共有|还剩|剩余|尚有|还差|总计|共|有)\\h*"
            + AMOUNT + "\\h*(?:人|名|个|份|单位)?\\h*" + METRIC);
    private static final String POLICY_NAME = "[「“]?(?:扩张|守城|征兵|发展)[」”]?";
    private static final Pattern POLICY = Pattern.compile(
            "(?:当前|现行|目前|现在)?城策" + LABEL_GAP + "(?:为|是|处于)?" + POLICY_NAME);
    private static final Pattern TREND_BILL = Pattern.compile("【国事走势】[^｜]*?【走势结束】");

    // 按生成文案的段首识别账单，避免截断时把门槛和预估误当成可延续的计划。
    private static final String BILL_LINE = "(?:(?![。！？!?｜|\\r\\n]|[，,；;]\\h*(?:另外|然后|接下来|如果|一旦|只要|等到|至少留|记得|约定|承诺|答应|我(?:要|打算|准备|计划|会))).)*+";
    private static final Pattern BILL = Pattern.compile(
            "开拓(?:预览|账单)[，,：:]\\h*(?:当前城策为" + POLICY_NAME + "|(?=已知|出发门槛|预计迁出))"
            + "(?:[。\\h]*(?:(?:已知|出发门槛|待勘察)[：:]|预计迁出|当前驻军|扣除护卫后账面最多留"
            + "|快照所列门槛已满足|本局已经结束|守城城策禁止分城|人口还差|粮食还差|驻军还差|母城在外军队名额已满"
            + "|服务端还需核对)" + BILL_LINE + ")*");
    private static final Pattern GOAL = Pattern.compile(
            "(?:至少|保证|确保|保留|维持|希望|目标|如果|假设|假如|等到?|要求|需要|达到|改成|改为|设置|保持|优先"
            + "|若|一旦|只要|必须|不得|不要|不能|不低于|不超过|约定|答应|承诺|同意|约好|答允|送给|拨给|交给|下令|建议|条件|门槛)"
            + "[^，,。；;！？!?、｜|\\r\\n]{0,20}$");
    private static final Pattern PLANNED_ACTION = Pattern.compile(
            "\\h*(?:再|时(?:就|便|则|才)?|后(?:再|就|才)|才|提醒|通知|告知|就(?:派|去|走|出|开|建|发)|即(?:派|出|发)|内不(?:宣战|攻打|出兵))");
    private static final Pattern IDENTIFIER_OR_POINT = Pattern.compile("\\h*(?:号|座|[，,、]\\h*[+＋−－-]?" + DIGIT + ")");

    private static String mask(String text, Pattern reading, String replacement) {
        return reading.matcher(text).replaceAll(match -> {
            String before = text.substring(Math.max(0, match.start() - 24), match.start());
            if (GOAL.matcher(before).find()
                    || PLANNED_ACTION.matcher(text).region(match.end(), text.length()).lookingAt()
                    || IDENTIFIER_OR_POINT.matcher(text).region(match.end(), text.length()).lookingAt()) {
                return Matcher.quoteReplacement(match.group());
            }
            return replacement;
        });
    }

    static String discussion(String text) {
        if (text.isBlank()) return text;
        var current = TREND_BILL.matcher(text).replaceAll("曾查询国事走势，需重新查询");
        current = BILL.matcher(current).replaceAll("曾核算开拓成本，需重新查询");
        current = mask(current, PREFIX, "（旧读数）");
        current = mask(current, READING, "$1（旧读数）");
        return mask(current, POLICY, "（旧城策）");
    }
}
