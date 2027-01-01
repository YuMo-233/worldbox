"""Chinese training contrasts for timing, condition scope and unsupported orders."""

from dataset import (
    DEVELOPER, TOOLS, action, clarify, player_message, validate_corpus_facts, validate_row,
)


def timing_pair(family, tool, verb, target, immediate, by_day, by_troops, by_both, **facts):
    """Keep the same action and binding while changing what the player waits for."""
    phrases = (immediate, by_day, by_troops, by_both)
    return tuple(
        action(family, tool, verb, target, phrase, when, **facts)
        for when, phrase in zip(("now", "day", "troops", "both"), phrases)
    )


TIMING_PAIRS = (
    timing_pair("gate-attack", "army", "attack", "named_city",
                "请派第37军攻打栗门城。",
                "过了三天，派第37军进攻栗门城。",
                "母城兵力攒够三十六才让第37军攻打栗门城。",
                "等到第74天且母城驻军不低于四十三，命令第37军进攻栗门城。",
                day=68, cities="栗门城,红滩城"),
    timing_pair("inlet-attack", "army", "attack", "city",
                "马上叫部队#44攻占此城。",
                "明天请派部队#44攻占这座城。",
                "母城的守军超过四十二再派部队#44攻击当前城市。",
                "等母城有51名士兵且第38天之后，派部队#44打这座城。",
                day=30, selection="city", cities="银洲城,岬湾城"),
    timing_pair("ridge-attack", "army", "attack", "named_city",
                "立刻让这支部队进攻杳泉城。",
                "等上六天再让这支部队收复杳泉城。",
                "母城兵数满２９，就派选中的军队攻击杳泉城。",
                "到第七十一日，母城兵力达到四十六，再让这支部队进攻杳泉城。",
                day=62, selection="army", cities="柳墩城,杳泉城"),
    timing_pair("ford-reinforce", "army", "move", "named_city",
                "替我把第58军调往苍榆城。",
                "不早于第九十五天，把第58军调往苍榆城。",
                "等到母城驻军人数不少于五十三，派第58军增援苍榆城。",
                "母城驻军凑到六十二且明日再让第58军回援苍榆城。",
                day=89, cities="苍榆城,烟川城"),
    timing_pair("bank-reinforce", "army", "move", "city",
                "让第46军支援选中的城。",
                "大后天让第46军改道去这城。",
                "等母城有二十八个兵，再派第46军回援所选城市。",
                "母城驻军满四十一且到第53日，再把第46军调往此城。",
                day=48, selection="city", cities="渔浦城,沙梧城"),
    timing_pair("orchard-reinforce", "army", "move", "named_city",
                "麻烦你把选中的部队改去晚榆城。",
                "后天把这支军队调往晚榆城。",
                "等母城的兵力达64，将选中的部队调往晚榆城。",
                "再过四天并且母城的兵力超过七十一，让这支军队增援晚榆城。",
                day=109, selection="army", cities="杏坡城,晚榆城,柏门城"),
    timing_pair("pass-hold", "army", "hold", "army",
                "请让第63军原地驻守。",
                "到第三十六日，叫第63军停止前进。",
                "母城驻军不少于33人，再命令第63军原地待命。",
                "再过八天，且母城驻军达到41名，让第63军原地驻守。",
                day=25, cities="苔关城,岔川城"),
    timing_pair("slope-hold", "army", "hold", "army",
                "把选中的军队原地停下。",
                "明日叫这支部队原地待命。",
                "母城兵员凑够四十四才把选中的军队停下。",
                "到第六十四天并且母城兵员满五十五，叫这支部队停止行军。",
                day=60, selection="army", cities="石板城,云麓城"),
    timing_pair("crossing-hold", "army", "hold", "army",
                "命令部队#71停止进军。",
                "七天后将部队#71原地停下。",
                "母城驻军至少有三十五名，叫部队#71原地驻守。",
                "母城驻军达到六十八且等到第105天，命令部队#71停止进军。",
                day=94, selection="city", cities="长堤城,青渚城"),
    timing_pair("salt-retreat", "army", "retreat", "army",
                "让第83军回城。",
                "直到第一百二十八天才叫第83军回母城。",
                "母城兵力超过七十九就叫第83军撤回母城。",
                "过五日且母城守军够六十五，再让第83军撤回出发城。",
                day=113, cities="盐池城,蓼泽城"),
    timing_pair("mill-retreat", "army", "retreat", "army",
                "叫这支部队返回母城。",
                "三天以后请让选中的军队回老家。",
                "待母城有四十七个兵，叫这支部队回母城。",
                "等母城驻军攒到五十三，且到第86天，叫选中的部队回城。",
                day=81, selection="army", cities="白砾城,磨河城"),
    timing_pair("marsh-retreat", "army", "retreat", "army",
                "叫军队#91撤回老家。",
                "等到第九十八天再把军队#91撤回母城。",
                "母城的驻军不低于四十八人，将军队#91撤退。",
                "大后天并且母城兵数达到七十四，把军队#91撤回出发城。",
                day=92, selection="city", cities="泽口城,赤畴城"),
    timing_pair("heath-muster", "policy", "muster", "named_city",
                "请把蒿丘城的城策调成征兵。",
                "第87日以后，把蒿丘城设为征兵。",
                "等城内有三十九名士兵，将蒿丘城的城策切换为征兵。",
                "到第九十三天且城内兵力至少有五十六，再让蒿丘城征兵。",
                day=80, cities="蒿丘城,燕矶城", selection="army"),
    timing_pair("selected-muster", "policy", "muster", "city",
                "现在把当前城市的政策改为征兵。",
                "再过九天，给此城切换到征兵。",
                "本城驻军凑到四十，才把这座城改成征兵。",
                "明天并且本城兵力超过三十一，就给所选城市设成征兵。",
                day=37, cities="壶丘城,葵塘城", selection="city"),
    timing_pair("capital-muster", "policy", "muster", "capital",
                "马上把首都的政策改成征兵。",
                "不早于第五十七天，把都城政策调到征兵。",
                "等城里有四十六名驻军，把首都切换到征兵。",
                "兵力不低于52且到第六十三日，将都城的城策设为征兵。",
                day=51, cities="泓台城,枫陂城", selection="city"),
    timing_pair("coast-defend", "policy", "defend", "named_city",
                "麻烦把沧屿城的城策从扩张改为守城。",
                "后天把沧屿城的政策设成守城。",
                "等城内守军满六十九，把沧屿城的城策调到守城。",
                "第82日并且城里驻军不低于七十二，再把沧屿城设为守城。",
                day=77, cities="沧屿城,黑岬城"),
    timing_pair("selected-defend", "policy", "defend", "city",
                "立刻给这座城切换到守城。",
                "等上五日再让此城守城。",
                "城里兵数达到27人，把选中的城切换为守城。",
                "过了十天并且驻军人数不少于四十九后，把当前城市改成守城。",
                day=66, cities="灯岫城,桃源城", selection="city"),
    timing_pair("capital-defend", "policy", "defend", "capital",
                "马上把都城设为守城。",
                "等到第九十六日，将首都的城策设成守城。",
                "城里守军达八十一，再把首都改为守城。",
                "等城里驻军满八十六，并且等到第一百零二天才让都城守城。",
                day=91, cities="白旌城,芦仓城", selection="army"),
    timing_pair("terrace-expand", "policy", "expand", "named_city",
                "把蕨台城的城策由守城改成扩张。",
                "再过十二天才让蕨台城扩张。",
                "等城内兵员攒够五十二，把蕨台城的政策调到扩张。",
                "到第七十日并且城内兵员够五十八，再把蕨台城切换为扩张。",
                day=55, cities="锈岩城,蕨台城", selection="city"),
    timing_pair("selected-expand", "policy", "expand", "city",
                "现在把这座城改成扩张。",
                "大后天，请把选中的城政策从征兵调为扩张。",
                "本城兵员达七十就让这座城扩张。",
                "本城的兵员超过七十五并且到第109日才将此城设为扩张。",
                day=101, cities="云碑城,槐坡城", selection="city"),
    timing_pair("capital-expand", "policy", "expand", "capital",
                "先把首都调为扩张。",
                "等上八日，把都城的政策改为扩张。",
                "城内驻军人数至少九十，再把首都从守城改成扩张。",
                "第一百三十三日之后、城内的兵力满一百，再把都城设成扩张。",
                day=120, cities="远陵城,土渠城,金谷城"),
    timing_pair("canal-develop", "policy", "develop", "named_city",
                "帮我把板渠城的城策切换到发展。",
                "第110日后，把板渠城的城策由征兵改为发展。",
                "等城里的兵员达到七十五，给板渠城切换到发展。",
                "后天且城里守军超过八十二，才将板渠城的城策改为发展。",
                day=108, cities="枝汊城,板渠城"),
    timing_pair("selected-develop", "policy", "develop", "city",
                "这座城的城策改为发展。",
                "过了十六天再把此城的城策设成发展。",
                "等城内的守军满八十四，再将当前城市的城策调成发展。",
                "守军超过九十一且到第146天，把所选城市的城策改成发展。",
                day=125, selection="city", cities="桑岸城,柘里城"),
    timing_pair("capital-develop", "policy", "develop", "capital",
                "立刻把都城城策改为发展。",
                "明天让首都的城策切换到发展。",
                "城里兵数不低于89就把都城城策设成发展。",
                "等到第151天且城里士兵达到九十六，请将首都的城策设为发展。",
                day=141, cities="野篁城,银码城", selection="army"),
)


def civic_pair(family, verb, target, immediate, by_day, by_troops, by_both, **facts):
    """The same civic action becomes unsupported as soon as it is conditional."""
    return (
        action(family, "civic", verb, target, immediate, **facts),
        clarify(family, "unsupported", "｜".join((by_day, by_troops, by_both)), **facts),
    )


CIVIC_PAIRS = (
    civic_pair("mill-farm", "farm", "named_city",
               "招呼仓前城的人来播种吧。",
               "先记着，明日再让仓前城播种。",
               "等城内有三十二名守军才安排仓前城种地。",
               "等到第73天，驻军满四十七再叫仓前城播种。",
               day=68, cities="卵石城,仓前城"),
    civic_pair("meadow-harvest", "harvest", "city",
               "把当前这城的熟麦收了。",
               "后天才让当前这城收麦。",
               "这座城的守军超过四十之后再组织割麦。",
               "不早于第49天，守军人数还得达到四十二，届时让这座城收麦。",
               day=44, selection="city", cities="梨洼城,马荆城"),
    civic_pair("grove-wood", "wood", "local",
               "安排人去砍些木头回来。",
               "五日之后，请让本地的伐木队出去。",
               "驻军不低于二十七，再安排人去林子里伐木。",
               "兵力满四十一且到第67天以后才派本地工人去伐木。",
               day=58, cities="棠阴城"),
    civic_pair("quarry-ore", "ore", "named_city",
               "陵坑城出人挖点铁矿吧。",
               "等上四天，陵坑城再出工挖铁矿。",
               "等陵坑城有五十名士兵，再叫它派矿工采铁。",
               "守军凑到五十四且过两天之后，安排陵坑城挖铁。",
               day=73, selection="army", cities="陵坑城,松陇城"),
    civic_pair("warehouse-relief", "relief", "named_city",
               "先给薄石城筹点救急粮。",
               "第105天再给薄石城发救济粮。",
               "城里的兵满五十九人才给薄石城筹应急粮。",
               "等到第115日并且驻军不少于六十三后，给薄石城弄点应急口粮。",
               day=97, selection="city", cities="芭蕉城,薄石城"),
    civic_pair("kiln-industry", "industry", "city",
               "给所选的城市开办工业。",
               "大后天给这座城开启工业。",
               "等城里驻军达到七十六，再开这座城的工业。",
               "待有八十二名守军并且到第128日，再启动当前城市的工业。",
               day=119, selection="city", cities="钟柏城,瓷丘城"),
    civic_pair("woodline-hunt", "hunt", "local",
               "让咱的猎人出去打猎。",
               "再过六天，让本地猎手出去狩猎。",
               "等驻军满二十三，才允许本地猎人进山打猎。",
               "要到第56天且城内兵力达三十一，才叫猎人去抓野兔。",
               day=47, cities="雪榛城"),
    civic_pair("terrace-field", "expand_field", "named_city",
               "帮楔岩城开垦些新田。",
               "到第132日才给楔岩城开田。",
               "城里守军满七十四，再给楔岩城扩田。",
               "到第138日并且守军至少有八十八人才帮楔岩城开垦新田。",
               day=124, selection="army", cities="杜桥城,楔岩城"),
    civic_pair("pit-close", "stop_ore", "city",
               "让这座城的矿工收工回来。",
               "明天停掉这座城的采矿。",
               "等这座城的驻军人数超过三十四，再把采矿停了。",
               "第68日且驻军至少五十九，把当前这座城的矿工叫回来。",
               day=61, selection="city", cities="石笋城,花榈城"),
    civic_pair("wheel-reopen", "resume_industry", "named_city",
               "把车渠城停掉的工业恢复起来。",
               "后天让车渠城重新开工。",
               "驻军凑够六十个人以后，让车渠城恢复工业。",
               "等到第127日且守军不低于七十四，给车渠城恢复工业。",
               day=120, cities="岩隙城,车渠城"),
)


CLARIFICATION_PAIRS = (
    # The date and the garrison floor are lower bounds and must both hold.
    (action("beacon-or", "army", "attack", "named_city",
            "到第92日且母城驻军达到五十，派第104军进攻角灯城。", "both",
            day=84, cities="芃野城,角灯城"),
     clarify("beacon-or", "unsupported",
             "到了第92日或者母城驻军达到五十，随便哪条先满足就派第104军进攻角灯城。｜"
             "第92日母城要是还没凑够五十人，就先派第104军攻打角灯城；够了的话再等一天。｜"
             "等到第92日，或等到母城驻军有五十名以后，让第104军打角灯城，两项只要一项。",
             day=84, cities="芃野城,角灯城")),
    (action("grain-deadline", "policy", "defend", "named_city",
            "到第一百四十天，把谷壕城的城策改成守城。", "day", day=129, cities="枣郭城,谷壕城"),
     clarify("grain-deadline", "unsupported",
             "务必在第一百四十天前让谷壕城改成守城。｜"
             "最晚到第143日，帮我把谷壕城的城策切换为守城。｜"
             "把谷壕城设成守城，限定第137到142天这几天才允许办。",
             day=129, cities="枣郭城,谷壕城")),
    (action("garrison-cap", "army", "move", "city",
            "等母城兵力不低于三十七，将第117军调往这座城。", "troops",
            day=49, selection="city", cities="水臼城,薄荷城"),
     clarify("garrison-cap", "unsupported",
             "等母城兵力降到三十七以下，再将第117军调往这座城。｜"
             "守军最多只能有三十七个，多一个就先不动，满足了才派第117军支援此城。｜"
             "等母城驻军恰好三十七名，一个都不能差，到时候让第117军回援这城。",
             day=49, selection="city", cities="水臼城,薄荷城")),
    (action("sunrise-window", "army", "hold", "army",
            "第118天再叫这支军队原地驻守。", "day", day=109, selection="army"),
     clarify("sunrise-window", "unsupported",
             "等第118天日落以后才叫这支军队原地驻守。｜"
             "到第118天和第119天之间，让这支军队停止行军。｜"
             "等明天中午再让这支部队就地待命。", day=109, selection="army")),
    (action("arrivals-not-time", "army", "retreat", "army",
            "再过五天才命令第126军撤回出发城。", "day", day=82, cities="车马城,连岗城"),
     clarify("arrivals-not-time", "unsupported",
             "等哨探回到车马城报信以后再让第126军撤回出发城。｜"
             "等运输队进城，叫第126军撤回母城。｜"
             "后天且要等外面的商队都回城，才允许第126军回原来的城。",
             day=82, cities="车马城,连岗城")),
    (action("extra-supplies", "policy", "expand", "capital",
            "到第130天并且城里兵力不少于八十九，再把都城改为扩张。", "both",
            day=121, cities="槐囤城,霜港城"),
     clarify("extra-supplies", "unsupported",
             "到第130天、城里有八十九个兵、国库粮食也满三百，再把都城改为扩张。｜"
             "等都城的木材存够一百一十，再把首都切换到扩张。｜"
             "兵力过九十五还不够，要等人口达到两百才把都城的城策调成扩张。",
             day=121, cities="槐囤城,霜港城")),
    (action("nonpositive-date", "army", "move", "named_city",
            "再过两日就派军队#132回援陶井城。", "day", day=12, cities="琥滩城,陶井城"),
     clarify("nonpositive-date", "unsupported",
             "等到第零天才把军队#132调往陶井城。｜"
             "请在第负一天派军队#132增援陶井城。｜"
             "把军队#132去陶井城的命令排到第12.5天。", day=12, cities="琥滩城,陶井城")),
    (action("mother-not-destination", "army", "move", "named_city",
            "等第143天且母城驻军满七十五，派第145军增援雨栈城。", "both",
            day=137, cities="烟松城,雨栈城"),
     clarify("mother-not-destination", "unsupported",
             "第143天并且目的地雨栈城的驻军满七十五，才叫第145军增援那里。｜"
             "等第145军随军的士兵够六十二个，再派这支军队回援雨栈城。｜"
             "看敌城的驻军，等敌兵达到六十八才派第145军去雨栈城。",
             day=137, cities="烟松城,雨栈城")),
    (action("aim-at-home", "army", "attack", "named_city",
            "母城兵数超过五十一之后，派部队#152攻打津垛城。", "troops",
            day=66, cities="津垛城,于湾城"),
     clarify("aim-at-home", "unsupported",
             "等津垛城的兵力超过五十一再让部队#152攻打那里。｜"
             "等隔壁于湾城驻军攒到三十六再让部队#152打津垛城。｜"
             "等全国总兵力满五十五，再让部队#152攻打津垛城。",
             day=66, cities="津垛城,于湾城")),
    (action("policy-use-target", "policy", "muster", "named_city",
            "城内驻军人数不低于四十，请把萤塘城改为征兵。", "troops",
            day=54, cities="萤塘城,岸柳城", selection="army"),
     clarify("policy-use-target", "unsupported",
             "等母城的驻军满四十人后，才把萤塘城切换成征兵。｜"
             "等岸柳城的驻军不低于四十三名，让萤塘城改成征兵。｜"
             "只看第166军出发城的兵数，那里到了五十再让萤塘城征兵。",
             day=54, cities="萤塘城,岸柳城", selection="army")),
    (action("policy-selected-source", "policy", "defend", "city",
            "第162日并且本城守军不少于一百二十，将所选城市的城策改为守城。", "both",
            day=153, selection="city", cities="金苏城,崖甬城"),
     clarify("policy-selected-source", "unsupported",
             "第162日而且邻城崖甬城的守军不少于一百二十，再把所选城市改成守城。｜"
             "这座城调成守城，但等首都驻军凑够一百三十之后才办。｜"
             "等敌国各城加起来有一百五十个守军，才决定把这座城改成守城。",
             day=153, selection="city", cities="金苏城,崖甬城")),
    (action("date-conflict", "policy", "expand", "named_city",
            "再过五天，把绢岗城的城策从守城改为扩张。", "day", day=164, cities="绢岗城,珊泉城"),
     clarify("date-conflict", "unsupported",
             "只在第169日把绢岗城改成扩张，但第171日之前不准改。｜"
             "等到第169日，不对，第171日也算，给绢岗城切换成扩张，日期我还没决定。｜"
             "麻烦把绢岗城排到明后天的某一天改成扩张，我没定是哪个。",
             day=164, cities="绢岗城,珊泉城")),
    (action("only-home-condition", "army", "retreat", "army",
            "等母城守军凑够四十九，再把军队#173撤回母城。", "troops",
            day=72, cities="界坡城,雪渡城"),
     clarify("only-home-condition", "unsupported",
             "等军队#173随军凑够四十九个兵，再让它撤回母城。｜"
             "等界坡城和雪渡城一共凑到六十个守军，再喊军队#173回城。｜"
             "母城得先有五十七名守军，雪渡城也得够二十八名，然后再让军队#173撤回母城。",
             day=72, cities="界坡城,雪渡城")),
    (action("one-change-only", "policy", "develop", "named_city",
            "城里守军满九十，再把楠岗城的城策设为发展。", "troops",
            day=140, cities="翠屿城,楠岗城"),
     clarify("one-change-only", "unsupported",
             "等城里守军满九十先把楠岗城改成守城，等到第150天再给它改成发展。｜"
             "今天让楠岗城暂时征兵，过七天自动切回发展。｜"
             "楠岗城守军到八十五就设成扩张，跌到七十以下又切回发展，帮我循环这么做。",
             day=140, cities="翠屿城,楠岗城")),
)


def rows():
    """Return validated rows in the same format as dataset.load_rows()."""
    result = []
    for group in (*TIMING_PAIRS, *CIVIC_PAIRS, *CLARIFICATION_PAIRS):
        number = 0
        for family, call, phrases, facts in group:
            family = f"condition_pairs-{family}"
            for words in phrases:
                number += 1
                row = {
                    "id": f"{family}-{number}",
                    "family": family,
                    "tools": TOOLS,
                    "messages": [
                        {"role": "developer", "content": DEVELOPER},
                        {"role": "user", "content": player_message(words, **facts)},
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
