#!/usr/bin/env python3
# Item 304 云端门禁：终局结算 / 成就 UI 的结构判据。

# 只读产品自己打的两路读数（[worldbox] 终局结算探针 那 5 行），不读像素。
# 每行都带根矩形 + 视口 + 语义字段，门禁拿它算：
#   1. 三块在 / 不在（数据没到就一块都不画，空态不是异常）；
#   2. 五种形态各画对（末国 / 时限 / 空态 / 成就列表 / 提示）；
#   3. 两块 UI 装得下且不重叠（居中栏与右栏的间隙、提示不与面板打架）。
import argparse, os, re, sys

RECT_RE = re.compile(r"根rect=\(([-\d.]+),([-\d.]+),([-\d.]+),([-\d.]+)\)")
VP_RE = re.compile(r"视口=(\d+)x(\d+)")
MODE_RE = re.compile(r"模式=(\S+)")
PREVIEW_RE = re.compile(r"预览=(\S+)")
EMPTY_RE = re.compile(r"空态=(\S+)")
SCORE_RE = re.compile(r"积分行=(\d+)")
CHR_RE = re.compile(r"年表行=(\d+)")
DONE_RE = re.compile(r"已达成=(\d+)/(\d+)")
ROWS_RE = re.compile(r"行=\[(.*)\]\s*$")
N_RE = re.compile(r"条数=(\d+)")
TEXT_RE = re.compile(r"文字=\[(.*)\]\s*$")
QUEUE_RE = re.compile(r"队列=\[(.*?)\]")
FIELD_RE = re.compile(r"胜者=\[(.*?)\] 对手=\[(.*?)\] 天数=\[(.*?)\]")
MSG_RE = re.compile(r"文案=\[(.*?)\]\s+成就=")
KIND_RE = re.compile(r"结算数据=\{(.*?)\}")
# 布局探针（在场各块 + 快捷栏的真矩形）：门禁自己再算一遍相交，不只信 Java 报的 交叠=[]。
# 少读一块就等于把「成就被建城放置框压住」这种事故漏过去 —— 640×360 那张截图就是这么红起来的。
LAYOUT_RE = re.compile(r"布局 .*?结算=(\([^)]*\)|\(无\)) 日志=(\([^)]*\)|\(无\)) "
                       r"成就=(\([^)]*\)|\(无\)) 提示=(\([^)]*\)|\(无\)) "
                       r"放置=(\([^)]*\)|\(无\)) 选中=(\([^)]*\)|\(无\)) "
                       r"快捷栏=(\([^)]*\)|\(无\))")
BOX_RE = re.compile(r"\(([-\d.]+),([-\d.]+),([-\d.]+),([-\d.]+)\)")
PLACEHOLDER_RE = re.compile(r"占位可见=(\S+)")
DEMO_RE = re.compile(r"演示标=\[(.*?)\]")
LAST_BOTTOM_RE = re.compile(r"末行底=([-\d.]+)")
# 年表逐行读数（天数/事件/政体）：事件名必须是真的译名，不能是短横或 city_founded 这种标识符
CHRON_RE = re.compile(r"年表=\[(.*?)\]")
BLOCKS = ("结算", "日志", "成就", "提示", "放置", "选中")
# 两两全组合，不手写：加一块自动进组合，避免「加了新块忘了加对」这种假绿。
# 例外只有一对：结算面板是终局覆盖层（游戏结束那一刻才出现），建城放置框属于进行中的建城预览 ——
# 真实玩法里两者不会同时在场；云端场景为了验「成就 / 提示给放置框让位」，让放置框一直挂着，这一对
# 就必然相交，所以只做诊断（打印，不判红）。其余每一对都必须为空：日志与选中面板是常驻 HUD，
# 跟放置框撞上就是布局 bug，不许再当例外糊过去。
PAIR_DIAGNOSTIC = {("结算", "放置")}
PAIRS = tuple((BLOCKS[i], BLOCKS[j])
              for i in range(len(BLOCKS))
              for j in range(i + 1, len(BLOCKS))
              if (BLOCKS[i], BLOCKS[j]) not in PAIR_DIAGNOSTIC)
# 各态都得出图：没有「这一态不截图」的例外（以前 expired 传 None 就漏了检查）。
EXPECTED_STATES = ("clear", "last", "time", "empty", "ach", "toast", "expired")


class Check:
    def __init__(self):
        self.passed = 0
        self.failed = []

    def ok(self, msg):
        self.passed += 1
        print("  [有] " + msg)

    def bad(self, msg):
        self.failed.append(msg)
        print("  【红】" + msg)


def load_blocks(readings):
    blocks = {}
    if not os.path.exists(readings):
        return blocks
    tag = None
    cur = []
    with open(readings, encoding="utf-8") as fh:
        for raw in fh:
            line = raw.rstrip("\n")
            if line.startswith("### "):
                if tag:
                    blocks.setdefault(tag, {})[state] = "\n".join(cur).strip()
                parts = line[4:].split(" ", 1)
                tag, state = parts[0], parts[1]
                cur = []
            elif tag and line.strip():
                cur.append(line.strip())
    if tag:
        blocks.setdefault(tag, {})[state] = "\n".join(cur).strip()
    return blocks


def grab(block, prefix):
    for line in block.split("\n"):
        if line.startswith(prefix):
            return line
    return ""


def rect_of(line):
    m = RECT_RE.search(line)
    if not m:
        return None
    return tuple(float(v) for v in m.groups())


def fit_check(check, name, line, vw=None, vh=None):
    rect = rect_of(line)
    if rect is None:
        check.bad(name + "：读不到根矩形（" + (line[:60] or "空") + "）")
        return None
    if vw is None or vh is None:
        vp = VP_RE.search(line)
        if vp is None:
            check.bad(name + "：读不到视口（" + (line[:40] or "空") + "）")
            return None
        vw, vh = int(vp.group(1)), int(vp.group(2))
    x, y, w, h = rect
    if w <= 0 or h <= 0:
        check.bad(name + "：根矩形没内容（%.1f,%.1f,%.1f,%.1f）" % rect)
        return rect
    slack = 0.5
    if x < -slack or y < -slack or x + w > vw + slack or y + h > vh + slack:
        check.bad(name + "：%.0fx%.0f 里越界 root=(%.1f,%.1f,%.1f,%.1f)" % (vw, vh, x, y, w, h))
        return rect
    check.ok(name + "：装得下 %.0fx%.0f root=(%.1f,%.1f,%.1f,%.1f)" % (vw, vh, x, y, w, h))
    return rect


def boxes_of(line):
    """把布局探针那几块矩形拆出来（结算/日志/成就/提示/放置/选中 + 快捷栏）；缺的直接置 None。"""
    m = LAYOUT_RE.search(line)
    if not m:
        return None
    out = {}
    for name, raw in zip(BLOCKS + ("快捷栏",), m.groups()):
        bm = BOX_RE.search(raw)
        box = tuple(float(v) for v in bm.groups()) if bm else None
        # 零尺寸矩形当「没画」：文档建出来了但 display:none / 还没布过局时根矩形是 (0,0,0,0)，
        # 当成在屏上会让「这一态该不该画这块」判定整个走偏（门禁报过 选中=(0,0,0,0)）。
        if box is not None and (box[2] <= 0.5 or box[3] <= 0.5):
            box = None
        out[name] = box
    return out


def overlap(a, b, slack=0.5):
    if a is None or b is None:
        return False
    return (a[0] < b[0] + b[2] - slack and a[0] + a[2] > b[0] + slack
            and a[1] < b[1] + b[3] - slack and a[1] + a[3] > b[1] + slack)


def layout_checks(check, tag, state, block, vw, vh):
    """在场各块两两不压 + 不压快捷栏 + 不出视口 + 子块末行没被自身下沿裁掉。"""
    line = grab(block, "布局 ")
    if not line:
        check.bad("%s/%s：读不到布局探针（各块矩形没打出来）" % (tag, state))
        return
    if "来源=无" in line:
        if state == "clear":
            check.ok("%s/clear：各块一条都没画（没有空盒子占位）" % tag)
        else:
            check.bad("%s/%s：布局探针没打出来（%s）" % (tag, state, line[:50]))
        return
    boxes = boxes_of(line)
    if boxes is None:
        check.bad("%s/%s：布局探针格式不对（%s）" % (tag, state, line[:70]))
        return
    if state == "clear":
        # 空态只要求「跟终局数据绑定的三块」都不在：日志是常驻事件日志、放置框是场景一直挂着的
        # 建城预览、选中面板是选择器 —— 它们本来就在屏上，与结算数据无关，不该算「画了东西」。
        drawn = {n: boxes[n] for n in ("结算", "成就", "提示") if boxes[n] is not None}
        if drawn:
            check.bad("%s/clear：没数据却画了块（%s）" % (tag, drawn))
        else:
            check.ok(
                "%s/clear：结算/成就/提示一块都没画（日志与放置框是常驻 HUD，不算）" % tag)
        return
    if all(boxes[n] is None for n in BLOCKS):
        check.bad("%s/%s：各块一块都没画（空态之外不该这样）" % (tag, state))
        return
    clashes = ["%s-%s" % pair for pair in PAIRS if overlap(boxes[pair[0]], boxes[pair[1]])]
    diagnosed = ["%s-%s" % pair for pair in PAIR_DIAGNOSTIC
                 if overlap(boxes[pair[0]], boxes[pair[1]])]
    shown = {n: boxes[n] for n in BLOCKS if boxes[n] is not None}
    if clashes:
        check.bad("%s/%s：块互相压（%s） %s"
                  % (tag, state, "、".join(clashes), shown))
    else:
        check.ok("%s/%s：在场各块两两不压（%s）" % (tag, state, shown))
    if diagnosed:
        check.ok("%s/%s：已知同场残留（诊断，不判红）：%s"
                 % (tag, state, "、".join(diagnosed)))
    onbar = [n for n in BLOCKS if overlap(boxes[n], boxes["快捷栏"])]
    if onbar:
        check.bad("%s/%s：压到快捷栏了（%s，快捷栏 %s）" % (tag, state, "、".join(onbar), boxes["快捷栏"]))
    else:
        check.ok("%s/%s：各块都给快捷栏让开了一条带子（快捷栏 %s）" % (tag, state, boxes["快捷栏"]))
    out = []
    for name in BLOCKS:
        b = boxes[name]
        if b is None:
            continue
        if b[0] < -0.5 or b[1] < -0.5 or b[0] + b[2] > vw + 0.5 or b[1] + b[3] > vh + 0.5:
            out.append(name)
    if out:
        check.bad("%s/%s：出视口了（%s，视口 %dx%d）" % (tag, state, "、".join(out), vw, vh))
    else:
        check.ok("%s/%s：在场各块都在 %dx%d 里" % (tag, state, vw, vh))

    # 子块末行别被自己下沿裁掉：最后一行底 <= 容器底
    for name, prefix in (("成就", "成就列表 "), ("提示", "成就提示 ")):
        sub = grab(block, prefix)
        if not sub or "来源=AUI" not in sub:
            continue
        rect = rect_of(sub)
        last = LAST_BOTTOM_RE.search(sub)
        if rect is None or last is None:
            continue
        bottom = float(last.group(1))
        if bottom <= rect[1] + rect[3] + 0.5:
            check.ok("%s/%s：%s末行底 %.1f 在容器底 %.1f 之内（没裁）"
                     % (tag, state, name, bottom, rect[1] + rect[3]))
        else:
            check.bad("%s/%s：%s末行底 %.1f 越出容器底 %.1f（被裁了）"
                      % (tag, state, name, bottom, rect[1] + rect[3]))


def text_checks(check, tag, state, block):
    """占位句只在没数据时出现；夹具数据必须挂「演示数据」角标。"""
    line = grab(block, "终局结算 ")
    if not line or "来源=AUI" not in line:
        return
    ph = PLACEHOLDER_RE.search(line)
    msg = MSG_RE.search(line)
    demo = DEMO_RE.search(line)
    preview = PREVIEW_RE.search(line)
    text = msg.group(1).strip() if msg else ""
    if state == "empty":
        if ph and ph.group(1) == "是" and text:
            check.ok("%s/empty：没数据时空态句在场（占位可见=是 文案=[%s]）" % (tag, text))
        else:
            check.bad("%s/empty：空态句没画出来（占位可见=%s 文案=[%s]）"
                      % (tag, ph.group(1) if ph else "无", text))
    else:
        if ph and ph.group(1) == "否" and not text:
            check.ok("%s/%s：有数据时没有占位句（占位可见=否、文案=[]）" % (tag, state))
        else:
            check.bad("%s/%s：占位句与数据同框（占位可见=%s 文案=[%s]）"
                      % (tag, state, ph.group(1) if ph else "无", text))
    if preview and preview.group(1) == "是":
        if demo and "演示" in demo.group(1):
            check.ok("%s/%s：夹具数据挂了「%s」角标" % (tag, state, demo.group(1)))
        else:
            check.bad("%s/%s：夹具数据没挂演示角标（演示标=[%s]）"
                      % (tag, state, demo.group(1) if demo else "无"))


def toast_checks(check, tag, state, block):
    """成就提示不许重复：条数必须 = 不同成就个数（同一成就弹两遍是玩家直接看得见的 bug）。"""
    line = grab(block, "成就提示 ")
    if not line or "来源=无" in line:
        return
    n = N_RE.search(line)
    text = TEXT_RE.search(line)
    if not n or not text:
        return
    q = QUEUE_RE.search(line)
    queue = [p for p in q.group(1).split("|") if p.strip()] if q else None
    drawn = [p for p in text.group(1).split("|") if p.strip()]
    count = int(n.group(1))
    items = queue if queue is not None else drawn
    if count != len(items):
        check.bad("%s/%s：提示条数=%d 但队列里有 %d 项（读数自相矛盾）"
                  % (tag, state, count, len(items)))
        return
    dup = sorted(set(x for x in items if items.count(x) > 1))
    dup += sorted(set(x for x in drawn if drawn.count(x) > 1 and x not in dup))
    if dup:
        check.bad("%s/%s：同一个成就弹了多条（重复=%s）" % (tag, state, "、".join(dup)))
        return
    if queue is not None:
        stray = [x for x in drawn if x not in queue]
        if stray:
            check.bad("%s/%s：屏幕上的提示不在队列里（%s）" % (tag, state, "、".join(stray)))
        else:
            check.ok("%s/%s：画出来的 %d 条都在队列里" % (tag, state, len(drawn)))
    # 提示固定贴底居中，建城放置框也贴右下摆着 —— 撞上了就得横向让开，不许叠着画
    lay = grab(block, "布局 ")
    boxes = boxes_of(lay) if lay else None
    rect = rect_of(line)
    if boxes and boxes.get("放置") and rect:
        if overlap(rect, boxes["放置"]):
            check.bad("%s/%s：提示压在建城放置框上（提示 (%.1f,%.1f,%.1f,%.1f)，放置框 %s）"
                      % (tag, state, rect[0], rect[1], rect[2], rect[3], boxes["放置"]))
            return
        check.ok("%s/%s：提示与建城放置框错开了（提示 x=%.1f..%.1f，放置框 x=%.1f..%.1f）"
                 % (tag, state, rect[0], rect[0] + rect[2],
                    boxes["放置"][0], boxes["放置"][0] + boxes["放置"][2]))
    check.ok("%s/%s：提示 %d 条，条数=不同成就数（无重复）" % (tag, state, count))


PLACEHOLDERS = ("", "-", "—")


def chronicle_checks(check, tag, state, block):
    """年表每行都得读得出「天数/事件/政体」三段，事件名走翻译键（不是短横、不是原始标识符）。"""
    line = grab(block, "终局结算 ")
    if not line:
        return
    m = CHRON_RE.search(line)
    if not m:
        check.bad("%s/%s：终局结算读数里没有 年表=[...] 字段" % (tag, state))
        return
    raw = m.group(1).strip()
    rows = [r for r in raw.split("|") if r.strip()]
    if not rows:
        check.bad("%s/%s：年表读数是空的（画了行却没记下来）" % (tag, state))
        return
    bad_rows = []
    for row in rows:
        parts = row.split("/")
        if len(parts) != 3:
            bad_rows.append("%s（不是三段）" % row)
            continue
        day, label, name = (p.strip() for p in parts)
        if not day.isdigit():
            bad_rows.append("%s（天数不是数字）" % row)
        elif label in PLACEHOLDERS:
            bad_rows.append("%s（事件名是空/短横：翻译键没接上）" % row)
        elif "_" in label:
            bad_rows.append("%s（事件名是原始标识符）" % row)
        elif name in PLACEHOLDERS:
            bad_rows.append("%s（政体名是空/短横）" % row)
    if bad_rows:
        check.bad("%s/%s：年表行读不通（%s）" % (tag, state, "；".join(bad_rows)))
    else:
        check.ok("%s/%s：年表 %d 行都是「天数/事件/政体」三段可读（%s）"
                 % (tag, state, len(rows), rows[0]))


def check_segment(check, tag, block, vw, vh, shots):
    expect_vp = "%dx%d" % (vw, vh)
    for state in EXPECTED_STATES:
        if state not in block:
            check.bad("%s：缺 %s 态的读数" % (tag, state))
    for state in sorted(block):
        layout_checks(check, tag, state, block[state], vw, vh)
        text_checks(check, tag, state, block[state])
        toast_checks(check, tag, state, block[state])
        if state in ("last", "time"):
            chronicle_checks(check, tag, state, block[state])
    if block:
        vp = None
        for state in ("last", "time", "empty", "ach"):
            vp = VP_RE.search(block.get(state, ""))
            if vp:
                break
        if vp and vp.group(0) == "视口=" + expect_vp:
            check.ok("%s：逻辑视口 = %s（门禁期望 %s）" % (tag, expect_vp, expect_vp))
        else:
            check.bad("%s：逻辑视口不是 %s（读到 %s）" % (tag, expect_vp, vp.group(0) if vp else "无"))

    def png_exists(state):
        # 以前这里读的是外层 for 的 png 变量（循环结束恒为 None / 漏一态），等于永远不打这个检查。
        # 现在按 state 自己拼文件名。注意只有六个态出图（expired 只留读数、场景不存 PNG），
        # 所以下面每个有图的态各调一次，别写成「遍历 EXPECTED_STATES」。
        png = "%s.png" % state
        path = os.path.join(shots, "%s-%s" % (tag, png))
        if not os.path.exists(path):
            check.bad("%s：缺图 %s" % (tag, path))
            return False
        size = os.path.getsize(path)
        if size < 1024:
            check.bad("%s：%s 只有 %d 字节（像黑帧）" % (tag, png, size))
            return False
        check.ok("%s：%s 在（%d 字节）" % (tag, png, size))
        return True

    # 1. clear：没有数据、没有夹具 —— 三块一块都不该在。
    png_exists("clear")
    b = block.get("clear", "")
    end, ach, toast = grab(b, "终局结算 "), grab(b, "成就列表 "), grab(b, "成就提示 ")
    if "来源=无" in end and "来源=无" in ach and "来源=无" in toast:
        check.ok("%s/clear：无数据无夹具，三块全不画（空态不是异常）" % tag)
    else:
        check.bad("%s/clear：无数据时也画了东西（ending=%s ach=%s toast=%s）"
                  % (tag, end[:24], ach[:24], toast[:24]))

    # 2. last：末国结算夹具
    png_exists("last")
    b = block.get("last", "")
    end, ach = grab(b, "终局结算 "), grab(b, "成就列表 ")
    fit_check(check, "%s/last 终局结算" % tag, end)
    mode = MODE_RE.search(end)
    empty = EMPTY_RE.search(end)
    fields = FIELD_RE.search(end)
    score = SCORE_RE.search(end)
    chron = CHR_RE.search(end)
    if mode and mode.group(1) == "LAST_POLITY":
        check.ok("%s/last：模式 = LAST_POLITY" % tag)
    else:
        check.bad("%s/last：模式不是 LAST_POLITY（读到 %s）" % (tag, mode.group(1) if mode else "无"))
    if empty and empty.group(1) == "否":
        check.ok("%s/last：空态未开（走末国分支）" % tag)
    else:
        check.bad("%s/last：空态被开了" % tag)
    if fields and all(fields.group(i).strip() for i in (1, 2, 3)):
        check.ok("%s/last：胜者/对手/天数都填上了（%s）" % (tag, " / ".join(fields.groups())))
    else:
        check.bad("%s/last：胜者/对手/天数有空（%s）" % (tag, fields.groups() if fields else "读不到"))
    if score and score.group(1) == "0":
        check.ok("%s/last：积分行 = 0（末国结算没有积分榜）" % tag)
    else:
        check.bad("%s/last：积分行不是 0（读到 %s）" % (tag, score.group(1) if score else "无"))
    if chron and int(chron.group(1)) >= 1:
        check.ok("%s/last：年表画了 %s 行" % (tag, chron.group(1)))
    else:
        check.bad("%s/last：年表一行都没有" % tag)
    kind = KIND_RE.search(grab(b, "结算数据="))
    if kind and kind.group(1) == "LAST_POLITY":
        check.ok("%s/last：结算数据 = LAST_POLITY（夹具进了同一条渲染路径）" % tag)
    else:
        check.bad("%s/last：结算数据不是 LAST_POLITY（读到 %s）" % (tag, kind.group(1) if kind else "无"))
    if "来源=AUI" in ach:
        check.ok("%s/last：成就列表同屏也在（两块一起上屏，一张图验三块）" % tag)
    else:
        check.bad("%s/last：成就列表没上屏" % tag)

    # 3. time：时限结算夹具（积分榜 12 行只画 8 行）
    png_exists("time")
    b = block.get("time", "")
    end = grab(b, "终局结算 ")
    fit_check(check, "%s/time 终局结算" % tag, end)
    mode = MODE_RE.search(end)
    score = SCORE_RE.search(end)
    chron = CHR_RE.search(end)
    if mode and mode.group(1) == "TIME_UP":
        check.ok("%s/time：模式 = TIME_UP" % tag)
    else:
        check.bad("%s/time：模式不是 TIME_UP（读到 %s）" % (tag, mode.group(1) if mode else "无"))
    if score and 1 <= int(score.group(1)) <= 8:
        check.ok("%s/time：积分榜画了 %s 行（上限 8，多出来的靠滚动）" % (tag, score.group(1)))
    else:
        check.bad("%s/time：积分榜行数不在 1~8（读到 %s）" % (tag, score.group(1) if score else "无"))
    if chron and int(chron.group(1)) >= 1:
        check.ok("%s/time：年表画了 %s 行" % (tag, chron.group(1)))
    else:
        check.bad("%s/time：年表一行都没有" % tag)

    # 4. empty：上屏但没数据（本 Item 的真实交付形态）
    png_exists("empty")
    b = block.get("empty", "")
    end = grab(b, "终局结算 ")
    end_rect = fit_check(check, "%s/empty 终局结算" % tag, end)
    empty = EMPTY_RE.search(end)
    mode = MODE_RE.search(end)
    msg = MSG_RE.search(end)
    if empty and empty.group(1) == "是":
        check.ok("%s/empty：空态开了" % tag)
    else:
        check.bad("%s/empty：空态没开（读到 %s）" % (tag, empty.group(1) if empty else "无"))
    if mode and mode.group(1) == "-":
        check.ok("%s/empty：模式 = -（不认识的结算也不猜）" % tag)
    else:
        check.bad("%s/empty：模式不是 -（读到 %s）" % (tag, mode.group(1) if mode else "无"))
    if msg and msg.group(1).strip():
        check.ok("%s/empty：空态写了说明文案（%s）" % (tag, msg.group(1)))
    else:
        check.bad("%s/empty：空态文案是空的（像界面坏了）" % tag)

    # 5. ach：成就列表夹具（5 行里 2 行达成）
    png_exists("ach")
    b = block.get("ach", "")
    ach = grab(b, "成就列表 ")
    ach_rect = fit_check(check, "%s/ach 成就列表" % tag, ach)
    done = DONE_RE.search(ach)
    rows = ROWS_RE.search(ach)
    if done and done.group(0) == "已达成=2/5":
        check.ok("%s/ach：已达成 = 2/5" % tag)
    else:
        check.bad("%s/ach：已达成不是 2/5（读到 %s）" % (tag, done.group(0) if done else "无"))
    if rows:
        parts = [p for p in rows.group(1).split("|") if p.strip()]
        if len(parts) == 5:
            check.ok("%s/ach：5 行都画出来了（名册就是 5 个）" % tag)
        else:
            check.bad("%s/ach：行数不是 5（%d 行：%s）" % (tag, len(parts), "|".join(parts)))
        locked = sum(1 for p in parts if "置灰" in p)
        if locked == 3:
            check.ok("%s/ach：3 行置灰（未达成那 3 个）" % tag)
        else:
            check.bad("%s/ach：置灰行数不是 3（%d 行）" % (tag, locked))
    else:
        check.bad("%s/ach：读不到行列表" % tag)

    # 6. toast：弹一条提示（6 秒寿命，到点消失）
    png_exists("toast")
    b = block.get("toast", "")
    toast = grab(b, "成就提示 ")
    trect = fit_check(check, "%s/toast 成就提示" % tag, toast, vw, vh)
    # 同帧比：面板 / 成就列表的矩形都从��一态的读数里取（跨态取会在某态没画时报 None 崩掉）
    end_rect = rect_of(grab(b, "终局结算 "))
    ach_rect = rect_of(grab(b, "成就列表 "))
    n = N_RE.search(toast)
    text = TEXT_RE.search(toast)
    if n and int(n.group(1)) >= 1:
        check.ok("%s/toast：条数 = %s" % (tag, n.group(1)))
    else:
        check.bad("%s/toast：一条都没弹出来" % tag)
    if text and text.group(1).strip():
        check.ok("%s/toast：文字 = %s" % (tag, text.group(1)))
    else:
        check.bad("%s/toast：提示文字是空的" % tag)
    if end_rect and trect and trect[1] >= end_rect[1] + end_rect[3] - 1:
        check.ok("%s：提示没压在结算面板上（提示 y=%.1f >= 面板底 %.1f）"
                  % (tag, trect[1], end_rect[1] + end_rect[3]))
    else:
        check.bad("%s：提示与结算面板打架（面板 (%.1f,%.1f,%.1f,%.1f)，提示 (%.1f,%.1f)）"
                  % (tag, end_rect[0], end_rect[1], end_rect[2], end_rect[3], trect[0], trect[1]))
    # 这一态没画成就列表（比如只挂了提示）就没什么好比的 —— 缺一块不等于压上了
    if end_rect and ach_rect:
        if end_rect[0] + end_rect[2] <= ach_rect[0] + 1:
            check.ok("%s：居中栏与右栏没重叠（栏右缘 %.1f <= 成就列表左缘 %.1f）"
                     % (tag, end_rect[0] + end_rect[2], ach_rect[0]))
        else:
            check.bad("%s：居中栏压到右栏了（栏右缘 %.1f，成就列表左缘 %.1f）"
                      % (tag, end_rect[0] + end_rect[2], ach_rect[0]))

    # 7. expired：提示寿命 6 秒，等 8 秒后该到点消失
    b = block.get("expired", "")
    toast = grab(b, "成就提示 ")
    if "来源=无" in toast:
        check.ok("%s/expired：提示到点消失了（寿命 6 秒那条规则在跑）" % tag)
    else:
        check.bad("%s/expired：提示没消失（寿命没生效）" % tag)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--readings", required=True)
    ap.add_argument("--shots", required=True)
    args = ap.parse_args()
    check = Check()
    blocks = load_blocks(args.readings)
    if not blocks:
        print("【红】读数文件不存在或没分块：%s" % args.readings)
        return 1
    segments = (("01", 854, 480), ("02", 640, 360))
    seen = set()
    for tag, vw, vh in segments:
        if tag not in blocks:
            check.bad("缺 %s 这一档的读数" % tag)
            continue
        seen.add(tag)
        check_segment(check, tag, blocks[tag], vw, vh, args.shots)
    verdict = "GREEN" if not check.failed else "RED"
    print("")
    print("结论：%d 条通过、%d 条失败（verdict=%s）" % (check.passed, len(check.failed), verdict))
    return 0 if not check.failed else 1


if __name__ == "__main__":
    sys.exit(main())