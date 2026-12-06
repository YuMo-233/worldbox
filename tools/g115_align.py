"""把 g115_burst.py 的 manifest 与 latest.log 的 fade start/end 对表，算出每帧落在过渡的第几成。"""
from __future__ import annotations
import datetime as dt
import re
import sys

LOG = sys.argv[1] if len(sys.argv) > 1 else "run/logs/latest.log"
MAN = sys.argv[2] if len(sys.argv) > 2 else "docs/debug_shots/fade/leave.manifest.tsv"

text = open(LOG, "rb").read().decode("gbk", "replace")
pat = re.compile(r"\[(\d{2})(\d{2})月(\d{4}) (\d{2}):(\d{2}):(\d{2})\.(\d{3})\].*?\[worldbox\] fade (start|end) reason=(\w+)")
events = []
for m in pat.finditer(text):
    dd, mo, yyyy, hh, mi, ss, ms, kind, reason = m.groups()
    stamp = dt.datetime(int(yyyy), int(mo), int(dd), int(hh), int(mi), int(ss), int(ms) * 1000)
    events.append((int(stamp.timestamp() * 1000), kind, reason))

pairs = []
start = None
for t, kind, reason in events:
    if kind == "start":
        start = (t, reason)
    elif start:
        pairs.append((start[0], t, start[1]))
        start = None
if start:
    pairs.append((start[0], None, start[1]))
print("过渡窗口：")
for s, e, r in pairs:
    print(f"  {r} start={s} end={e} 时长={(e - s) if e else '?'}ms")
last = pairs[-1] if pairs else None

rows = []
with open(MAN, "r", encoding="utf-8") as fh:
    next(fh)
    for line in fh:
        parts = line.rstrip("\n").split("\t")
        if len(parts) >= 4:
            rows.append((int(parts[0]), int(parts[2]), parts[3]))
rows.sort()
print(f"\n{len(rows)} 帧；相对最后一轮过渡的进度：")
for recv, size, name in rows:
    if last and last[1]:
        p = (recv - last[0]) / (last[1] - last[0])
        tag = "窗口内" if 0.0 <= p <= 1.0 else ("之前" if p < 0 else "之后")
        print(f"  {name}\t{size}B\tp={p:+.2f}\t{tag}\t(recv-start={recv - last[0]:+d}ms)")
    else:
        print(f"  {name}\t{size}B")
