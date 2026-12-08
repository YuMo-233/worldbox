#!/usr/bin/env python3
"""G245/G246 取证：把「名牌诊断」日志行解析成结构化读数（工具脚本，入库）。

为什么单独一个脚本：`run/logs/latest.log` 是 **GB18030**，日志里那行带中文标签
（`名牌诊断: 模式 …，相机 … 牌子 … 块 → 候选 … 块 → 本帧画 … 块（距离剔除 … 块）`）。
在 bash 里 `grep "名牌诊断"` 按 UTF-8 字节匹配 GBK 文件恒 0 行，`print` 到控制台又会掉字，
所以「读字节 → 解码 → 正则 → 只输出 ASCII 数字」全在 python 里做完，shell 只拿数字。

诊断行格式（`NameplateRenderer` 每 5 秒一条）：

    worldbox 名牌诊断: 模式 PERSPECTIVE，相机 546/94/680 俯仰 11° 正交权重 0.00 GUI×2
    可读门槛160×10设备像素，牌子 7 块 → 候选 3 块 → 本帧画 3 块（距离剔除 0 块）
    重叠避让：移动 2 块，丢弃 0 块…

用法：
    python tools/g246_diag.py --log run/logs/latest.log                # 最后一条，人类可读
    python tools/g246_diag.py --log run/logs/latest.log --json         # 最后一条，JSON
    python tools/g246_diag.py --log run/logs/latest.log --offset 88164 --shell
        # 只看「拍到这张图那一刻」之前的最后一条（offset = 拍图时的日志字节数），
        # 输出 `<模式> <相机> <牌子> <候选> <画> <剔除>` 七个 ASCII 字段，给 bash `read -r` 用

退出码：0 有诊断行；2 日志里没有诊断行（读不到就不许当读数）；3 参数缺失。
"""

from __future__ import annotations

import argparse
import json
import re
import sys

DIAG_RE = re.compile(
    r"名牌诊断:\s*模式\s*(?P<mode>[A-Z]+)"
    r"[，,]\s*相机\s*(?P<cam>-?\d+/-?\d+/-?\d+)"
    r".*?俯仰\s*(?P<pitch>-?\d+)\s*°?"
    r".*?正交权重\s*(?P<ortho>[0-9.]+)"
    r".*?GUI[×x]\s*(?P<gui>\d+)"
    r".*?可读门槛\s*(?P<minw>\d+)\s*[×x]\s*(?P<minh>\d+)"
    r".*?牌子\s*(?P<plates>\d+)\s*块"
    r".*?候选\s*(?P<cands>\d+)\s*块"
    r".*?本帧画\s*(?P<drawn>\d+)\s*块"
    r"[（(]\s*距离剔除\s*(?P<culled>\d+)\s*块"
)
INT_KEYS = ("pitch", "gui", "minw", "minh", "plates", "cands", "drawn", "culled")

# 过滤字数：`牌子 7 块 → 候选 3 块` 之间可能还有别的数字（相机已经单独吃掉了），
# 用非贪婪 + 逐段锚定，避免把 `10` 当成 `牌子` 的读数。


def load_last_diag(path: str, offset: int | None = None) -> str | None:
    """读日志（GB18030），取第 offset 字节之前的最后一条诊断行。"""
    with open(path, "rb") as fh:
        raw = fh.read() if offset is None else fh.read(max(0, offset))
    for enc in ("gb18030", "utf-8", "latin-1"):
        try:
            text = raw.decode(enc)
            break
        except UnicodeDecodeError:
            continue
    else:  # pragma: no cover - 三种编码都失败只会是坏文件
        return None
    lines = [ln for ln in text.splitlines() if "名牌诊断" in ln]
    return lines[-1] if lines else None


def parse_line(line: str) -> dict | None:
    m = DIAG_RE.search(line)
    if not m:
        return None
    out = {k: m.group(k) for k in ("mode", "cam", "ortho")}
    out["ortho_weight"] = float(m.group("ortho"))
    for k in INT_KEYS:
        out[k] = int(m.group(k))
    return out


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description="解析「名牌诊断」日志行（GB18030 安全）")
    ap.add_argument("--log", required=True, help="run/logs/latest.log 路径")
    ap.add_argument("--offset", type=int, default=None,
                    help="只看这个字节位置之前的诊断（拍图时刻的日志长度）")
    ap.add_argument("--json", action="store_true", help="输出 JSON")
    ap.add_argument("--shell", action="store_true",
                    help="只输出 ASCII 字段：<模式> <相机> <牌子> <候选> <画> <剔除>")
    args = ap.parse_args(argv)

    if not args.log:
        print("缺 --log", file=sys.stderr)
        return 3

    line = load_last_diag(args.log, args.offset)
    if line is None:
        print("日志里没有「名牌诊断」行（客户端没起/没进沙盘就能这样）", file=sys.stderr)
        return 2

    rec = parse_line(line)
    if rec is None:
        print("诊断行格式变了，正则没匹配上：\n  " + line, file=sys.stderr)
        return 2

    if args.shell:
        print("%s %s %d %d %d %d" % (rec["mode"], rec["cam"], rec["plates"],
                                     rec["cands"], rec["drawn"], rec["culled"]))
        return 0
    if args.json:
        print(json.dumps(rec, ensure_ascii=False))
        return 0

    print("模式 %s  相机 %s  俯仰 %d°  正交权重 %.2f  GUI×%d"
          % (rec["mode"], rec["cam"], rec["pitch"], rec["ortho_weight"], rec["gui"]))
    print("可读门槛 %d×%d 设备像素" % (rec["minw"], rec["minh"]))
    print("牌子 %d 块 → 候选 %d 块 → 本帧画 %d 块（距离剔除 %d 块）"
          % (rec["plates"], rec["cands"], rec["drawn"], rec["culled"]))
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
