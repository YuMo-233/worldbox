"""Hand-written contrast pairs for the training split."""

from dataset import DEVELOPER, TOOLS, player_message, validate_corpus_facts, validate_row


_BASIN = {"cities": "荻洲城,燕汀城,石井城", "polities": "谷陵国,苍浦国,蓟原国"}
_HILLS = {"cities": "赤枫城,雁岭城,桐坡城", "polities": "岚石国,砾川国,栖梧国"}
_ESTUARY = {"cities": "帆屿城,浅湾城,芦港城", "polities": "鹤沙国,青屿国,新浦国"}


def _ask(words, topic, target=None):
    args = {"topic": topic}
    if target is not None:
        args["target"] = target
    return words, {"name": "query", "arguments": args}, {}


def _order(words, tool, action, target, *, when=None, mail=None):
    args = {"action": action, "target": target}
    if when is not None:
        args["when"] = when
    facts = {"pending_mail": mail} if mail is not None else {}
    return words, {"name": tool, "arguments": args}, facts


def _clarify(words, reason):
    return words, {"name": "clarify", "arguments": {"reason": reason}}, {}


def _revise(words, action="cancel"):
    return words, {"name": "revise", "arguments": {"action": action}}, {}


# Each family keeps the two sides together and shares the same map and selection.
_PAIRS = (
    # City overview and changes to a city.
    ("city-expansion", _BASIN, "city",
     _ask("荻洲城扩到多大了，新增的房子住进人了吗？", "city", "named_city"),
     _order("把荻洲城的城策改为扩张。", "policy", "expand", "named_city", when="now")),
    ("city-selected-farms", _HILLS, "city",
     _ask("我镜头下这城，有几片田、几户人家呀？", "city", "city"),
     _order("让这座城的居民去开垦农田。", "civic", "expand_field", "city")),
    ("city-offscreen", _ESTUARY, "army",
     _ask("部队先放那儿，芦港城的城区和居民给我报个数。", "city", "named_city"),
     _order("请将芦港城的城策调到守城。", "policy", "defend", "named_city", when="now")),
    ("city-houses", _BASIN, None,
     _ask("呃，燕汀城住了多少户啊，城里大概是个什么样？", "city", "named_city"),
     _order("给燕汀城的居民安排伐木吧。", "civic", "wood", "named_city")),
    ("city-garrison-change", _ESTUARY, "city",
     _ask("给我一份浅湾城的概况，房子和人口都算上。", "city", "named_city"),
     _order("浅湾城的城策从扩张改为征兵。", "policy", "muster", "named_city", when="now")),
    ("city-selected-change", _HILLS, "city",
     _ask("这城安顿下来了没有，现下住着多少人？", "city", "city"),
     _order("现在把这座城的城策切换到扩张。", "policy", "expand", "city", when="now")),
    ("city-no-selection", _BASIN, "army",
     _ask("看石井城现在有多少人、地方有多大。", "city", "named_city"),
     _clarify("我选的这座城现在有多少人啊？", "missing_target")),
    ("city-unknown", _ESTUARY, "city",
     _ask("帆屿城那边是个小聚落还是已经建得挺大了？", "city", "named_city"),
     _clarify("刚听人说起舢板城，给我看看那儿有多少居民。", "missing_target")),
    ("city-capital", _HILLS, "city",
     _ask("我点开的这个城区都有什么设施？简单报一下。", "city", "city"),
     _order("把首都的城策设为征兵。", "policy", "muster", "capital", when="now")),
    ("city-move", _BASIN, "army",
     _ask("燕汀城有没有成片的住宅，城里大致住了多少人？", "city", "named_city"),
     _order("让这支部队前往燕汀城。", "army", "move", "named_city", when="now")),

    # Civic progress and new instructions.
    ("civic-lumber", _HILLS, "army",
     _ask("雁岭城那张伐木工单现在做到哪一步了？", "civic", "named_city"),
     _order("叫雁岭城的人去砍些树。", "civic", "wood", "named_city")),
    ("civic-ore", _ESTUARY, "city",
     _ask("芦港城的采矿活开始干了吗，进展如何？", "civic", "named_city"),
     _order("现在派芦港城的居民去挖铁矿。", "civic", "ore", "named_city")),
    ("civic-stop-wood", _BASIN, "city",
     _ask("这城的伐木是人还没回来，还是已经收工了？", "civic", "city"),
     _order("这座城先停止伐木。", "civic", "stop_wood", "city")),
    ("civic-planting", _HILLS, "city",
     _ask("赤枫城补种这件事，干到哪儿了？", "civic", "named_city"),
     _order("安排赤枫城的农户补种小麦。", "civic", "farm", "named_city")),
    ("civic-harvest", _ESTUARY, "city",
     _ask("我说的是派出去的收割班，他们在这城干得怎么样了？", "civic", "city"),
     _order("现在叫这座城的人去收割。", "civic", "harvest", "city")),
    ("civic-field", _BASIN, None,
     _ask("石井城开荒那拨人都干了些什么，给我听听进度。", "civic", "named_city"),
     _order("让石井城的居民扩田。", "civic", "expand_field", "named_city")),
    ("civic-industry", _ESTUARY, "city",
     _ask("这城的工业活计还有哪些没做完呀？", "civic", "city"),
     _order("在这座城启动工业。", "civic", "industry", "city")),
    ("civic-stop-ore", _HILLS, "army",
     _ask("刚刚退出矿区画面，桐坡城的采矿还有人在干没？", "civic", "named_city"),
     _order("让桐坡城暂停采矿。", "civic", "stop_ore", "named_city")),
    ("civic-resume-industry", _BASIN, "city",
     _ask("这城的工业工单现在还是暂停的吗？", "civic", "city"),
     _order("麻烦让这座城恢复工业。", "civic", "resume_industry", "city")),
    ("civic-local-farm", _ESTUARY, None,
     _ask("咱家现在都有哪些农活在做，有没有个工单明细？", "civic"),
     _order("派人去附近种小麦。", "civic", "farm", "local")),
    ("civic-trend-or-progress", _HILLS, "city",
     _ask("最近这阵子桐坡城的人口在涨还是在掉？", "trend", "named_city"),
     _ask("桐坡城那批下地播种的人，现在干得怎么样？", "civic", "named_city")),
    ("civic-stop-pending", _BASIN, "city",
     _order("把这座城的工业工作停一停。", "civic", "stop_industry", "city"),
     _revise("上一单暂停工业还等我点头吧？那张先作废。")),

    # Hunt report, deployment, recall, and withdrawal of an unsent order.
    ("hunt-return-or-send", _HILLS, "army",
     _ask("我听说赤枫城的人出猎了，这一趟带肉回来了没有？", "hunt", "named_city"),
     _order("现在让赤枫城派人去打猎。", "civic", "hunt", "named_city")),
    ("hunt-return-or-recall", _ESTUARY, "city",
     _ask("这座城那支猎队回没回呀，肉送到仓里了吗？", "hunt", "city"),
     _order("把这座城的猎队喊回来。", "civic", "stop_hunt", "city")),
    ("hunt-report-not-budget", _BASIN, "army",
     _ask("燕汀城上一趟猎获带回了些什么？", "hunt", "named_city"),
     _ask("燕汀城眼下存粮能管多少天饭？", "supply", "named_city")),
    ("hunt-local", _HILLS, None,
     _ask("呃，咱上一次派出去的猎人有收获没？", "hunt"),
     _order("派人去城附近打点猎。", "civic", "hunt", "local")),
    ("hunt-explicit-other-city", _ESTUARY, "city",
     _ask("浅湾城这趟打到野猪没有，我在别的城看不到。", "hunt", "named_city"),
     _order("让浅湾城的猎人回城。", "civic", "stop_hunt", "named_city")),
    ("hunt-shift", _BASIN, "city",
     _ask("这城的猎人到这会儿一共带回多少猎物了？", "hunt", "city"),
     _order("让这座城的人出猎吧。", "civic", "hunt", "city")),
    ("hunt-wood-confusable", _ESTUARY, "city",
     _ask("芦港城外出的猎队这一趟有进账吗？", "hunt", "named_city"),
     _ask("芦港城外出伐木的人到哪一步了，木料入库没有？", "civic", "named_city")),
    ("hunt-recall-or-cancel", _HILLS, "city",
     _order("立刻召回这座城的猎队。", "civic", "stop_hunt", "city"),
     _revise("我刚开口让猎人回城那条，还没发下去的话把单子撤了。")),
    ("hunt-slot-missing", _ESTUARY, "army",
     _order("现在派帆屿城的人去捕猎。", "civic", "hunt", "named_city"),
     _clarify("就我点着的那座城，派它的人去狩猎。", "missing_target")),
    ("hunt-yesterday-today", _BASIN, "city",
     _ask("昨天这城的猎队最后是空手回来的吗？", "hunt", "city"),
     _order("叫这座城的猎人去抓兔子。", "civic", "hunt", "city")),

    # Supply questions and explicit relief, sowing, or harvest orders.
    ("supply-city-relief", _BASIN, "army",
     _ask("帮我查一下荻洲城粮够不够，需不需要救急？", "supply", "named_city"),
     _order("赶紧给荻洲城筹粮救急。", "civic", "relief", "named_city")),
    ("supply-selected-relief", _HILLS, "city",
     _ask("这城粮仓里面，够全城人吃上几顿啊？", "supply", "city"),
     _order("给这座城补粮救急吧。", "civic", "relief", "city")),
    ("supply-realm-local", _ESTUARY, None,
     _ask("就靠咱们自家收上来的粮，日常吃的能供上吗？", "supply"),
     _order("赶紧给咱弄些吃的救急。", "civic", "relief", "local")),
    ("supply-stock-or-harvest", _ESTUARY, "city",
     _ask("帆屿城眼下粮仓里是满的还是空的？", "supply", "named_city"),
     _order("派帆屿城的农户收割小麦。", "civic", "harvest", "named_city")),
    ("supply-or-sow", _BASIN, "city",
     _ask("先帮我估估石井城的粮还能撑多久。", "supply", "named_city"),
     _order("让石井城的人去种粮。", "civic", "farm", "named_city")),
    ("supply-or-year-aid", _HILLS, "army",
     _ask("桐坡城这几天自产的粮能不能养活自己的居民？", "supply", "named_city"),
     _order("麻烦先给桐坡城找些粮食。", "civic", "relief", "named_city")),
    ("supply-vs-trend", _ESTUARY, "city",
     _ask("我看见仓库了，这城现在存着多少粮？", "supply", "city"),
     _ask("这城的粮仓最近是越囤越满还是一直在掉？", "trend", "city")),
    ("supply-vs-report", _HILLS, "city",
     _ask("赤枫城每天出的粮能顶一天消耗吗？", "supply", "named_city"),
     _ask("赤枫城昨天那批猎人的收获折下来有多少肉？", "hunt", "named_city")),
    ("supply-support-vs-cancel", _BASIN, "city",
     _order("请给燕汀城筹粮救急。", "civic", "relief", "named_city"),
     _revise("燕汀城那张补粮单还在等确认，先别提交。")),
    ("supply-target-conflict", _ESTUARY, "city",
     _ask("查看芦港城的粮食收支，别看错了城。", "supply", "named_city"),
     _clarify("粮仓给我翻一下，浅湾城还是芦港城来着？我忘了哪座。", "ambiguous")),

    # Defense advice, city policy and field orders.
    ("defense-selected", _BASIN, "city",
     _ask("这城的人手能把城看住吗，现在守备算薄不薄？", "defense", "city"),
     _order("这座城的城策设为守城。", "policy", "defend", "city", when="now")),
    ("defense-named-muster", _HILLS, "army",
     _ask("军师，桐坡城得征兵才守得住么？你评估一下。", "defense", "named_city"),
     _order("把桐坡城的城策调成征兵。", "policy", "muster", "named_city", when="now")),
    ("defense-national-not-army", _ESTUARY, "army",
     _ask("部队只是顺手点到的，咱全国防线到底紧不紧？", "defense"),
     _order("让这支部队原地驻守。", "army", "hold", "army", when="now")),
    ("defense-reinforcement", _BASIN, "army",
     _ask("荻洲城靠自家的守军顶得住吗，先听你说个判断。", "defense", "named_city"),
     _order("命令这支部队增援荻洲城。", "army", "move", "named_city", when="now")),
    ("defense-timed-day", _HILLS, "city",
     _ask("现在要不要从扩张转守城？光说说雁岭城扛不扛得住。", "defense", "named_city"),
     _order("到第七十二天再把雁岭城的城策改为守城。", "policy", "defend", "named_city", when="day")),
    ("defense-timed-troops", _ESTUARY, "city",
     _ask("这座城得攒到三十个兵才能守住吗？", "defense", "city"),
     _order("等兵力达到三十人再将这座城的城策改为守城。", "policy", "defend", "city", when="troops")),
    ("defense-army-retreat", _HILLS, "army",
     _ask("赤枫城靠现在留着的那些守军够不够？", "defense", "named_city"),
     _order("把这支部队撤回母城。", "army", "retreat", "army", when="now")),
    ("defense-priority", _BASIN, None,
     _ask("城防和春播都急，你觉得全局哪头应该摆前面？", "priority"),
     _order("请将都城的城策切换到守城。", "policy", "defend", "capital", when="now")),
    ("defense-vs-city", _ESTUARY, "city",
     _ask("浅湾城眼下的防守有没有特别弱的一面？", "defense", "named_city"),
     _ask("浅湾城这片地盘有多少人，城建现在是什么样？", "city", "named_city")),
    ("defense-no-city", _BASIN, "army",
     _order("给石井城的城策改成征兵。", "policy", "muster", "named_city", when="now"),
     _clarify("就给我选中的这城改征兵。", "missing_target")),

    # National overview, selection, and diplomacy proposals.
    ("polity-border-or-peace", _HILLS, "army",
     _ask("砾川国到底有几座城，人口比咱多不多？", "polity", "named_polity"),
     _order("给砾川国发求和信。", "diplomacy", "peace", "named_polity")),
    ("polity-selected-or-ally", _ESTUARY, "city",
     _ask("就选中城市归的那个国家，给我说说他们有几块地。", "polity", "polity"),
     _order("和这个国家结盟吧。", "diplomacy", "ally", "polity")),
    ("polity-offscreen-or-ally", _BASIN, "army",
     _ask("我镜头在自己部队，想了解苍浦国的家底。", "polity", "named_polity"),
     _order("向苍浦国发送结盟邀请。", "diplomacy", "ally", "named_polity")),
    ("polity-city-vs-owner", _HILLS, "city",
     _ask("我点的这城里面住了多少人？", "city", "city"),
     _ask("我点的这城属哪个王国？我是问那一整个王国的人口。", "polity", "polity")),
    ("polity-specific-vs-self", _ESTUARY, "army",
     _ask("新浦国这家在图上有多大势力啊，城和人口都说一下。", "polity", "named_polity"),
     _ask("部队先不用看，报一下咱自己的家底，人口和城池都算上。", "self")),
    ("polity-vs-alliance-network", _BASIN, "city",
     _ask("谷陵国在地图上都管哪些城市？", "polity", "named_polity"),
     _ask("谷陵国跟谁是一伙的？把全图各家的盟约也捋一遍。", "alliances")),
    ("polity-or-vassal", _ESTUARY, "army",
     _ask("青屿国现在领土有多大，他们国内有几座城？", "polity", "named_polity"),
     _order("要求青屿国称臣。", "diplomacy", "vassal", "named_polity")),
    ("polity-threat-vs-info", _HILLS, None,
     _ask("栖梧国看着挺远的，它实际占了多少地啊？", "polity", "named_polity"),
     _order("向栖梧国发送威胁信。", "diplomacy", "threat", "named_polity")),
    ("polity-known-unknown", _BASIN, "city",
     _ask("蓟原国大概有多少人，报个概况。", "polity", "named_polity"),
     _clarify("给我说说远苍国有什么城池。", "missing_target")),
    ("polity-choice-open", _ESTUARY, "army",
     _order("麻烦跟鹤沙国结盟。", "diplomacy", "ally", "named_polity"),
     _clarify("跟鹤沙国还是跟新浦国结盟啊？我刚才没挑定。", "ambiguous")),

    # Trends and state changes with words like "grow", "shrink", or "wait".
    ("trend-population-selected", _BASIN, "city",
     _ask("这城的人，是不是一天天多起来了？往回看一周。", "trend", "city"),
     _order("把此城的城策切换到扩张。", "policy", "expand", "city", when="now")),
    ("trend-food-selected", _HILLS, "city",
     _ask("我看这城粮一格格少下去，给我翻一下过去十天的变化。", "trend", "city"),
     _order("麻烦给当前城市补点口粮。", "civic", "relief", "city")),
    ("trend-population-named", _ESTUARY, "army",
     _ask("芦港城过去半个月的人口是掉下来又涨回去，还是一直在掉？", "trend", "named_city"),
     _order("请把芦港城的城策从守城改成扩张。", "policy", "expand", "named_city", when="now")),
    ("trend-food-named", _BASIN, "city",
     _ask("可否看看荻洲城最近几天口粮的走势，我想知道降了多少。", "trend", "named_city"),
     _order("替我安排荻洲城农户播种吧。", "civic", "farm", "named_city")),
    ("trend-historical-vs-future", _HILLS, None,
     _ask("从前些天到今天，赤枫城的人口和粮食分别怎么变的？", "trend", "named_city"),
     _order("过四天再把赤枫城的城策设为扩张。", "policy", "expand", "named_city", when="day")),
    ("trend-realm-vs-stock", _ESTUARY, "army",
     _ask("咱这半个月是人越来越多，还是粮越来越少？给我看变化。", "trend"),
     _ask("咱们今天总共还剩多少粮，按现在的量能撑多久？", "supply")),
    ("trend-or-policy-condition", _BASIN, "city",
     _ask("看眼燕汀城这十来天人口有没有随日子往上涨。", "trend", "named_city"),
     _order("到第七十天且兵力达到四十人再把燕汀城的城策改为扩张。", "policy", "expand", "named_city", when="both")),
    ("trend-named-vs-civic", _ESTUARY, "city",
     _ask("帆屿城连着几天粮往下掉没有？我想看每天的变化。", "trend", "named_city"),
     _ask("帆屿城这一拨收割的人干到哪儿了，我问的是田里的活。", "civic", "named_city")),
    ("trend-vs-undo", _HILLS, "city",
     _ask("选中这城，近五天的居民数从多少变到多少？", "trend", "city"),
     _revise("刚说等四天扩张，那张预约卡我还没确认，先撤掉。")),
    ("trend-target-unknown", _BASIN, "city",
     _ask("石井城的人口最近有没有净增加，查一下这几日的数。", "trend", "named_city"),
     _clarify("我说西边的烟渚城，看看那边粮和人口这阵子的变化。", "missing_target")),

    # Pending correspondence, explicit decisions, alternatives, and withdrawal.
    ("mail-read-or-accept", _BASIN, "city",
     _ask("谷陵国送来的那封信，能念给我听吗？", "mail"),
     _order("请接受国书 #138。", "diplomacy", "accept", "mail", mail=138)),
    ("mail-read-or-reject", _HILLS, "army",
     _ask("砾川国是不是有一封信还等着回？先读给我听。", "mail"),
     _order("驳回信件#207。", "diplomacy", "reject", "mail", mail=207)),
    ("mail-consult-or-accept", _ESTUARY, "city",
     _ask("先把青屿国求和那封打开，我想看看条款再说。", "mail"),
     _order("同意 #325号国书吧。", "diplomacy", "accept", "mail", mail=325)),
    ("mail-reject-vs-propose", _BASIN, None,
     _order("拒绝国书＃４６２。", "diplomacy", "reject", "mail", mail=462),
     _order("向蓟原国发结盟请求。", "diplomacy", "ally", "named_polity")),
    ("mail-accept-vs-reject", _HILLS, "army",
     _order("帮我接受信件 #519 吧。", "diplomacy", "accept", "mail", mail=519),
     _order("驳回国书 #524。", "diplomacy", "reject", "mail", mail=524)),
    ("mail-counter-vs-accept", _ESTUARY, "city",
     _order("反提国书#77，改为求和。", "diplomacy", "counter", "mail", mail=77),
     _order("现在接受 #81号信件。", "diplomacy", "accept", "mail", mail=81)),
    ("mail-missing-number", _BASIN, "city",
     _clarify("呃，苍浦国最新来信我同意了，给它回个话。", "missing_target"),
     _order("请同意信 #615。", "diplomacy", "accept", "mail", mail=615)),
    ("mail-no-pending", _HILLS, None,
     _clarify("麻烦拒绝国书 #291。", "missing_target"),
     _order("麻烦你驳回 #293号信件。", "diplomacy", "reject", "mail", mail=293)),
    ("mail-ambiguous", _ESTUARY, "army",
     _clarify("同意国书 #130，还是国书 #139 来着？等等我没确定。", "ambiguous"),
     _order("同意信件 #139。", "diplomacy", "accept", "mail", mail=139)),
    ("mail-withdraw-accept", _HILLS, "army",
     _order("接受国书 #702 吧。", "diplomacy", "accept", "mail", mail=702),
     _revise("先等等，答应议和的确认卡还开着，那份答复撤了。")),
    ("mail-withdraw-reject", _BASIN, "city",
     _order("替我拒绝信件 #238。", "diplomacy", "reject", "mail", mail=238),
     _revise("刚才还没发出去的拒绝回信划掉，我要想一下。")),
    ("mail-withdraw-new-proposal", _ESTUARY, "city",
     _order("给新浦国发送求和信。", "diplomacy", "peace", "named_polity"),
     _revise("刚提给新浦国发求和信的安排，麻烦从待确认里撤掉。")),
    ("mail-replace-reply", _HILLS, "city",
     _order("请拒绝 #313号国书。", "diplomacy", "reject", "mail", mail=313),
     _revise("上一条拟好的拒绝回信我改主意了，那份改成同意。", "replace")),
    ("mail-withdraw-or-read", _BASIN, "army",
     _ask("刚才来的是哪封国书，跟我说说里头写了什么。", "mail"),
     _revise("喂，刚才那封国书的回信我还没同意发送，先撤掉这份回复。")),
)


def rows():
    """Return validated rows in the same format as dataset.load_rows."""
    result = []
    for index, (name, board, selection, first, second) in enumerate(_PAIRS):
        family = f"intent_pairs-{name}"
        for number, (words, call, facts) in enumerate((first, second), start=1):
            context = {"day": (index * 7 + 4) % 31, "selection": selection, **board, **facts}
            row = {
                "id": f"{family}-{number}",
                "family": family,
                "tools": TOOLS,
                "messages": [
                    {"role": "developer", "content": DEVELOPER},
                    {"role": "user", "content": player_message(words, **context)},
                    {"role": "assistant", "tool_calls": [{
                        "type": "function",
                        "function": {"name": call["name"], "arguments": call["arguments"].copy()},
                    }]},
                ],
            }
            try:
                validate_row(row, TOOLS)
                validate_corpus_facts(row)
            except ValueError as exc:
                raise ValueError(f"{row['id']}: {exc}") from exc
            result.append(row)
    return result
