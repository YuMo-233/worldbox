#!/usr/bin/env python3
"""item 216 报告取数：从云端产物里把要贴进报告的数字抽出来，不做判断。

判断留在门禁里；这里只做抽取与计数，保证报告里每个数都能在产物里找到原文。

用法：
    python tools/item216_target_fields_report.py <client.log> <item216-diplo-gate.txt>

第一个参数是云端 run 下载回来的 client.log（含 [diplo-target] / [diplo-scroll] 读数），
第二个参数是门禁自己产出的 item216-diplo-gate.txt。
"""

import sys

TARGET_KEYS = ["第", "行", "编号", "立场", "兵力", "城", "藩属"]
SCROLL_KEYS = ["视口高", "内容总高", "超出", "可滚", "滚动前", "滚动目标", "滚动后", "滚了",
               "稳定", "等了", "限高", "联盟行y前", "联盟行底前", "联盟行y后", "联盟行位移", "联盟行底后",
               "面板顶", "面板底", "顶行前", "顶行后", "顶行文本前", "顶行文本后"]


def read_lines(path):
    with open(path, "r", encoding="utf-8", errors="replace") as handle:
        return handle.read().splitlines()


def parse_fields(line):
    """把 `[tag] a=1 b=2 …` 拆成字典；值里不含空格（门禁把空格换成了下划线）。"""
    fields = {}
    for token in line.split():
        if "=" in token:
            key, _, value = token.partition("=")
            fields[key] = value
    return fields


def pick(log_lines, tag):
    """同一条读数会被重复打到日志里（界面每帧重画才打），取最后一条。"""
    found = {}
    for line in log_lines:
        if tag in line:
            fields = parse_fields(line)
            order = fields.get("第") or fields.get("容器") or "?"
            found[order] = fields
    return found


def table(headers, rows):
    out = ["| " + " | ".join(headers) + " |",
           "|" + "|".join(["---"] * len(headers)) + "|"]
    for row in rows:
        out.append("| " + " | ".join(row) + " |")
    return "\n".join(out)


def section(lines, marker):
    """从产物里摘出某一节的原文（含标题行，到下一个 `==` 或 `---` 标题为止）。"""
    picked, inside = [], False
    for line in lines:
        if line.startswith("== ") or line.startswith("--- "):
            if inside:
                break
            inside = line.startswith(marker)
        if inside:
            picked.append(line)
    return picked


def main():
    # Windows 控制台默认 cp936，报告要直接粘，统一按 UTF-8 吐
    sys.stdout.reconfigure(encoding="utf-8")
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    log_lines = read_lines(sys.argv[1])
    report_lines = read_lines(sys.argv[2])

    print("## 一、目标行读数（来自 client.log 的 `[diplo-target]`，逐行原样抽取）")
    print()
    targets = pick(log_lines, "[diplo-target]")
    if not targets:
        print("日志里没有 `[diplo-target]` 读数。")
    else:
        rows = []
        for key in sorted(targets, key=lambda v: int(v) if v.isdigit() else 99):
            fields = targets[key]
            rows.append([fields.get(name, "-") for name in TARGET_KEYS])
        print(table(TARGET_KEYS, rows))
        print()
        texts = [targets[k].get("文本", "-") for k in sorted(targets)]
        print("行文本原文：")
        print()
        for text in texts:
            print("- `%s`" % text)

    print()
    print("## 二、滚动读数（来自 client.log 的 `[diplo-scroll]`）")
    print()
    scroll = pick(log_lines, "[diplo-scroll]")
    if not scroll:
        print("日志里没有 `[diplo-scroll]` 读数。")
    else:
        fields = list(scroll.values())[-1]
        print(table(["字段", "读数"], [[name, fields.get(name, "-")] for name in SCROLL_KEYS]))

    print()
    print("## 三、门禁结论")
    print()
    ok_count = sum(1 for line in report_lines if line.strip().startswith("ok "))
    bad_count = sum(1 for line in report_lines if line.startswith("【红】"))
    verdict = [line for line in report_lines if line.startswith("verdict=")]
    print("- 门禁产物行数：%d" % len(report_lines))
    print("- `ok` 断言条数：%d" % ok_count)
    print("- `【红】` 条数：%d" % bad_count)
    print("- verdict 行：%s" % (verdict[-1] if verdict else "（产物里没有 verdict 行）"))
    print("- 产物里 `verdict=` 出现次数：%d" % len(verdict))

    print()
    print("## 四、门禁原文（一·二 写信对象每一行）")
    print()
    print("```")
    for line in section(report_lines, "== 写信对象"):
        print(line)
    print("```")

    print()
    print("## 五、门禁原文（四 联盟栏真的够得着）")
    print()
    print("```")
    for line in section(report_lines, "== 联盟栏够得着"):
        print(line)
    print("```")
    return 0


if __name__ == "__main__":
    sys.exit(main())
