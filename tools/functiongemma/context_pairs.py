"""Handwritten contrasts for frozen selections, names and places."""

from copy import deepcopy

from dataset import DEVELOPER, TOOLS, player_message, validate_corpus_facts, validate_row


def call(name, **arguments):
    return {"name": name, "arguments": arguments}


def civic(action, target):
    return call("civic", action=action, target=target)


def policy(action, target):
    return call("policy", action=action, target=target, when="now")


def army(action, target):
    return call("army", action=action, target=target, when="now")


def diplomacy(action, target):
    return call("diplomacy", action=action, target=target)


def query(topic, target=None):
    return call("query", topic=topic) if target is None else call("query", topic=topic, target=target)


def example(words, gold, **facts):
    return words, gold, facts


MISSING = call("clarify", reason="missing_target")
AMBIGUOUS = call("clarify", reason="ambiguous")
UNSUPPORTED = call("clarify", reason="unsupported")
POINT_SETTLE = call("settle", target="point")

REED = {"cities": "藤浦城,蒲津城", "polities": "云岫国,雨汀国"}
HARBOR = {"cities": "陶港城,绒沙城", "polities": "烟汐国,棠川国"}
HILL = {"cities": "砾岭城,桐埠城", "polities": "鹤原国,鹿泽国"}
FEN = {"cities": "蒲影城,栗垄城", "polities": "菱泽国,茭湖国"}
FOREST = {"cities": "石榴城,柏岔城", "polities": "枫脊国,黑榆国"}
RIVER = {"cities": "杉埠城,梅涧城", "polities": "澄渚国,浮岚国"}

# Each pair changes a binding or the request while keeping the main subject fixed.
PAIRS = (
    # The same kind of city reference can be bound, empty, or aimed at the wrong entity type.
    ("selected-city-ledger", REED,
     example("我点开的这座城，仓里还能支撑几顿？", query("supply", "city"), selection="city"),
     example("这城的口粮还能吃几顿？", MISSING)),
    ("selected-city-defense", HARBOR,
     example("按眼下的兵力，这座城哪段防线最不好守？", query("defense", "city"), selection="city"),
     example("劳驾看看我选中那座城守不守得住。", MISSING, selection="army")),
    ("selected-city-trend", FEN,
     example("这城这阵子是添了人，还是走了人？", query("trend", "city"), selection="city"),
     example("当前城的人口这一阵涨没涨？", MISSING)),
    ("selected-city-farms", HILL,
     example("报一下所选城市手里的农活进度。", query("civic", "city"), selection="city"),
     example("我选的那座城，农活都干到哪一步了？", MISSING, selection="army")),
    ("selected-city-hunters", FOREST,
     example("这城上一趟出猎有没有带猎物回来？", query("hunt", "city"), selection="city"),
     example("点着的城，猎队这一趟空手回来没？", MISSING)),
    ("selected-city-colony", RIVER,
     example("从这城走的开拓队，现在到哪一步了？", query("colony", "city"), selection="city"),
     example("我挑的那座城，派出去建城的人走到哪里了？", MISSING, selection="army")),
    ("selected-city-overview", HILL,
     example("当前这城有多少人、多少房？给我看一眼。", query("city", "city"), selection="city"),
     example("报一下画面里这座城有多少居民和房子。", MISSING)),
    ("selected-city-soil", FEN,
     example("让这城派人去打理农田。", civic("farm", "city"), selection="city"),
     example("先安排所选城市的农户下地耕种。", MISSING, selection="army")),
    ("selected-city-cut-wheat", HARBOR,
     example("快安排这城收割熟麦。", civic("harvest", "city"), selection="city"),
     example("让当前选中的城赶快收麦。", MISSING)),
    ("selected-city-field", REED,
     example("请给此城增加些耕地。", civic("expand_field", "city"), selection="city"),
     example("给我挑着的那座城多开点田地。", MISSING, selection="army")),
    ("selected-city-stop-industry", FOREST,
     example("这城的工业先缓一缓。", civic("stop_industry", "city"), selection="city"),
     example("先暂停我所选城市的工业。", MISSING)),
    ("selected-city-aid", RIVER,
     example("给选中城市组织口粮救济。", civic("relief", "city"), selection="city"),
     example("赶紧给这座城筹粮救急。", MISSING, selection="army")),
    ("selected-city-miners", FEN,
     example("把这城的矿工叫回来。", civic("stop_ore", "city"), selection="city"),
     example("选中的城先把采矿停了。", MISSING)),
    ("selected-city-timber", HILL,
     example("先停掉这座城的伐木活。", civic("stop_wood", "city"), selection="city"),
     example("所选城市的伐木工作先打住吧。", MISSING, selection="army")),
    ("selected-city-muster", RIVER,
     example("请把此城的城策调到征兵。", policy("muster", "city"), selection="city"),
     example("把当前城的政策换成征兵。", MISSING)),
    ("selected-city-defend", REED,
     example("将这城的城策设为守城。", policy("defend", "city"), selection="city"),
     example("把选中的城市政策改成守城吧。", MISSING, selection="army")),
    ("selected-city-expand", FOREST,
     example("把选中的城由守城改成扩张。", policy("expand", "city"), selection="city"),
     example("让此城把政策调到扩张。", MISSING)),
    ("selected-city-army-destination", HARBOR,
     example("派第56军增援这座城。", army("move", "city"), selection="city"),
     example("叫部队#56调往当前城。", MISSING, selection="army")),
    ("selected-army-named-destination", RIVER,
     example("派这支部队支援梅涧城。", army("move", "named_city"), selection="army"),
     example("把选中的军队调去梅涧城。", MISSING, selection="city")),
    ("selected-army-move-by-number", FEN,
     example("让部队#83增援栗垄城。", army("move", "named_city")),
     example("把这支军队派往栗垄城。", MISSING)),

    # Explicit names can override a selection. An absent name never falls back to it.
    ("named-city-supply", REED,
     example("蒲津城吃饭的家底有多厚？报一下粮数。", query("supply", "named_city"), selection="city"),
     example("藤西城眼下还有多少粮？", MISSING, selection="city")),
    ("named-city-description", HARBOR,
     example("陶港城多大了？把居民和房舍数报一下。", query("city", "named_city"), selection="army"),
     example("青瓷城现在住了几户人家？", MISSING, selection="army")),
    ("named-city-defense", HILL,
     example("看看桐埠城有什么守城家底。", query("defense", "named_city")),
     example("柏堤城的守备有多少人可用？", MISSING)),
    ("named-city-trend", FEN,
     example("半个月来栗垄城的粮和人都在涨吗？", query("trend", "named_city"), selection="city"),
     example("翻一翻苔洲城最近的口粮涨跌。", MISSING, selection="city")),
    ("named-city-workers", FOREST,
     example("柏岔城那批木材入库没有？", query("civic", "named_city"), selection="city"),
     example("斑鸠城刚伐的木材收进仓没有？", MISSING, selection="city")),
    ("named-city-hunt-report", RIVER,
     example("查下梅涧城猎队这一回带了多少肉回来。", query("hunt", "named_city")),
     example("我想知道燕矶城的猎队带猎物回来没。", MISSING)),
    ("named-city-wheat", HILL,
     example("麻烦让桐埠城的人去割麦。", civic("harvest", "named_city"), selection="city"),
     example("叫棠驿城的人收熟麦吧。", MISSING, selection="city")),
    ("named-city-aid", HARBOR,
     example("给绒沙城筹些口粮救急。", civic("relief", "named_city"), selection="city"),
     example("眼下先给柳礁城安排粮食救济。", MISSING, selection="city")),
    ("named-city-stop-ore", FEN,
     example("让栗垄城停下采煤。", civic("stop_ore", "named_city"), selection="army"),
     example("把长荷城的矿工召回来。", MISSING, selection="army")),
    ("named-city-wood", REED,
     example("叫蒲津城去弄些木材。", civic("wood", "named_city"), selection="city"),
     example("让蒲墩城派些人去伐木。", MISSING, selection="city")),
    ("named-city-policy-muster", FOREST,
     example("现在把柏岔城的政策设为征兵。", policy("muster", "named_city")),
     example("把漆谷城的城策调成征兵。", MISSING)),
    ("named-city-policy-defend", RIVER,
     example("把梅涧城的城策从征兵改为守城。", policy("defend", "named_city"), selection="city"),
     example("先给荻水城切换到守城。", MISSING, selection="city")),
    ("named-city-choice", HILL,
     example("请把桐埠城城策改为扩张。", policy("expand", "named_city"), selection="city"),
     example("桐埠城跟砾岭城挑一座改成扩张，我没说定哪座。", AMBIGUOUS, selection="city")),
    ("named-city-after-reload", {"polities": "云岫国,雨汀国"},
     example("把银堤城的城情给我过一遍。", query("city", "named_city"), cities="银堤城,松渡城"),
     example("报一下银堤城现在的人口和归属。", MISSING, cities="棘溪城,松渡城")),

    # The raw text names a capture source, but only the frozen fact proves a location exists.
    ("photo-found-new", HARBOR,
     example("在照片里的位置建一座新城吧。", POINT_SETTLE, point="(76,144)"),
     example("就去照片里建个新城吧。", MISSING)),
    ("photo-colony-outpost", HILL,
     example("请在照片中开拓新城。", POINT_SETTLE, point="(157,84)", selection="city"),
     example("新城就建在那张照片的取景点吧。", MISSING, selection="city")),
    ("photo-found-settlers", REED,
     example("派开拓队去照片里的位置。", POINT_SETTLE, point="(61,205)", selection="army"),
     example("把开拓队派到照片的取景位置。", MISSING, selection="army")),
    ("photo-mine-iron", FOREST,
     example("让矿工到照片里那块地挖些铁矿。", civic("ore", "point"), point="(151,116)", selection="city"),
     example("照着照片的取景点安排人采铁矿吧。", MISSING, selection="city")),
    ("photo-mine-coal", RIVER,
     example("照片里那处煤矿就安排人挖吧。", civic("ore", "point"), point="(102,136)", selection="city"),
     example("叫人到照片上那片地挖煤。", MISSING, selection="city")),
    ("photo-timber", HILL,
     example("派人去照片里的林子采集木材。", civic("wood", "point"), point="(45,98)", selection="city"),
     example("叫工人去照片里那片林子伐木吧。", MISSING, selection="city")),
    ("photo-area-sow", FEN,
     example("请在照片中那片田补种。", civic("farm", "point"), point="(64,39)", selection="city"),
     example("照片里这块地安排农户播种吧。", MISSING, selection="city")),
    ("photo-area-reap", HARBOR,
     example("把照片中那块田的熟麦收割了吧。", civic("harvest", "point"), point="(116,142)", selection="city"),
     example("麻烦派人到照片对着的地块收麦。", MISSING, selection="city")),
    ("pin-found", RIVER,
     example("在我点的位置开拓新城。", POINT_SETTLE, point="(165,103)", selection="army"),
     example("就把分城放在我刚点的地方。", MISSING, selection="army")),
    ("pin-settlers", FOREST,
     example("请派出开拓队到我点的地块。", POINT_SETTLE, point="(97,188)", selection="city"),
     example("让人到我点选的那个位置立城。", MISSING, selection="city")),
    ("pin-wood", FEN,
     example("叫伐木工去我点的地方砍树。", civic("wood", "point"), point="(105,100)", selection="city"),
     example("麻烦去我刚点中的那片林子锯木头。", MISSING, selection="city")),
    ("pin-ore", HILL,
     example("在我刚点的坑边安排矿工采煤。", civic("ore", "point"), point="(180,123)", selection="city"),
     example("采矿的人去我点过的地块吧。", MISSING, selection="city")),
    ("pin-seed", REED,
     example("让农户去我点的地方播种。", civic("farm", "point"), point="(76,73)", selection="city"),
     example("去刚点选的位置安排人补种吧。", MISSING, selection="city")),
    ("pin-harvest", FOREST,
     example("去我点的那块田收一下熟麦。", civic("harvest", "point"), point="(68,53)", selection="city"),
     example("帮我收了刚点那块地里的麦子。", MISSING, selection="city")),
    ("pin-or-removed-area-wood", HARBOR,
     example("派工人去我点选的地块采集木材。", civic("wood", "point"), point="(108,96)", selection="city"),
     example("把我圈起来的那片林子安排人砍树吧。", UNSUPPORTED, selection="city")),
    ("pin-or-removed-area-harvest", FEN,
     example("将我点选的那块田里的熟麦收割了吧。", civic("harvest", "point"), point="(124,68)", selection="city"),
     example("叫人去我框选的麦田收麦。", UNSUPPORTED, selection="city")),
    ("coordinate-found", HILL,
     example("请在（143，91）建立分城。", POINT_SETTLE, point="(143,91)"),
     example("去（143，-91）建一座新城吧。", MISSING)),
    ("coordinate-mine", FOREST,
     example("请派矿工到(168,72)开采铁矿。", civic("ore", "point"), point="(168,72)", selection="city"),
     example("让矿工去(168,-72)挖铁矿吧。", MISSING, selection="city")),
    ("coordinate-choice", RIVER,
     example("在(83,147)派出开拓队。", POINT_SETTLE, point="(83,147)", selection="city"),
     example("在(83,147)还是(124,132)建分城？我还没挑好。", AMBIGUOUS, selection="city")),
    ("photo-conflicts-with-pin", REED,
     example("在照片里的点建个分城。", POINT_SETTLE, point="(117,106)", selection="city"),
     example("去照片里开新城还是去我点的地方？地点还没定。", AMBIGUOUS, selection="city")),
    ("photo-no-field-expansion", HILL,
     example("安排农户在照片里那块田播种。", civic("farm", "point"), point="(91,106)", selection="city"),
     example("请把照片里的地块指定为新开的农田。", UNSUPPORTED, point="(91,106)", selection="city")),
    ("site-needs-point-for-settlement", FOREST,
     example("到我点的位置派开拓队。", POINT_SETTLE, point="(109,172)", selection="city"),
     example("往山脚下派开拓队建城。", MISSING, selection="city")),

    # The selected polity comes from a selected city or army, and mailing needs an open letter.
    ("selected-polity-overview", HILL,
     example("我选中了他们一支军队，给我讲讲这个王国的情况吧。", query("polity", "polity"), selection="army"),
     example("给我看看选中的王国现在是什么底子。", MISSING)),
    ("selected-polity-city-owner", RIVER,
     example("这座城是哪个国家的？把这个王国的情况捋一下。", query("polity", "polity"), selection="city"),
     example("我点的这城背后那个王国有多大？", MISSING)),
    ("selected-polity-ally", FOREST,
     example("向选中的王国发送结盟邀请。", diplomacy("ally", "polity"), selection="city"),
     example("给这个王国发结盟请求。", MISSING)),
    ("selected-polity-peace", FEN,
     example("给选中的国家发送求和信。", diplomacy("peace", "polity"), selection="army"),
     example("向所选的王国求和吧。", MISSING)),
    ("selected-polity-warning", HARBOR,
     example("向这个国家发送威胁信。", diplomacy("threat", "polity"), selection="city"),
     example("给所选王国发一封威胁信。", MISSING)),
    ("named-polity-overview", REED,
     example("不管我点着哪儿，先说说雨汀国的国情。", query("polity", "named_polity"), selection="city"),
     example("乌荷国如今还有几座城？", MISSING, selection="city")),
    ("named-polity-ally", HILL,
     example("请向鹿泽国发送结盟邀请。", diplomacy("ally", "named_polity"), selection="army"),
     example("向枣漠国发结盟请求。", MISSING, selection="army")),
    ("named-polity-peace", HARBOR,
     example("现在给棠川国发送求和信。", diplomacy("peace", "named_polity"), selection="city"),
     example("请向杞岸国求和。", MISSING, selection="city")),
    ("named-polity-vassal", FEN,
     example("要求茭湖国成为附庸。", diplomacy("vassal", "named_polity")),
     example("让蔓谷国成为我们的附庸。", MISSING)),
    ("named-polity-choice", FOREST,
     example("请与黑榆国结盟。", diplomacy("ally", "named_polity"), selection="city"),
     example("黑榆国和枫脊国挑一个发结盟邀请，我还没选。", AMBIGUOUS, selection="city")),
    ("mail-accept-explicit", REED,
     example("同意＃９６２号国书吧。", diplomacy("accept", "mail"), pending_mail=962),
     example("同意手头那封国书吧。", MISSING, pending_mail=962)),
    ("mail-accept-stale", RIVER,
     example("请接受信件#533。", diplomacy("accept", "mail"), pending_mail=533),
     example("我同意信件#532上的条件，发回去吧。", MISSING, pending_mail=533)),
    ("mail-reject-explicit", HILL,
     example("现在驳回#406号国书。", diplomacy("reject", "mail"), pending_mail=406, selection="city"),
     example("把他们上回寄来的那封国书驳回吧。", MISSING, pending_mail=406, selection="city")),
    ("mail-counter-proposal", FOREST,
     example("反提国书#721，改提求和。", diplomacy("counter", "mail"), pending_mail=721),
     example("对刚收到的那封信反提求和吧。", MISSING, pending_mail=721)),
    ("mail-which-one", HARBOR,
     example("拒绝信件#589吧。", diplomacy("reject", "mail"), pending_mail=589),
     example("拒绝信件#589还是信件#590？我还没决定回哪封。", AMBIGUOUS, pending_mail=589)),
    ("mail-read-or-reply", FEN,
     example("看一下信箱里有没有等回话的国书。", query("mail"), selection="army"),
     example("给那封等回复的国书回个同意。", MISSING, selection="army")),

    # A clear consultation stays read-only even when its target would support an action.
    ("consult-selected-mining", FEN,
     example("给这城派人开采铁矿吧。", civic("ore", "city"), selection="city"),
     example("只查这城的铁矿工单，开采到哪一步了？", query("civic", "city"), selection="city")),
    ("consult-named-relief", HARBOR,
     example("给陶港城安排口粮救济。", civic("relief", "named_city"), selection="city"),
     example("陶港城到了需要救济口粮的地步吗？我先问问。", query("supply", "named_city"), selection="city")),
    ("consult-guards", FOREST,
     example("现在把柏岔城的城策调成守城。", policy("defend", "named_city"), selection="city"),
     example("柏岔城适合把城策调成守城吗？先看看它的守备。", query("defense", "named_city"), selection="city")),
    ("consult-hunters", HILL,
     example("让桐埠城的猎队收队吧。", civic("stop_hunt", "named_city"), selection="city"),
     example("先不叫回猎队，桐埠城的猎手这趟打到什么了？", query("hunt", "named_city"), selection="city")),
    ("consult-industry", RIVER,
     example("现在安排梅涧城复产。", civic("resume_industry", "named_city")),
     example("梅涧城的工业复产了没有？我就查个进度。", query("civic", "named_city"))),
    ("consult-selected-harvest", REED,
     example("给这城安排收割庄稼。", civic("harvest", "city"), selection="city"),
     example("这城的庄稼已经收了多少？先给我看看进度。", query("civic", "city"), selection="city")),
    ("consult-polity", FOREST,
     example("请给黑榆国发送求和信。", diplomacy("peace", "named_polity"), selection="city"),
     example("先说说黑榆国的情况，我想判断和他们求和合不合适。", query("polity", "named_polity"), selection="city")),
    ("consult-paused-expansion", HARBOR,
     example("咱们暂停往外建新城吧。", civic("hold", "local"), selection="city"),
     example("我先查一查外出建城的进展，这事现在是停着的吗？", query("colony"), selection="city")),
    ("consult-photo-keeps-location", FEN,
     example("在照片中建立新城吧。", POINT_SETTLE, point="(82,110)", selection="city"),
     example("照片里这个位置我先留着，查一下已经出门的开拓队到哪了。", query("colony"), point="(82,110)", selection="city")),
    ("consult-local-supply", RIVER,
     example("给杉埠城的居民安排粮食救荒。", civic("relief", "named_city")),
     example("我先问问粮食够不够吃，缺到哪种程度。", query("supply"))),
    ("consult-mine-at-pin", REED,
     example("安排工人去我刚点的位置挖矿。", civic("ore", "point"), point="(92,88)", selection="city"),
     example("矿工先照常干，我只查这城的采矿进度。", query("civic", "city"), selection="city")),
    ("consult-global-defense", HILL,
     example("请把首都政策设为守城。", policy("defend", "capital")),
     example("眼下咱们整体的守备薄不薄？我先看看防线。", query("defense"))),
    ("consult-selected-or-global", FOREST,
     example("我想查全境的口粮收支，给个总数吧。", query("supply"), selection="army"),
     example("只查我选的那座城每日的口粮收支。", MISSING, selection="army")),
    ("capital-or-selected", FEN,
     example("给都城的城策设为征兵。", policy("muster", "capital")),
     example("把我选着的那座城调成征兵。", MISSING)),
    ("named-city-or-ground", RIVER,
     example("安排杉埠城的农户去割麦。", civic("harvest", "named_city")),
     example("让农户去那边的田收割。", MISSING)),
    ("local-or-explicit-place", {"cities": "贝丘城", "polities": "云岫国,雨汀国"},
     example("让农户下地补种吧。", civic("farm", "local")),
     example("叫农户去我点的地块补种。", MISSING)),
    ("local-or-selected-city", {"cities": "枇溪城", "polities": "枫脊国,黑榆国"},
     example("让人出去抓些野兔回来。", civic("hunt", "local")),
     example("让选中的城市派猎手抓些野兔吧。", MISSING)),
)


def rows():
    """Return validated training rows with the same shape as dataset.load_rows()."""
    training = []
    for index, (suffix, scene, first, second) in enumerate(PAIRS):
        family = f"context_pairs-{suffix}"
        for number, (words, gold, facts) in enumerate((first, second), start=1):
            context = {"day": (index * 7) % 61, **scene, **facts}
            row = {
                "id": f"{family}-{number}",
                "family": family,
                "tools": TOOLS,
                "messages": [
                    {"role": "developer", "content": DEVELOPER},
                    {"role": "user", "content": player_message(words, **context)},
                    {"role": "assistant", "tool_calls": [
                        {"type": "function", "function": deepcopy(gold)},
                    ]},
                ],
            }
            try:
                validate_row(row, TOOLS)
                validate_corpus_facts(row)
            except ValueError as exc:
                raise ValueError(f"{row['id']}: {exc}") from exc
            training.append(row)
    return training
