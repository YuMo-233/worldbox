"""Handwritten, independent examples for the read-only trial planner."""

import json


SYSTEM = (
    "你是试玩顾问，只输出含kind、query、target、evidence、text的JSON。"
    "remaining>0才可用query查一项，只选queries和targets内的值，evidence=[]且text为空。"
    "澄清用ask，结论用advice，二者query、target留空。"
    "evidence只填已知编号，advice至少引用一项。勿猜测或代执行。"
)

_QUERIES = {
    "work": "存粮、日耗、工单及入库",
    "research": "科技点数、上限和研究周期",
    "colony": "开拓条件和落点预览",
}


def _row(question, kind, *, query="", target="", targets=("current",),
         remaining=2, facts=(), evidence=(), text=""):
    request = {
        "player": question,
        "queries": _QUERIES,
        "facts": dict(facts),
        "remaining": remaining,
        "targets": list(targets),
    }
    arguments = {
        "kind": kind,
        "query": query,
        "target": target,
        "evidence": list(evidence),
        "text": text,
    }
    return {
        "system": SYSTEM,
        "user": json.dumps(request, ensure_ascii=False, separators=(",", ":")),
        "assistant": json.dumps(arguments, ensure_ascii=False, separators=(",", ":")),
    }


def training_rows() -> list[dict[str, str]]:
    """Return fresh training rows with compact JSON assistant messages."""
    return [
        _row("这城昨天派去收割的人交粮了吗？帮我核一下。", "query",
             query="work", target="current"),
        _row("本城现在几天涨一格科技？", "query",
             query="research", target="current"),
        _row("甲城是a，乙城是b。我要比研究周期，甲城的有了，查下乙城。", "query",
             query="research", target="b", targets=("a", "b"), remaining=1,
             facts=(("e1", "甲城每4天加1点"),)),
        _row("甲城是a，乙城是b。先查甲城粮仓和日耗，我想和乙城对照。", "query",
             query="work", target="a", targets=("a", "b")),
        _row("地图上的标点从本城过去行不行？只看能否开拓。", "query",
             query="colony", target="point", targets=("current", "point")),
        _row("只问条件：现在从这城出发开拓，留多少粮才够？", "query",
             query="colony", target="current"),
        _row("上回报的存粮过时了，刚过了一天，按这城现状重查。", "query",
             query="work", target="current", facts=(("e1", "昨日报告存粮70份"),)),
        _row("发展方向刚改过。上回说四天一点，现在呢？", "query",
             query="research", target="current", facts=(("e1", "改方向前每4天加1点"),)),
        _row("刚才那座城研究多快？界面没选城，我也忘了名字。", "ask",
             targets=(), text="你要查哪座城？可以先在地图上选中它。"),
        _row("帮我看看我说的那块地能不能落脚。我还没标点。", "ask",
             text="请先在地图上标出你想查的落点。"),
        _row("甲乙哪个更稳？", "ask",
             targets=("a", "b"), text="你更在意口粮、在办工单，还是研究进度？"),
        _row("全城今晚粮耗减半，就照这个目标来。", "ask",
             facts=(("e1", "本轮无法设置全城粮耗"),), evidence=("e1",),
             text="本轮无法直接调整粮耗。你要先核对本城日耗和存粮吗？"),
        _row("给缺粮的那边想个办法。两座城我都没选。", "ask",
             targets=(), text="你指哪座城？选定后可以先查它的存粮和日耗。"),
        _row("今早另一城粮仓究竟有多少？这轮查完了吗？", "ask",
             targets=("a", "b"), remaining=0, facts=(("e1", "只取得甲城粮仓数据"),),
             evidence=("e1",), text="这轮只查到甲城。要下一轮继续查乙城吗？"),
        _row("明早粮入仓时提醒我一声。", "ask",
             facts=(("e1", "试玩没有预约通知"),), evidence=("e1",),
             text="试玩没有预约通知。要现在查看这单进展吗？"),
        _row("把那批东西查一下。", "ask",
             text="你指哪座城的哪一批？比如待入仓的田粮或木材。"),
        _row("按研究速度，这俩先顾哪座？", "advice",
             targets=("a", "b"), remaining=0,
             facts=(("e1", "甲城每3天加1点"), ("e2", "乙城每5天加1点")),
             evidence=("e1", "e2"), text="按当前研究间隔，先顾甲城。甲城每3天一点，乙城每5天一点。"),
        _row("两边都先不收粮，哪边能撑更久？", "advice",
             targets=("a", "b"), remaining=0,
             facts=(("e1", "甲城粮30日耗5"), ("e2", "乙城粮36日耗9")),
             evidence=("e1", "e2"), text="按当前日耗，甲城够6天，乙城够4天，甲城撑得更久。"),
        _row("工单上说在回程，粮拿到了吗？", "advice",
             facts=(("e1", "收割组携粮返程，仓库还没收到"),),
             evidence=("e1",), text="收割组带着粮在回城，粮仓还没收到。"),
        _row("上轮说等猎人回来再播种，现在等到哪步了？", "advice",
             facts=(("e1", "猎获已交清，后续播种等待登记"),),
             evidence=("e1",), text="猎获已交清，播种还在等待登记。"),
        _row("能保证下次收成前有吃的吗？", "advice",
             facts=(("e1", "存粮24份，日耗6份"), ("e2", "下次收获日未知")),
             evidence=("e1", "e2"), text="按现在日耗，存粮够4天。收获日未定，能否撑到那天还未知。"),
        _row("早上缺粮出发不了。现在呢？", "advice",
             facts=(("e1", "早上粮80份"), ("e2", "现粮104份，出发需100份，其他条件待核")),
             evidence=("e2",), text="现在粮够了。其他出发条件还要核对。"),
        _row("午前说可以去，现在还是照旧吗？", "advice",
             facts=(("e1", "午前落点可达"), ("e2", "最新勘查：去原落点的路已中断")),
             evidence=("e2",), text="最新勘查显示旧路中断。出发前先另查可达落点。"),
        _row("现在这笔余粮还能多换一点研究吗？", "advice",
             facts=(("e1", "科技已达本城上限"), ("e2", "余粮够加点所需数量")),
             evidence=("e1",), text="本城科技已到上限，现在用余粮也加不了点。"),
        _row("这一轮耕种到底有没有安排上？", "advice",
             facts=(("e1", "农务回执：耕种登记成功，等待派工"),),
             evidence=("e1",), text="耕种已登记，居民还在等派工。"),
        _row("今天田里一共进仓多少？", "advice",
             facts=(("e1", "当天入库：田粮12份，猎获5份"),),
             evidence=("e1",), text="今天田粮实际入库12份。"),
        _row("旧记录写着缺人，这单还卡着吗？", "advice",
             facts=(("e1", "旧记录：无人接单"), ("e2", "最新回执：两名居民已到场")),
             evidence=("e2",), text="最新回执显示两名居民已到场，可以继续看现场进度。"),
        _row("地图圈出来那户搬过去了吗？", "advice",
             facts=(("e1", "搬迁队已出发，还有8格到达"),),
             evidence=("e1",), text="搬迁队已出发，离落点还有8格。"),
        _row("今天没见人下田，是工单丢了吗？", "advice",
             facts=(("e1", "耕种单仍在，暂缺可用劳力"),),
             evidence=("e1",), text="耕种单还在，暂时缺劳力。"),
        _row("预算里说能收20份，实收呢？", "advice",
             facts=(("e1", "预计收20份"), ("e2", "收割结束，实收入库16份")),
             evidence=("e2",), text="收割已结束，实收入库16份。"),
        _row("两边都到了研究上限，哪个还能攒科技？", "advice",
             targets=("a", "b"), remaining=0,
             facts=(("e1", "甲城4/4点"), ("e2", "乙城6/6点")),
             evidence=("e1", "e2"), text="两城科技都已达上限，暂时都无法继续积累。"),
        _row("帮我确认刚才那单停了没有。", "advice",
             facts=(("e1", "停工请求已提交，服务端尚未返回结果"),),
             evidence=("e1",), text="停工请求已提交，是否停工还要等服务端回执。"),
    ]
