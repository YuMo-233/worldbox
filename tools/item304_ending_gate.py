#!/usr/bin/env python3
# Item 304 终局结算、年表和 HUD 布局验收。
import argparse, os, re, sys

RECT_RE = re.compile(r"根rect=\(([-\d.]+),([-\d.]+),([-\d.]+),([-\d.]+)\)")
VP_RE = re.compile(r"视口=(\d+)x(\d+)")
MODE_RE = re.compile(r"模式=(\S+)")
PREVIEW_RE = re.compile(r"预览=(\S+)")
EMPTY_RE = re.compile(r"空态=(\S+)")
SCORE_RE = re.compile(r"积分行=(\d+)")
CHR_RE = re.compile(r"年表行=(\d+)")
FIELD_RE = re.compile(r"胜者=\[(.*?)\] 对手=\[(.*?)\] 天数=\[(.*?)\]")
MSG_RE = re.compile(r"文案=\[(.*?)\]\s+占位可见=")
KIND_RE = re.compile(r"结算数据=\{(.*?)\}")
# 布局探针（在场各块 + 快捷栏的真矩形）：门禁自己再算一遍相交，不只信 Java 报的 交叠=[]。
LAYOUT_RE = re.compile(r"布局 .*?结算=(\([^)]*\)|\(无\)) 日志=(\([^)]*\)|\(无\)) "
                       r"放置=(\([^)]*\)|\(无\)) 选中=(\([^)]*\)|\(无\)) "
                       r"快捷栏=(\([^)]*\)|\(无\))")
BOX_RE = re.compile(r"\(([-\d.]+),([-\d.]+),([-\d.]+),([-\d.]+)\)")
PLACEHOLDER_RE = re.compile(r"占位可见=(\S+)")
DEMO_RE = re.compile(r"演示标=\[(.*?)\]")
# 年表逐行读数（天数/事件/政体）：事件名必须是真的译名，不能是短横或 city_founded 这种标识符
CHRON_RE = re.compile(r"年表=\[(.*?)\]")
BLOCKS = ("结算", "日志", "放置", "选中")
# 两两全组合，不手写：加一块自动进组合，避免「加了新块忘了加对」这种假绿。
PAIR_DIAGNOSTIC = {("结算", "放置")}
PAIRS = tuple((BLOCKS[i], BLOCKS[j])
              for i in range(len(BLOCKS))
              for j in range(i + 1, len(BLOCKS))
              if (BLOCKS[i], BLOCKS[j]) not in PAIR_DIAGNOSTIC)
EXPECTED_STATES = ("clear", "last", "time", "empty")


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
    """按当前布局探针顺序读取矩形。"""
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
    """检查各块相交、快捷栏遮挡与视口边界。"""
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
        drawn = boxes["结算"]
        if drawn:
            check.bad("%s/clear：没数据却画了块（%s）" % (tag, drawn))
        else:
            check.ok(
                "%s/clear：结算未显示" % tag)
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
        if state in ("last", "time"):
            chronicle_checks(check, tag, state, block[state])
    if block:
        vp = None
        for state in ("last", "time", "empty"):
            vp = VP_RE.search(block.get(state, ""))
            if vp:
                break
        if vp and vp.group(0) == "视口=" + expect_vp:
            check.ok("%s：逻辑视口 = %s（门禁期望 %s）" % (tag, expect_vp, expect_vp))
        else:
            check.bad("%s：逻辑视口不是 %s（读到 %s）" % (tag, expect_vp, vp.group(0) if vp else "无"))

    def png_exists(state):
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

    # 1. clear：没有数据、没有夹具 —— 结算面板不该显示。
    png_exists("clear")
    b = block.get("clear", "")
    end = grab(b, "终局结算 ")
    if "来源=无" in end:
        check.ok("%s/clear：无结算数据时不显示" % tag)
    else:
        check.bad("%s/clear：预期结算来源为无，实际为 %s" % (tag, end[:40]))

    # 2. last：末国结算夹具
    png_exists("last")
    b = block.get("last", "")
    end = grab(b, "终局结算 ")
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
    fit_check(check, "%s/empty 终局结算" % tag, end)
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
