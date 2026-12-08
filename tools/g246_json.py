#!/usr/bin/env python3
"""G246 取证小工具：从 mcadb 的 JSON 回包里取一个字段（工具脚本，入库）。

为什么不用 `python -c '...'` 内联：那段脚本写在 bash 单引号里，
任何一处断行都会把单引号字符串截成语法错（2026-12-08 实测 `line 76: syntax error near unexpected token`）。
单独成文件既好读也好测。

用法：echo '{"ok":true,"result":{"executed":"client"}}' | python tools/g246_json.py --field executed
取值顺序：先看顶层，再依次看 ok/result/data 里的嵌套对象。取不到输出空串，退出码 1。
"""

from __future__ import annotations

import argparse
import json
import sys


def dig(obj, field):
    if isinstance(obj, dict):
        if field in obj:
            return obj[field]
        for key in ("result", "data", "ok"):
            if isinstance(obj.get(key), (dict, list)):
                got = dig(obj[key], field)
                if got is not None:
                    return got
    return None


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--field", required=True)
    args = ap.parse_args(argv)
    try:
        payload = json.load(sys.stdin)
    except Exception:
        return 1
    got = dig(payload, args.field)
    if got is None:
        return 1
    print(got)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
