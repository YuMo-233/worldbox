"""Generate the v2 FunctionGemma order corpus and a separate development set."""

import argparse
import json
import random
import unicodedata
from collections import Counter, defaultdict
from itertools import permutations
from pathlib import Path

import dataset
import condition_pairs
import context_pairs
import extra_civic
import extra_command
import extra_counsel
import intent_pairs


TRAIN_BUDGET = {
    "query": 350, "clarify": 270, "civic": 280, "policy": 260, "army": 200,
    "diplomacy": 190, "settle": 210, "revise": 160, "sequence": 260, "follow": 220,
}

# Reviewed v1 rows whose labels were broader than the operations available in v2.
LEGACY_ACTION = {
    "policy-develop-1": "research",
    "policy-develop-2": "balanced",
    "extra-civic-policy-develop-realm-1": "population",
    "extra-civic-policy-develop-realm-2": "population",
    "extra-civic-policy-develop-realm-3": "research",
    "extra-civic-policy-develop-named-1": "research",
    "extra-civic-policy-develop-named-2": "balanced",
    "extra-civic-policy-develop-selected-1": "population",
    "extra-civic-policy-develop-selected-2": "research",
    "extra-civic-policy-develop-capital-1": "population",
    "extra-civic-policy-develop-capital-2": "balanced",
}
LEGACY_MINE = {
    "extra-civic-query-civic-named-3",
}
LEGACY_WORK = {
    "extra-civic-query-civic-named-1", "extra-civic-query-civic-named-2",
    "extra-civic-query-civic-selected-2", "extra-civic-query-civic-selected-3",
    "extra-civic-query-civic-no-change-1", "extra-civic-query-civic-targeted-question-1",
    "extra-civic-query-civic-targeted-question-2", "extra-counsel-civic-realm-1",
    "extra-counsel-civic-named-2", "context_pairs-selected-city-farms-1",
    "context_pairs-named-city-workers-1", "context_pairs-consult-selected-mining-2",
    "context_pairs-consult-industry-2", "context_pairs-consult-selected-harvest-2",
    "context_pairs-consult-mine-at-pin-2", "intent_pairs-civic-lumber-1",
    "intent_pairs-civic-ore-1", "intent_pairs-civic-stop-wood-1",
    "intent_pairs-civic-planting-1", "intent_pairs-civic-harvest-1",
    "intent_pairs-civic-field-1", "intent_pairs-civic-industry-1",
    "intent_pairs-civic-stop-ore-1", "intent_pairs-civic-resume-industry-1",
    "intent_pairs-civic-local-farm-1", "intent_pairs-civic-trend-or-progress-2",
    "intent_pairs-hunt-wood-confusable-2", "intent_pairs-trend-named-vs-civic-2",
}


def gold(row):
    return row["messages"][-1]["tool_calls"][0]["function"]


def legacy_train():
    # The original --pairs invocation adds these six sources to the base training split.
    base, _ = dataset.datasets()
    sources = (extra_civic, extra_command, extra_counsel, context_pairs, condition_pairs, intent_pairs)
    existing = base + [row for source in sources for row in source.rows()]
    available = {row["id"] for row in existing}
    if missing := (LEGACY_ACTION.keys() | LEGACY_MINE | LEGACY_WORK) - available:
        raise ValueError(f"legacy corrections reference absent row ids: {sorted(missing)}")
    for row in existing:
        key = row["id"]
        args = gold(row)["arguments"]
        update = {}
        if key in LEGACY_ACTION:
            update["action"] = LEGACY_ACTION[key]
        if key in LEGACY_MINE or key in LEGACY_WORK:
            update["topic"] = "mine" if key in LEGACY_MINE else "work"
        if update:
            call = row["messages"][-1]["tool_calls"][0]
            assistant = {**row["messages"][-1], "tool_calls": [{**call, "function": {
                **gold(row), "arguments": {**args, **update},
            }}]}
            row = {**row, "messages": [*row["messages"][:2], assistant]}
        yield row


def example(family, words, name, args, **facts):
    return family, words, name, args, facts


# Acting locally, on a selected city, or on one named city uses distinct frozen facts.
TRAIN_CITIES = (
    ("local", "咱们这边", {}),
    ("city", "这座城", {"selection": "city"}),
    ("named_city", "岬泉城", {"cities": "岬泉城,蔓谷城"}),
    ("named_city", "藤岸城", {"cities": "桐溪城,藤岸城", "selection": "city"}),
)
TRAIN_PINS = (
    ("这张截图的取景点", "(83,112)"), ("我点的那格", "(26,207)"),
    ("刚点的位置", "(194,77)"), ("坐标(161,94)", "(161,94)"),
    ("点选的位置", "(118,36)"), ("照片里那一格", "(97,132)"),
)
WORK = {
    "hunt": ("派人去打猎", "叫猎户出门", "让猎手找些猎物", "组织打猎补粮"),
    "farm": ("让农人下田", "把播种布置下去", "组织种地", "叫人去耕种"),
    "harvest": ("把熟粮收了", "安排人收庄稼", "喊收割班下地", "收掉熟透的谷子"),
    "wood": ("派人伐木", "找一拨人砍树", "把伐木队叫出去", "组织人手备木材"),
    "ore": ("让矿工下井", "叫人采矿", "把挖矿的人安排上", "安排开采矿石"),
    "relief": ("给缺粮的人发救济", "派发救济口粮", "开仓赈粮", "组织赈济"),
}


def sequences():
    frames = (
        "{city}先{first}，接着再{second}",
        "{city}两件事分个先后，头一件{first}，下一件{second}",
        "{second}放后面，{city}前面先排{first}",
        "{city}先把{first}这件安排上，接单就可以{second}了",
        "{city}按这个次序派活，先{first}；前一单派出去就{second}",
    )
    delivered = (
        "{city}先{first}，猎获交进仓里了再{second}",
        "{second}的活晚一点，{city}先{first}，见到粮库签收猎物才开下一项",
        "{city}给我排两单，{first}在前，等肉运回库之后才{second}",
        "{city}先{first}，不是猎手接了活就算，猎物得交回来才能{second}",
        "{city}把{first}先交代下去，仓里见到猎物再{second}",
        "猎物要实打实运到了才算数，{city}先{first}，入库才{second}",
        "{city}让猎获入库当第二单的门槛，先{first}，库存收下再{second}",
        "{city}先{first}，猎物运回粮库之前不要{second}",
    )
    for first, second in permutations(WORK, 2):
        for target, city, facts in TRAIN_CITIES:
            modes = {"accepted": frames}
            if first == "hunt" and second in {"farm", "harvest"}:
                modes["delivered"] = delivered
            for after, templates in modes.items():
                args = dict(first=first, second=second, target=target, after=after)
                family = f"train-sequence-{first}-{second}-{after}"
                for index, template in enumerate(templates):
                    words = template.format(city=city, first=WORK[first][index % 4],
                                            second=WORK[second][(index + 2) % 4])
                    yield example(family, words, "sequence", args, **facts)


def new_queries():
    queries = {
        "research": ("手上在研究什么项目？", "科技树点亮了哪些？", "研究这块卡到哪一步了？",
                     "我先看看科研进展，别动城策", "学问这条线已经开了哪些成果？", "报下现有的科技储备"),
        "mine": ("有能用的矿场没有？", "矿脉在哪一带？", "铁矿和煤矿各有多少？",
                 "给我看矿场的开设条件", "矿区的地形是啥样？", "现成的矿场离驻地有多远？"),
        "work": ("现在有哪几张工单在排着？", "领了差的人都在忙什么？", "待派和完工的单各有多少？",
                 "开采那单已经派出去了吗？", "割麦子的工单交差没？", "看一眼采木组的任务列表"),
    }
    for topic, questions in queries.items():
        for target, city, facts in TRAIN_CITIES:
            args = {"topic": topic} if target == "local" else {"topic": topic, "target": target}
            for question in questions:
                for words in (city + question, f"就问{city}，{question}"):
                    yield example(f"train-query-{topic}-city-scope", words, "query", args, **facts)
    for place, point in TRAIN_PINS:
        for frame in ("看看{}有没有可用矿脉", "{}能开矿场吗？先查一下",
                      "我先摸个底，{}有什么矿产？", "{}有没有已经建好的采矿点？"):
            yield example("train-query-mine-point", frame.format(place), "query",
                          {"topic": "mine", "target": "point"}, point=point)


def civic_and_settle():
    for target, city, facts in TRAIN_CITIES:
        for action, phrases in WORK.items():
            for phrase in phrases:
                yield example(f"train-civic-{action}-direct", city + phrase + "吧", "civic",
                              {"action": action, "target": target}, **facts)
    for place, point in TRAIN_PINS:
        for frame in ("{}新建一座矿场", "给{}添个采矿场，原来的矿先照常挖",
                      "我说的是设矿场，场址就定{}", "派施工的人去{}把矿场建起来",
                      "别光叫矿工干活，给我往{}开一处新矿场", "请把矿场落在{}"):
            yield example("train-build-mine-explicit-site", frame.format(place), "civic",
                          {"action": "build_mine", "target": "point"}, point=point)
        for frame in ("让人去{}采一点矿出来", "{}的矿石派工人去凿下来",
                      "矿场先不建，{}派矿工挖几筐", "调一队矿工到{}开采"):
            yield example("train-existing-point-ore", frame.format(place), "civic",
                          {"action": "ore", "target": "point"}, point=point)
        for frame in ("分城就落在{}，请安排开拓", "开拓队往{}拓出一座城",
                      "{}给我们落一座定居点", "我指定{}，在那建分城",
                      "请在{}再立一城，母城原样"):
            yield example("train-settle-explicit-site", frame.format(place), "settle",
                          {"target": "point"}, point=point)
    sites = {
        "auto": ("你来挑个合适的落脚点", "具体地址交给你定", "你按地图挑块能立城的地",
                 "不用我点位置，你决定地方", "替我挑个通得过去的开拓点", "没划具体地址，交给你选",
                 "落在哪由你来定", "城址不用我逐格点，你挑", "分城的落点让系统自动找",
                 "让军师自行挑个能住人的点", "开拓队去哪一格由你拿主意", "你根据这盘的地势定地方"),
        "woodland": ("从走得到的林地里找块地", "城址在林地旁边挑", "挨着树林选一个落脚点",
                     "挑个靠林子又能走过去的点", "往林场旁边挑个适合定居的位置",
                     "城址只从有林子的地段里选", "去挑个有树林的可达点", "在林地边留个落脚点",
                     "挑片母城通路能接上的林地", "请只考虑树多的地方",
                     "在林边找块能开出路的地", "附近有土路能到的林子里择地"),
    }
    for target, phrases in sites.items():
        for phrase in phrases:
            for frame in ("要建新城，{}吧", "{}，在那给我立一座分城", "接下来扩一城，{}",
                          "可以派开拓队了，{}建一城", "{}，给这局的移民安个新家",
                          "我们准备再立一城，{}"):
                yield example(f"train-settle-{target}-authorization", frame.format(phrase), "settle",
                              {"target": target})


def policies():
    modes = {
        "research": ("把科研放在首位", "切成科技优先", "城策改成先推进研究", "发展方向设成重科研"),
        "population": ("切成人口优先", "把人口增长放头一位", "城策偏向添丁", "发展方向设成优先扩人口"),
        "balanced": ("把城策拉回均衡", "切回均衡发展", "让各项发展恢复均衡", "发展方向设回不偏科"),
        "develop": ("把城策设为发展", "切到发展方针", "发展城策现在启用", "方针换成发展"),
    }
    timings = {
        "now": "眼下就", "day": "等到第76天再",
        "troops": "等城里守军到四十才", "both": "过第92天而且守军满六十才",
    }
    for target, city, facts in (*TRAIN_CITIES, ("capital", "咱都城", {})):
        for action, phrases in modes.items():
            for when, timing in timings.items():
                for phrase in phrases:
                    if when != "now" and "现在启用" in phrase:
                        continue
                    yield example(f"train-policy-{action}-{when}", f"{city}{timing}{phrase}", "policy",
                                  {"action": action, "target": target, "when": when}, **facts)


def old_orders():
    polity_names = "锦松国,青麦国,芦汀国,杨湾国,蒲港国,竹隘国,东露国".split(",")
    diplomacy = {
        "ally": ("给{}提个共同结盟的议案", "{}那边递一份同盟邀约"),
        "vassal": ("建议{}加入咱的附庸体系", "派使者问{}肯不肯当附庸"),
        "peace": ("向{}投递议和提案", "跟{}谈个停战和约"),
        "threat": ("向{}送出外交威胁书", "从外交渠道正式警告{}"),
        "declare_war": ("现在在游戏里给{}下战书", "对{}递交正式宣战书"),
        "betray": ("解除和{}的盟约，按背盟处理", "跟{}撕掉旧盟约，选背盟"),
    }
    for action, templates in diplomacy.items():
        for polity in polity_names:
            for frame in templates:
                yield example(f"train-diplomacy-{action}-formal", frame.format(polity), "diplomacy",
                              {"action": action, "target": "named_polity"}, polities=f"{polity},栎岗国")
        for selection in ("army", "city"):
            for frame in templates:
                yield example(f"train-diplomacy-{action}-selected", frame.format("我选的王国"), "diplomacy",
                              {"action": action, "target": "polity"}, selection=selection)
    replies = {
        "accept": "外交来信#{number}我点头，给它正式回个同意",
        "reject": "不答应外交信件#{number}里的要求，给回信拒绝",
        "counter": "对信件#{number}提反建议，把里面的条件改成议和",
    }
    for action, frame in replies.items():
        for mail in (412, 437, 506, 619, 732):
            yield example(f"train-diplomacy-{action}-mail", frame.format(number=mail), "diplomacy",
                          {"action": action, "target": "mail"}, pending_mail=mail)

    maneuvers = (
        ("attack", "named_city", "用{unit}攻占{city}", "渡柳城"),
        ("attack", "named_polity", "命{unit}向{polity}进攻", ""),
        ("move", "named_city", "调{unit}到{city}集合", "荔原城"),
        ("move", "city", "让{unit}移驻我选中的城", ""),
        ("hold", "army", "把{unit}留在原地固守", ""),
        ("retreat", "army", "叫{unit}从前线撤回来", ""),
    )
    for action, target, frame, city in maneuvers:
        for number in (57, 101, 119, 217):
            order = frame.format(unit=f"第{number}军", city=city, polity="绢湖国")
            facts = dict(selection="city" if target == "city" else None,
                         cities=f"{city},阔港城" if city else "阔港城,翻石城", polities="绢湖国,连谷国")
            timings = {
                "now": order, "day": "第八十九天才" + order,
                "troops": "等这队凑齐三十七个人再" + order,
                "both": "到了第一百零四天，且军里至少六十三人，才" + order,
            }
            for when, words in timings.items():
                yield example(f"train-army-{action}-{target}-{when}", words, "army",
                              {"action": action, "target": target, "when": when}, **facts)


PROPOSALS = ("hunt", "farm", "harvest", "wood", "ore", "relief")
PROCEED = (
    "听你的，照你刚才建议的办", "上一条建议就这样定了，去安排",
    "同意上回那单，往下办吧", "嗯，你上回出的主意帮我落实一下",
    "你刚才说那件可做的事，开工吧", "就沿你说的方案往下办",
    "好，请落实你刚刚那个提议", "我同意刚出的主意，交给你了",
    "前一轮给的办法，给我排上", "你之前那步的安排我准了",
    "就照军师上回那条建议执行", "上头那条建议我答应了，放开办",
    "嗯继续，你刚才建议的那单先接", "上一回说的办法我认可，开始办",
    "把你刚才的主意变成安排", "行，你说的那步现在落实",
    "我给前一轮的提议点头，往下走", "就把刚说的那条建议落地吧",
)
STATUS = (
    "刚才那桩事情进展如何？", "上一单现在排到哪了？", "回我一下前一件事的进度",
    "刚交代的那一步办成了吗", "刚说的活开始办了没？", "我问上一项，回执到了吗？",
    "先别另派活，报一下刚才那单的状态", "你接的上一条是排队还是完工？",
    "上一项要等到什么时候交差？", "刚排进去的活有结果了吗",
    "上回说完的那个安排现在是什么状态", "前一单有动静没有",
    "前一件办了几成，给我报个准话", "给我回报方才那项的最新进度",
    "那一单收尾了没有，我来问个结果", "上一回交办的进度报一下",
    "刚才的安排有人接了没？", "只看上个安排的受理情况",
)
REVISE = {
    "cancel": ("前一笔安排我收回了，作废", "刚布置的那件事给我撤单",
               "先把上个未完的命令撤了", "撤回前面那道安排，别继续排",
               "刚开的单别办了，取消掉", "刚那笔工单我不要了，直接撤消",
               "我反悔前面的安排，把它作废", "把前一轮我下的命令从队列拿掉",
               "上回安排收回，不接着办", "撤掉刚送出的那条命令"),
    "replace": ("把上一条命令改成去种地", "上一单要更正，改派人收割",
                "方才的安排换一下，改成只采木料", "更正上一条指令，换成挖矿",
                "上回那单原地别干了，改到岬泉城办", "上个安排换一步，先派猎手",
                "前头的票改一改，把任务换成赈粮", "纠正刚下的命令，目的城换成藤岸城",
                "上一单变更一下，地点改到母城", "把前面的工单改一下，改到首都派人"),
}


def follow_and_revise():
    for proposal in (*PROPOSALS, dataset.ABSENT):
        for index, words in enumerate(PROCEED):
            call = ("clarify", {"reason": "ambiguous"}) if proposal == dataset.ABSENT else ("follow", {"action": "proceed"})
            yield example(f"train-follow-proceed-{index}", words, *call, suggestion=proposal)
        for index, words in enumerate(STATUS):
            yield example(f"train-follow-status-{index}", words, "follow", {"action": "status"}, suggestion=proposal)
        for action, phrases in REVISE.items():
            for words in phrases:
                yield example(f"train-revise-{action}-pending", words, "revise", {"action": action}, suggestion=proposal)


def difficult_negatives():
    for city in ("新梧城", "桃坞城", "枫峡城", "阔港城"):
        facts = {"cities": f"{city},荻门城"}
        phrases = (
            f"{city}先伐木，木料入库以后才能下令去收麦",
            f"{city}先挖矿，等矿运回仓再开仓救济",
            f"{city}开三单，先种地，第二件收麦，第三件伐木",
            f"{city}先让矿工采矿，再给种田队播种，最后把成熟的粮收了",
            f"{city}先去猎，猎人达到十个以后再组织采矿",
            f"{city}的农夫等到第91天才去播种，再考虑砍树",
            f"前面先在{city}赶紧采矿，后面改到荻门城砍木头，两单一起排",
            f"{city}先去采矿再去采矿，同一种活给我排两个次序",
        )
        for words in phrases:
            yield example("train-negative-unsupported-sequence", words, "clarify", {"reason": "unsupported"}, **facts)
    for place, _ in TRAIN_PINS:
        for frame in ("就在{}设置新的矿场", "叫人去{}建个分城",
                      "报报{}周边有什么矿", "只查一下{}的铁矿储量，别派活"):
            yield example("train-negative-missing-capture", frame.format(place), "clarify", {"reason": "missing_target"})
    for frame in ("这城的{}如何？", "当前选中的城查下{}", "我指的是选中城的{}，先别动"):
        for subject in ("采矿场储量", "科技进度", "派工状态", "驻防情况"):
            yield example("train-negative-missing-city-facts", frame.format(subject), "clarify",
                          {"reason": "missing_target"}, selection="army")
    for words in ("到底是把矿工派出去还是另建矿场，等我选", "收熟谷和出猎都行，暂时还没挑",
                  "要不先改科研？算了我还没想到要不要改", "是要拓新城还是只是找林子，我想再看看",
                  "不知道哪件先办，你先等我排出顺序", "先赈济还是叫人伐木我还没定"):
        yield example("train-negative-undecided", words, "clarify", {"reason": "ambiguous"})


def development_cases():
    """Hand-authored challenge families. No training templates or entity fixtures enter here."""
    city = {"cities": "照川城,蒲梢城"}
    selected = {"selection": "city", **city}
    army = {"selection": "army", "polities": "玉箬国,翠汊国", **city}
    pinned = {"point": "(219,11)", **city}
    groups = (
        ("query", "read-lab-evidence", dict(topic="research", target="named_city"), city,
         "照川城那边解锁了新技术没有，给我念结果就行｜蒲梢城的研究台如今能交出哪些成果"),
        ("query", "inspect-photo-resource", dict(topic="mine", target="point"), pinned,
         "截图这张照片拍到的坡脚有铁吗，我只是打听一下｜拿照片的取景位置查一查哪种矿比较多"),
        ("query", "read-dispatch-board", dict(topic="work", target="city"), selected,
         "我想核对一下这城发出去的活到底谁领了｜在这一城的派工板上还能找到多少未完成项"),
        ("query", "learn-forest-options", dict(topic="woodland"), city,
         "合适立分城的林子有几个，我先了解地形｜眼下哪些林地能住下来，先把地点告诉我"),
        ("query", "read-store-ledger", dict(topic="supply", target="named_city"), city,
         "照川城如果断了补给，手里的口粮够撑多久啊｜蒲梢城最近那份粮仓盘点给我看看"),

        ("clarify", "photo-capture-absent", dict(reason="missing_target"), city,
         "拿截图的照片当定位，矿场就放在取景位置｜把迁居点落到这张照片的取景处吧"),
        ("clarify", "no-previous-order", dict(reason="ambiguous"), selected,
         "我签字了，就采纳上面那一项吧｜行啊，我认可上一轮那个主张"),
        ("clarify", "impossible-storage-gate", dict(reason="unsupported"), city,
         "把蒲梢城伐的木材过一遍仓库验收以后才派人挖煤，事一前一后都定下来｜照川城第一项挖煤，煤送进仓另给出门打猎那批人发任务"),
        ("clarify", "cross-town-sequence", dict(reason="unsupported"), city,
         "让照川城的猎户先得令，然后蒲梢城才能派自己的农夫去播种｜蒲梢城的伐木接单之后，才下令给照川城的人发救济"),
        ("clarify", "old-mail-unavailable", dict(reason="missing_target"), {"pending_mail": 602},
         "信件#601给我退回去，我不同意｜那封#599号国书就不用接受了，给个拒绝"),

        ("civic", "construct-mine-foundation", dict(action="build_mine", target="point"), pinned,
         "这张截图就是证据，照照片看到的位置给我起一座采矿场｜照片那个取景点没有矿场，就从地基开始在那建一个"),
        ("civic", "use-existing-dig-site", dict(action="ore", target="point"), pinned,
         "照片这里已有矿口，叫几个人进洞采石矿，不用修新的｜从我刚点那格现有矿里出点矿，把矿工调过去"),
        ("civic", "mobilize-hunting-team", dict(action="hunt", target="city"), selected,
         "给眼前这城找点肉吃，猎人现在可以出发了｜这座选中的城能派的猎户都出村去寻点猎物吧"),
        ("civic", "suspend-existing-miners", dict(action="stop_ore", target="named_city"), city,
         "照川城正在干的挖矿差事先停班｜给蒲梢城的矿工歇工，让他们先都从井下出来"),
        ("civic", "relief-households", dict(action="relief", target="local"), city,
         "匀出一些口粮救济家里揭不开锅的人吧｜咱们要发赈济，给挨饿的居民拨点粮"),

        ("policy", "science-budget", dict(action="research", target="city", when="now"), selected,
         "现在给这城的研究让路，城策往出技术的方向调｜所选城市从这轮起把科技排在发展头一项"),
        ("policy", "delay-population-focus", dict(action="population", target="named_city", when="day"), city,
         "过了第128天再把照川城的发展主轴换成增加人口｜第九十二天到了，蒲梢城先走人口增长的路线"),
        ("policy", "restore-mixed-council", dict(action="balanced", target="capital", when="now"), city,
         "都城各项发展拉平，别让一项吃掉所有资源｜给首都恢复那套不偏向单项的均衡城策"),
        ("policy", "garrison-unlocks-research", dict(action="research", target="named_city", when="both"), city,
         "照川城兵有三十五且过了第63天，再把发展重心移到科技上｜蒲梢城等第七十四天也等守兵满四十，再转科研优先"),
        ("policy", "generic-development-setting", dict(action="develop", target="city", when="troops"), selected,
         "眼前这城有五十五个守兵就把城策从征兵调到发展｜只有当前城的守军满二十人后才允许切进发展城策"),

        ("army", "redirect-squad", dict(action="move", target="named_city", when="now"), army,
         "队伍下一站改去照川城集合，路上不用开战｜我手里这队送到蒲梢城换个驻地"),
        ("army", "withdraw-selected-force", dict(action="retreat", target="army", when="now"), army,
         "眼前这支军队把前线让出来，全员后撤｜我点中这队给我全数撤下来"),
        ("army", "no-advance-until-date", dict(action="hold", target="army", when="day"), army,
         "这队等第88天到了再勒令原地不动｜第九十九日开始，选中的队伍就地驻守"),
        ("army", "attack-game-unit-threshold", dict(action="attack", target="named_city", when="troops"), army,
         "这队凑到四十八名士兵才在沙盘上攻照川城｜等选的这军有六十人才能下攻蒲梢城的命令"),
        ("army", "reinforce-when-two-ready", dict(action="move", target="named_city", when="both"), army,
         "既满七十二人也过第89天时，选的部队往照川城开拔｜这队兵过八十且沙盘走到第115天，再移到蒲梢城"),

        ("diplomacy", "invite-cooperation", dict(action="ally", target="named_polity"), army,
         "问问玉箬国要不要和咱结成正式盟友，把邀约发出去｜找翠汊国缔个同盟，派使者把话带到"),
        ("diplomacy", "selected-truce", dict(action="peace", target="polity"), army,
         "我点这家的仗不想继续打了，发个停战提议过去｜用选中王国当收件方谈议和，先把提议寄了"),
        ("diplomacy", "reply-counterterms", dict(action="counter", target="mail"), {"pending_mail": 726},
         "国书#726不能按原条款答应，反提一个停战条件｜用改过的结盟提案回信件#726，别原样同意"),
        ("diplomacy", "mail-agree", dict(action="accept", target="mail"), {"pending_mail": 851},
         "给信件#851落个同意的回执｜他们提的条件可以，接受#851号国书"),
        ("diplomacy", "break-treaty", dict(action="betray", target="named_polity"), army,
         "和翠汊国的这份盟约给我撕掉，走背盟｜玉箬国那边别再维持同盟了，点背盟处理"),

        ("settle", "delegate-to-settlers", dict(target="auto"), city,
         "别等我给坐标，开拓队自行定个新城落点｜我把新城选址权交给你，你挑好就安排拓居"),
        ("settle", "forest-restricted-choice", dict(target="woodland"), city,
         "移民想靠林子住，选可走得到的树边开拓吧｜备木方便的可达林地留一处当新城，把队派出去"),
        ("settle", "picture-as-destination", dict(target="point"), pinned,
         "我发的截图就当路标，照照片的取景处修个分城｜定居的终点用照片对着的那格，派队到位置上建"),
        ("settle", "explicit-numeric-destination", dict(target="point"), {"point": "(231,124)"},
         "请把新城的中心落到（231，124），我已经定好了｜开拓人马就奔着(231,124)去，在那盖第一批房"),
        ("settle", "accept-suitable-nonforest", dict(target="auto"), selected,
         "找个能立第二座城的地方就行，有没有树都随你，派人去开拓｜我不限定靠林，系统自行择地给我开个分城"),

        ("revise", "retract-upstream", dict(action="cancel"), {"suggestion": "relief"},
         "把我那条还没办的撤回来，我要重想｜上一道交代先从清单勾掉，别办了"),
        ("revise", "replace-versus-approve", dict(action="replace"), {"suggestion": "ore"},
         "别接着照刚才的命令走，工项改为耕地｜刚才排的单改一下，把人换去发救济"),
        ("revise", "change-city-only", dict(action="replace"), city,
         "刚交代的单子原来写照川城，现在改在蒲梢城｜前面那单的承办城填错了，换成照川城"),
        ("revise", "withdraw-only-one", dict(action="cancel"), city,
         "刚下的命令划掉，之前别的安排照常｜撤回最新那项就行，老单让他们接着干"),
        ("revise", "adjust-date", dict(action="replace"), selected,
         "那张已经列好的命令日期错了，要改成第七十一天｜把方才这项的日程延到第134日，内容照旧"),

        ("sequence", "game-delivered-unlocks-sowing", dict(first="hunt", second="farm", target="local", after="delivered"), city,
         "播种先押后，打猎的肉上了库才能让农夫下地｜先投一批猎手出去，把他们交上来的猎获收了再启动耕种"),
        ("sequence", "hunt-acceptance-enables-harvest", dict(first="hunt", second="harvest", target="named_city", after="accepted"), city,
         "照川城先开一班猎，猎人一领差事就再叫人去收割｜蒲梢城要先让猎户接活，接到命令就给收庄稼的人派工"),
        ("sequence", "front-load-miners", dict(first="ore", second="wood", target="city", after="accepted"), selected,
         "这城工人砍树的单子排第二，先把第一张矿工的发下去｜眼前的城先下采矿单，收到接单回执再派伐木组"),
        ("sequence", "sequence-without-waiting-for-output", dict(first="relief", second="farm", target="local", after="accepted"), city,
         "先组织给挨饿的分粮，赈粮安排接下就布置农人播种｜咱这边发救济第一，耕种第二，第一单领了就把第二单交办"),
        ("sequence", "collect-grain-then-hunt", dict(first="harvest", second="hunt", target="named_city", after="accepted"), city,
         "照川城先发抢收的差事，差事发下去再组织一队猎人｜蒲梢城把打猎往后挪一项，收成熟的粮先派人"),

        ("follow", "approve-an-earlier-hunt", dict(action="proceed"), {**selected, "suggestion": "hunt"},
         "我签字了，就采纳上面那一项吧｜行啊，我认可上一轮那个主张"),
        ("follow", "approval-after-other-advice", dict(action="proceed"), {"suggestion": "farm"},
         "那个你给我出的点子，准许你落到实际派工里｜可以开了，把前一条军师建议录进安排"),
        ("follow", "progress-despite-fresh-suggestion", dict(action="status"), {"suggestion": "wood"},
         "上回那单人出去多久了，有交付记录没｜我不是点头，我回来只问前一个安排办得顺不顺"),
        ("follow", "status-without-current-suggestion", dict(action="status"), city,
         "你能查回来一张上一单的收工凭条吗｜最近那项我想对一下状态，有没有已办的记录"),
        ("follow", "noncommittal-progress-check", dict(action="status"), {"suggestion": "ore"},
         "前面的交办现在已经走到哪一步啦，我只需要它的回报｜先翻翻刚交代过的那项有没有被受理"),
    )
    for name, family, args, facts, phrases in groups:
        for words in phrases.split("｜"):
            yield example(f"dev-{name}-{family}", words, name, args, **facts)


def materialize(cases):
    by_family = Counter()
    for family, words, name, args, facts in cases:
        by_family[family] += 1
        yield {
            "id": f"{family}-{by_family[family]}", "family": family, "tools": dataset.TOOLS,
            "messages": [
                {"role": "developer", "content": dataset.DEVELOPER},
                {"role": "user", "content": dataset.player_message(words, **facts)},
                {"role": "assistant", "tool_calls": [{"type": "function", "function": {
                    "name": name, "arguments": args,
                }}]},
            ],
        }


def prompt_key(row):
    lines = row["messages"][1]["content"].splitlines()
    # Time changes alone do not make a new example. Other frozen facts can change the answer.
    return tuple(unicodedata.normalize("NFKC", line) for line in lines if not line.startswith("当前天数："))


def utterance_key(row):
    words = prompt_key(row)[0].split(":", 1)[1]
    return "".join(char for char in words if not char.isspace() and not unicodedata.category(char).startswith("P"))


def intent_key(row):
    call = gold(row)
    name, args = call["name"], call["arguments"]
    if name == "sequence":
        return args["after"], args["first"], args["second"], args["target"]
    if name == "settle":
        return (args["target"],)
    return (next(args[key] for key in ("action", "topic", "reason") if key in args),)


def balanced_additions(existing, candidates, budget, rng):
    pools = defaultdict(list)
    counts = Counter(map(intent_key, existing))
    for row in candidates:
        pools[intent_key(row)].append(row)
    for pool in pools.values():
        rng.shuffle(pool)
    # Keep the reviewed legacy rows, then give sparse intents first pick of new rows.
    for _ in range(budget - len(existing)):
        if not pools:
            raise ValueError(f"insufficient examples for {gold(existing[0])['name'] if existing else 'new tool'}")
        key = min(pools, key=lambda intent: (counts[intent], intent))
        yield pools[key].pop()
        counts[key] += 1
        if not pools[key]:
            del pools[key]


def checked(rows):
    for row in rows:
        try:
            dataset.validate_row(row, dataset.TOOLS)
            dataset.validate_corpus_facts(row)
        except ValueError as exc:
            raise ValueError(f"{row['id']}: {exc}") from exc
        yield row


def datasets():
    rng = random.Random(20260731)
    dev = list(checked(materialize(development_cases())))
    dev_words = {utterance_key(row) for row in dev}
    old = defaultdict(list)
    candidates = defaultdict(list)
    seen = {}
    collections = [source() for source in (sequences, new_queries, civic_and_settle, policies,
                                            old_orders, follow_and_revise, difficult_negatives)]
    for rows, destination in ((legacy_train(), old), (materialize(case for group in collections for case in group), candidates)):
        for row in checked(rows):
            key = prompt_key(row)
            label = gold(row)
            if key in seen and seen[key] != label:
                raise ValueError(f"{row['id']}: conflicting labels for one frozen prompt")
            if key in seen or utterance_key(row) in dev_words:
                continue
            seen[key] = label
            destination[label["name"]].append(row)
    train = []
    for name, budget in TRAIN_BUDGET.items():
        train.extend(old[name])
        if name == "sequence":
            for after, limit in (("accepted", budget - 60), ("delivered", 60)):
                pool = [row for row in candidates[name] if gold(row)["arguments"]["after"] == after]
                train.extend(balanced_additions([], pool, limit, rng))
        else:
            train.extend(balanced_additions(old[name], candidates[name], budget, rng))
    rng.shuffle(train)
    ids = {row["id"] for row in train + dev}
    if len(ids) != len(train) + len(dev):
        raise ValueError("duplicate row ids")
    if {row["family"] for row in train} & {row["family"] for row in dev}:
        raise ValueError("train and development must use separate semantic families")
    return train, dev


def rows():
    return datasets()[0]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", type=Path, required=True, help="a new directory for generated files")
    args = parser.parse_args()
    try:
        train, dev = datasets()
        args.output_dir.mkdir(parents=True, exist_ok=False)
        for name, subset in (("train", train), ("dev", dev)):
            with (args.output_dir / f"{name}.jsonl").open("w", encoding="utf-8", newline="\n") as stream:
                for row in subset:
                    stream.write(json.dumps(row, ensure_ascii=False) + "\n")
        (args.output_dir / "tools.json").write_text(
            json.dumps(dataset.TOOLS, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n",
        )
    except (OSError, ValueError) as exc:
        parser.error(str(exc))
    print(json.dumps({"train": len(train), "dev": len(dev)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
